package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class SpotInspectionWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "spot_inspection_" + UUID.randomUUID().toString().replace("-", "");
    private static final String SPOTS = "/api/spot-inspections";
    private static final String NORTH = "north-street";
    private static final String SUPERVISOR = "spot.supervisor";
    private static final String OTHER_SUPERVISOR = "other.supervisor";
    private static final String TEMPLATE_NAME = "到店冷柜抽检";
    private static final String WEEK_QUERY = "?weekStart=2026-06-10&storeId=" + NORTH;
    private static final byte[] PHOTO = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jX2QAAAAASUVORK5CYII=");
    private static HttpServer photos;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws IOException {
        configureSchema(properties, SCHEMA);
        // 使用回环对象存储保留真实照片字节，读写仍经过生产附件鉴权和 PostgreSQL 约束。
        Map<String, byte[]> objects = new ConcurrentHashMap<>();
        photos = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        photos.createContext("/spot-fixtures/photos/", exchange -> storePhoto(exchange, objects));
        photos.start();
        int port = photos.getAddress().getPort();
        properties.add("chainstore.storage.endpoint", () -> "http://127.0.0.1:" + port);
        properties.add("chainstore.storage.bucket", () -> "spot-fixtures");
        properties.add("chainstore.storage.access-key", () -> "spot-test-access");
        properties.add("chainstore.storage.secret-key", () -> "spot-test-secret");
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('spot-other-org', '其他组织');
            INSERT INTO stores VALUES ('spot-east', 'org-demo', '东街', 'Asia/Shanghai', '06:00'),
                                      ('spot-foreign', 'spot-other-org', '外部门店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_groups VALUES ('spot-north-group', 'org-demo', '北片'),
                                            ('spot-east-group', 'org-demo', '东片');
            INSERT INTO store_group_members VALUES ('north-street', 'spot-north-group', 'org-demo'),
                                                   ('spot-east', 'spot-east-group', 'org-demo');
            INSERT INTO accounts (id, organization_id, username, display_name, role, password_hash, group_id)
            SELECT u.id, a.organization_id, u.id, u.name, 'SUPERVISOR', a.password_hash, 'spot-north-group'
            FROM accounts a CROSS JOIN (VALUES ('spot.supervisor', '抽检督导'), ('other.supervisor', '其他督导')) AS u(id, name)
            WHERE a.id = 'hq';
            INSERT INTO inspection_exemptions VALUES ('north-street', DATE '2026-06-10', 'EXEMPT');
            """);
    }

    @AfterAll
    static void stopPhotos() {
        if (photos != null) {
            photos.stop(0);
        }
    }

    @AfterAll
    static void dropSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void preservesTheSpotSnapshotAndSeparatesTheSupervisorFromTheIssueOwnerAndWeeklyReport() throws Exception {
        Client hq = login("hq");
        Client manager = login("manager");
        Client supervisor = login(SUPERVISOR);
        Client otherSupervisor = login(OTHER_SUPERVISOR);
        Client staff = login("night");
        String templates = "/api/planning/templates";
        write(hq, templates, Map.of("title", TEMPLATE_NAME, "items", List.of(templateItem("-18", 2))), 204);
        String templateId = read(hq, "/api/planning").path("templates").valueStream()
            .filter(template -> TEMPLATE_NAME.equals(template.path("title").asText())).findFirst().orElseThrow()
            .path("id").asText();

        assertThat(read(supervisor, SPOTS + "/options?storeId=" + NORTH).path("targets").valueStream()
            .map(target -> target.path("accountId").asText())).containsExactlyInAnyOrder("night", "morning");
        mvc.perform(get(SPOTS + "/options?storeId=spot-east").session(supervisor.session())).andExpect(status().isNotFound());
        mvc.perform(get(SPOTS + "/options?storeId=spot-foreign").session(supervisor.session())).andExpect(status().isNotFound());
        mvc.perform(get(SPOTS + "/options?storeId=" + NORTH).session(manager.session())).andExpect(status().isForbidden());
        Map<String, Object> request = spotRequest(UUID.randomUUID(), NORTH, templateId, "night", "night-shift");
        write(hq, SPOTS, request, 403);
        write(supervisor, SPOTS, spotRequest(UUID.randomUUID(), "spot-east", templateId, "night", "night-shift"), 404);
        write(supervisor, SPOTS, spotRequest(UUID.randomUUID(), NORTH, templateId, "manager", "night-shift"), 400);
        write(supervisor, SPOTS, spotRequest(UUID.randomUUID(), NORTH, "missing-template", "night", "night-shift"), 404);

        JsonNode spot = write(supervisor, SPOTS, request, 200);
        String id = spot.path("id").asText();
        String inspectionPath = "/api/inspections/" + id;
        assertThat(spot.path("inspectionType").asText()).isEqualTo("SPOT");
        assertThat(spot.path("businessDate").asText()).isEqualTo("2026-06-10");
        assertThat(OffsetDateTime.parse(spot.path("dueAt").asText()).toInstant()).isEqualTo(Instant.parse("2026-06-10T22:00:00Z"));
        assertThat(spot.path("allowedActions").valueStream().map(JsonNode::asText)).containsExactly("SUBMIT");
        assertThat(write(supervisor, SPOTS, request, 200).path("id").asText()).isEqualTo(id);
        write(supervisor, SPOTS, spotRequest(UUID.fromString(request.get("requestId").toString()), NORTH,
            templateId, "morning", "morning-shift"), 409);
        assertThat(read(otherSupervisor, inspectionPath).path("allowedActions").size()).isZero();
        assertThat(read(supervisor, "/api/workspace").path("inspections").valueStream().map(row -> row.path("id").asText()))
            .contains(id);
        assertThat(read(staff, "/api/workspace").path("inspections").valueStream()
            .filter(row -> "CLOSING".equals(row.path("inspectionType").asText())).findFirst().orElseThrow()
            .path("allowedActions").valueStream().map(JsonNode::asText)).containsExactly("SUBMIT");
        String itemId = spot.at("/items/0/id").asText();
        write(otherSupervisor, inspectionPath + "/submit", submission(itemId, null), 403);
        write(staff, inspectionPath + "/submit", submission(itemId, null), 403);

        JsonNode unassigned = write(supervisor, SPOTS,
            spotRequest(UUID.randomUUID(), NORTH, templateId, "morning", "morning-shift"), 200);
        String unassignedId = unassigned.path("id").asText();
        jdbc.update("DELETE FROM staff_shifts WHERE account_id = 'morning' AND shift_id = 'morning-shift'");
        write(supervisor, "/api/inspections/" + unassignedId + "/submit",
            submission(unassigned.at("/items/0/id").asText(), null), 409);
        assertThat(jdbc.queryForObject("SELECT submitted_at IS NULL FROM inspections WHERE id = ?", Boolean.class, unassignedId)).isTrue();

        mvc.perform(put(templates + "/" + templateId).session(hq.session()).header(hq.header(), hq.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("title", TEMPLATE_NAME,
                "items", List.of(templateItem("-17", 8)), "expectedVersion", 1)))).andExpect(status().isNoContent());
        assertThat(read(supervisor, inspectionPath).at("/items/0/maxValue").asText()).isEqualTo("-18");

        String photoId = upload(supervisor);
        String photo = "/api/attachments/" + photoId + "/content";
        mvc.perform(get(photo).session(supervisor.session())).andExpect(status().isOk()).andExpect(content().bytes(PHOTO));
        mvc.perform(get(photo).session(manager.session())).andExpect(status().isNotFound());

        Instant submittedAt = NIGHT.plus(Duration.ofHours(7));
        clock.at.set(submittedAt);
        JsonNode weeklyBefore = read(hq, "/api/reports/weekly" + WEEK_QUERY);
        assertThat(weeklyBefore.at("/summary/missedCount").asLong()).isOne();
        byte[] csvBefore = weeklyCsv(hq);
        JsonNode submitted = write(supervisor, inspectionPath + "/submit", submission(itemId, photoId), 200);
        write(supervisor, inspectionPath + "/submit", submission(itemId, photoId), 409);
        assertThat(submitted.at("/items/0/result").asText()).isEqualTo("FAIL");
        assertThat(submitted.at("/items/0/reading").asText()).isEqualTo("-17.999");
        String issueId = submitted.at("/items/0/issueId").asText();
        assertThat(issueId).isNotBlank();
        String issuePath = "/api/issues/" + issueId;
        JsonNode issue = read(staff, issuePath);
        assertThat(issue.at("/found/by/id").asText()).isEqualTo(SUPERVISOR);
        assertThat(issue.at("/assignee/id").asText()).isEqualTo("night");
        assertThat(issue.path("source").asText()).isEqualTo("INSPECTION");
        assertThat(issue.path("severity").asText()).isEqualTo("HIGH");
        assertThat(OffsetDateTime.parse(issue.path("dueAt").asText()).toInstant()).isEqualTo(submittedAt.plus(Duration.ofHours(2)));
        mvc.perform(get(photo).session(staff.session())).andExpect(status().isOk()).andExpect(content().bytes(PHOTO));

        String fixPhoto = upload(staff);
        JsonNode awaitingReview = write(staff, issuePath + "/attempts", Map.of("note", "已调整冷柜温度", "attachmentId", fixPhoto), 200);
        String attempt = awaitingReview.at("/attempts/0/id").asText();
        JsonNode closed = write(manager, issuePath + "/attempts/" + attempt + "/review", Map.of("decision", "APPROVE"), 200);
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(read(hq, "/api/reports/weekly" + WEEK_QUERY)).isEqualTo(weeklyBefore);
        assertThat(weeklyCsv(hq)).isEqualTo(csvBefore);

        jdbc.update("UPDATE store_group_members SET group_id = 'spot-east-group' WHERE store_id = ?", NORTH);
        for (String resource : List.of(inspectionPath, issuePath, photo)) {
            mvc.perform(get(resource).session(supervisor.session())).andExpect(status().isNotFound());
        }
        assertThat(read(manager, issuePath).at("/found/by/id").asText()).isEqualTo(SUPERVISOR);
        mvc.perform(get(photo).session(manager.session())).andExpect(status().isOk()).andExpect(content().bytes(PHOTO));
    }

    private static Map<String, Object> spotRequest(UUID requestId, String store, String template, String assignee, String shift) {
        return Map.of("requestId", requestId, "storeId", store, "templateId", template, "templateVersion", 1,
            "accountId", assignee, "shiftId", shift);
    }

    private static Map<String, Object> templateItem(String ceiling, int slaHours) {
        return Map.of("title", "冷柜读数", "area", "后厨", "createsIssue", true, "requiresPhotoOnFailure", true,
            "inputType", "NUMERIC", "unit", "°C", "minValue", "-25", "maxValue", ceiling,
            "severity", "HIGH", "issueSlaHours", slaHours);
    }

    private static Map<String, Object> submission(String itemId, String photoId) {
        Map<String, String> item = photoId == null
            ? Map.of("itemId", itemId, "reading", "-17.999", "note", "温度超限")
            : Map.of("itemId", itemId, "reading", "-17.999", "note", "温度超限", "attachmentId", photoId);
        return Map.of("items", List.of(item));
    }

    private String upload(Client uploader) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "证据.png", MediaType.IMAGE_PNG_VALUE, PHOTO);
        MvcResult result = mvc.perform(multipart("/api/attachments").file(file).param("storeId", NORTH)
            .session(uploader.session()).header(uploader.header(), uploader.token()))
            .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("id").asText();
    }

    private byte[] weeklyCsv(Client hq) throws Exception {
        return mvc.perform(get("/api/reports/weekly/export" + WEEK_QUERY + "&format=csv").session(hq.session()))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private static void storePhoto(HttpExchange exchange, Map<String, byte[]> objects) throws IOException {
        try (exchange) {
            String key = exchange.getRequestURI().getPath();
            if ("PUT".equals(exchange.getRequestMethod())) {
                byte[] bytes = exchange.getRequestBody().readNBytes(PHOTO.length + 1);
                if (bytes.length != PHOTO.length) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                objects.put(key, bytes);
                exchange.sendResponseHeaders(200, -1);
            } else if ("GET".equals(exchange.getRequestMethod()) && objects.containsKey(key)) {
                byte[] bytes = objects.get(key);
                exchange.getResponseHeaders().set("Content-Type", MediaType.IMAGE_PNG_VALUE);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        }
    }
}
