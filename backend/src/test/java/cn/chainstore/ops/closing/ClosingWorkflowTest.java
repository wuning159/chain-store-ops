package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.chainstore.ops.identity.Store;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class ClosingWorkflowTest {
    private static final String SCHEMA = "closing_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PASSWORD = UUID.randomUUID().toString();
    private static final Instant NIGHT = Instant.parse("2026-06-10T15:55:00Z");
    private static final Instant MORNING = Instant.parse("2026-06-10T23:30:00Z");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired SqlSessionTemplate sqlSession;
    @Autowired ClosingGeneration generation;
    @Autowired TestClock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> {
            String url = System.getenv("CHAINSTORE_TEST_DB_URL");
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        });
        properties.add("spring.datasource.username", () -> System.getenv("CHAINSTORE_TEST_DB_USER"));
        properties.add("spring.datasource.password", () -> System.getenv("CHAINSTORE_TEST_DB_PASSWORD"));
        properties.add("spring.datasource.hikari.maximum-pool-size", () -> "5");
        properties.add("spring.flyway.default-schema", () -> SCHEMA);
        properties.add("CHAINSTORE_DEMO_PASSWORD", () -> PASSWORD);
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void closesOriginalIssueAfterReturnAndConcurrentHandoverAcrossBusinessDays() throws Exception {
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        seedOtherStaff();
        var page = new Page<Store>(1, 1);
        var pageRows = sqlSession.selectList("cn.chainstore.ops.identity.IdentityMapper.selectList",
            Map.of("page", page, "ew", Wrappers.<Store>query().orderByAsc("id")));
        assertThat(page.getTotal()).isEqualTo(2);
        assertThat(pageRows).hasSize(1);
        var night = login("night");
        var morning = login("morning");
        var another = login("another-morning");
        var manager = login("manager");
        var hq = login("hq");
        var outsider = login("other-store");

        generation.generate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM inspections", Integer.class)).isEqualTo(1);
        var workspace = read(night, "/api/workspace");
        assertThat(workspace.path("businessDate").asText()).isEqualTo("2026-06-10");
        var check = workspace.path("inspections").get(0);
        assertThat(texts(check.path("allowedActions"))).containsExactly("SUBMIT");
        String checkPath = "/api/inspections/" + check.path("id").asText();
        var items = read(night, checkPath).path("items");
        mvc.perform(get(checkPath).session(outsider.session())).andExpect(status().isNotFound());
        var wrongPhoto = attachment("morning");
        var foundPhoto = attachment("night");
        write(night, checkPath + "/submit", inspection(items, wrongPhoto), 404);
        assertThat(read(night, checkPath).path("status").asText()).isEqualTo("PENDING");
        write(morning, checkPath + "/submit", inspection(items, foundPhoto), 403);
        var sent = write(night, checkPath + "/submit", inspection(items, foundPhoto), 200);
        assertThat(sent.path("status").asText()).isEqualTo("SUBMITTED");
        var submittedItems = sent.path("items");
        var issueId = submittedItems.get(0).path("issueId").asText();
        var otherIssueId = submittedItems.get(1).path("issueId").asText();
        assertThat(otherIssueId).isNotBlank().isNotEqualTo(issueId);
        assertThat(submittedItems.get(2).path("issueId").isNull()).isTrue();
        write(night, checkPath + "/submit", inspection(items, foundPhoto), 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issues", Integer.class)).isEqualTo(2);

        String issue = "/api/issues/" + issueId;
        assertThat(read(night, issue).path("code").asText()).isEqualTo("YC-0042");
        assertThat(texts(read(morning, issue).path("allowedActions"))).isEmpty();
        mvc.perform(get(issue).session(outsider.session())).andExpect(status().isNotFound());
        mvc.perform(get("/api/attachments/" + foundPhoto + "/content").session(outsider.session()))
            .andExpect(status().isNotFound());
        write(night, issue + "/attempts", fix(foundPhoto), 409);
        write(night, issue + "/attempts", fix(wrongPhoto), 404);
        var firstPhoto = attachment("night");
        var first = write(night, issue + "/attempts", fix(firstPhoto), 200);
        assertThat(first.path("status").asText()).isEqualTo("AWAITING_REVIEW");
        String firstReview = issue + "/attempts/" + first.path("attempts").get(0).path("id").asText() + "/review";
        write(hq, firstReview, Map.of("decision", "APPROVE"), 403);
        write(manager, firstReview, Map.of("decision", "RETURN"), 400);
        var returned = write(manager, firstReview, Map.of("decision", "RETURN", "reason", "还需要固定门垫"), 200);
        assertThat(returned.path("assignee").path("id").asText()).isEqualTo("night");
        assertThat(returned.path("reworkRequired").asBoolean()).isTrue();

        var pending = write(night, issue + "/handovers",
            Map.of("targetShiftId", "morning-shift", "done", "垫下清洁", "next", "更换防滑垫"), 200);
        assertThat(pending.path("assignee").path("id").asText()).isEqualTo("night");
        assertThat(pending.path("reworkRequired").asBoolean()).isTrue();
        String accept = issue + "/handovers/" + pending.path("handover").path("id").asText() + "/accept";
        write(night, accept, Map.of(), 403);

        clock.at.set(MORNING);
        generation.generate();
        var newDay = read(manager, "/api/workspace");
        assertThat(newDay.path("businessDate").asText()).isEqualTo("2026-06-11");
        assertThat(newDay.path("issues").size()).isEqualTo(2);
        String newCheck = "/api/inspections/" + newDay.path("inspections").get(0).path("id").asText();
        var allPass = StreamSupport.stream(read(night, newCheck).path("items").spliterator(), false)
            .map(item -> Map.of("itemId", item.path("id").asText(), "result", "PASS")).toList();
        write(night, newCheck + "/submit", Map.of("items", allPass), 200);

        Client assignee;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1);
            var firstRequest = executor.submit(() -> accept(morning, accept, start));
            var secondRequest = executor.submit(() -> accept(another, accept, start));
            start.countDown();
            int firstStatus = firstRequest.get(10, TimeUnit.SECONDS);
            int secondStatus = secondRequest.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstStatus, secondStatus)).containsExactlyInAnyOrder(200, 409);
            assignee = firstStatus == 200 ? morning : another;
        }
        var taken = read(night, issue);
        assertThat(taken.path("assignee").path("id").asText()).isEqualTo(assignee.username());
        assertThat(taken.path("reworkRequired").asBoolean()).isTrue();
        assertThat(texts(taken.path("allowedActions"))).isEmpty();

        var secondPhoto = attachment(assignee.username());
        var resent = write(assignee, issue + "/attempts", fix(secondPhoto), 200);
        assertThat(resent.path("reworkRequired").asBoolean()).isFalse();
        assertThat(resent.path("attempts").size()).isEqualTo(2);
        assertThat(resent.path("attempts").get(0).path("attachmentId").asText()).isEqualTo(firstPhoto);
        assertThat(resent.path("attempts").get(0).path("review").path("decision").asText()).isEqualTo("RETURN");
        write(manager, firstReview, Map.of("decision", "APPROVE"), 409);
        var secondId = resent.path("attempts").get(1).path("id").asText();
        var finalReview = issue + "/attempts/" + secondId + "/review";
        write(manager, finalReview, Map.of("decision", "APPROVE"), 200);
        write(manager, finalReview, Map.of("decision", "APPROVE"), 409);
        var closed = read(hq, issue);
        assertThat(closed.path("businessDate").asText()).isEqualTo("2026-06-10");
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("found").path("attachmentId").asText()).isEqualTo(foundPhoto);
        assertThat(closed.path("timeline").valueStream().map(event -> event.path("type").asText()).toList())
            .containsExactly("CREATED", "FIX_SUBMITTED", "RETURNED", "HANDOVER_REQUESTED", "HANDOVER_ACCEPTED",
                "FIX_RESUBMITTED", "CLOSED");
        assertThat(read(hq, "/api/workspace?businessDate=2026-06-10").path("issues").size()).isEqualTo(2);
        assertThat(read(hq, "/api/workspace").path("issues").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE claimed_at IS NOT NULL", Integer.class)).isEqualTo(3);
    }

    private void seedOtherStaff() {
        jdbc.update("INSERT INTO stores VALUES ('other', 'org-demo', '另一家店', 'Asia/Shanghai', '06:00')");
        var hash = passwords.encode(PASSWORD);
        jdbc.update("INSERT INTO accounts VALUES ('other-store', 'org-demo', 'other', 'other-store', '另一家店店长', 'MANAGER', ?)", hash);
        jdbc.update("INSERT INTO accounts VALUES ('another-morning', 'org-demo', 'north-street', 'another-morning', '另一名早班员工', 'STAFF', ?)", hash);
        jdbc.update("INSERT INTO staff_shifts VALUES ('another-morning', 'north-street', 'morning-shift')");
        jdbc.update("INSERT INTO staff_shifts VALUES ('night', 'north-street', 'morning-shift')");
    }

    // 业务集成测试用真实附件元数据执行绑定，真实 S3 字节读写可单独验证。
    private String attachment(String uploader) {
        var id = UUID.randomUUID().toString();
        jdbc.update("""
            INSERT INTO attachments (id, store_id, uploader_id, object_key, file_name, content_type, byte_size)
            VALUES (?, 'north-street', ?, ?, '证据.png', 'image/png', 64)
            """, id, uploader, "photos/" + id);
        return id;
    }

    private Map<String, ?> inspection(JsonNode items, String photo) {
        return Map.of("items", List.of(
            Map.of("itemId", items.get(0).path("id").asText(), "result", "FAIL", "note", "门垫翘边", "attachmentId", photo),
            Map.of("itemId", items.get(1).path("id").asText(), "result", "FAIL", "note", "工具未归位"),
            Map.of("itemId", items.get(2).path("id").asText(), "result", "FAIL", "note", "纸单缺两张")));
    }

    private Map<String, String> fix(String photo) {
        return Map.of("note", "已处理地垫", "attachmentId", photo);
    }

    private Client login(String username) throws Exception {
        var csrf = mvc.perform(get("/api/csrf")).andExpect(status().isOk()).andReturn();
        var anonymous = (MockHttpSession) csrf.getRequest().getSession(false);
        var token = body(csrf);
        var loggedIn = mvc.perform(post("/api/session").session(anonymous).contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .param("username", username).param("password", PASSWORD)
            .header(token.path("headerName").asText(), token.path("token").asText()))
            .andExpect(status().isNoContent()).andReturn();
        var session = (MockHttpSession) loggedIn.getRequest().getSession(false);
        var fresh = body(mvc.perform(get("/api/csrf").session(session)).andExpect(status().isOk()).andReturn());
        return new Client(username, session, fresh.path("headerName").asText(), fresh.path("token").asText());
    }

    private JsonNode read(Client client, String path) throws Exception {
        return body(mvc.perform(get(path).session(client.session())).andExpect(status().isOk()).andReturn());
    }

    private JsonNode write(Client client, String path, Map<String, ?> payload, int expected) throws Exception {
        return body(mvc.perform(client.post(path).content(json.writeValueAsBytes(payload)))
            .andExpect(status().is(expected)).andReturn());
    }

    private int accept(Client client, String path, CountDownLatch start) throws Exception {
        start.await();
        return mvc.perform(client.post(path)).andReturn().getResponse().getStatus();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private List<String> texts(JsonNode array) {
        return array.valueStream().map(JsonNode::asText).toList();
    }

    private record Client(String username, MockHttpSession session, String header, String token) {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder post(String path) {
            return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                .session(session).header(header, token).contentType(MediaType.APPLICATION_JSON);
        }
    }

    @TestConfiguration
    static class TestTime {
        @Bean @Primary TestClock testClock() {
            return new TestClock();
        }
    }

    private static final class TestClock extends Clock {
        private final AtomicReference<Instant> at = new AtomicReference<>(NIGHT);

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return at.get(); }
    }
}
