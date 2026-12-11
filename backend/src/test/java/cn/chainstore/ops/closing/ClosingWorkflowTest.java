package cn.chainstore.ops.closing;

import static cn.chainstore.ops.identity.DemoIdentity.STORE_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.chainstore.ops.identity.Store;
import cn.chainstore.ops.notification.IssueNoticePublisher;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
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
    private static final String FOLLOW_UP_PATH = "/api/follow-up";
    private static final String NOTIFICATIONS_PATH = "/api/notifications";
    private static final String WEEKLY_REPORT_PATH = "/api/reports/weekly";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwords;
    @Autowired SqlSessionTemplate sqlSession;
    @Autowired ClosingGeneration generation;
    @Autowired IssueNoticePublisher notices;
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
        assertThat(check.path("inspectionType").asText()).isEqualTo("CLOSING");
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
        var created = read(night, issue);
        assertThat(created.path("code").asText()).isEqualTo("YC-0042");
        var deadline = NIGHT.plus(Duration.ofHours(24));
        assertDeadline(created, deadline, false, 0);
        assertThat(texts(read(morning, issue).path("allowedActions"))).isEmpty();
        mvc.perform(get(issue).session(outsider.session())).andExpect(status().isNotFound());
        mvc.perform(get("/api/attachments/" + foundPhoto + "/content").session(outsider.session()))
            .andExpect(status().isNotFound());
        write(night, issue + "/attempts", fix(foundPhoto), 409);
        write(night, issue + "/attempts", fix(wrongPhoto), 404);
        var firstPhoto = attachment("night");
        var first = write(night, issue + "/attempts", fix(firstPhoto), 200);
        assertThat(first.path("status").asText()).isEqualTo("AWAITING_REVIEW");
        verifyReviewNotice(hq, manager, night, outsider, issueId);
        var replacement = Map.of("accountId", "morning", "shiftId", "morning-shift", "note", "夜班员工调店");
        write(manager, issue + "/reassignments", replacement, 409);
        String firstReview = issue + "/attempts/" + first.path("attempts").get(0).path("id").asText() + "/review";
        write(hq, firstReview, Map.of("decision", "APPROVE"), 403);
        write(manager, firstReview, Map.of("decision", "RETURN"), 400);
        var returned = write(manager, firstReview, Map.of("decision", "RETURN", "reason", "还需要固定门垫"), 200);
        assertThat(returned.path("assignee").path("id").asText()).isEqualTo("night");
        assertThat(returned.path("reworkRequired").asBoolean()).isTrue();
        assertDeadline(returned, deadline, false, 0);
        assertSingleNotice(night, "FIX_RETURNED", issueId);
        assertThat(noticesOf(morning, "FIX_RETURNED", issueId)).isEmpty();

        var pending = write(night, issue + "/handovers",
            Map.of("targetShiftId", "morning-shift", "done", "垫下清洁", "next", "更换防滑垫"), 200);
        assertThat(pending.path("assignee").path("id").asText()).isEqualTo("night");
        assertThat(pending.path("reworkRequired").asBoolean()).isTrue();
        assertDeadline(pending, deadline, false, 0);
        assertSingleNotice(morning, "HANDOVER_REQUESTED", issueId);
        assertSingleNotice(another, "HANDOVER_REQUESTED", issueId);
        assertThat(noticesOf(night, "HANDOVER_REQUESTED", issueId)).isEmpty();
        var awaitingAcceptance = read(manager, FOLLOW_UP_PATH + "?status=AWAITING_ACCEPTANCE");
        assertThat(awaitingAcceptance.path("total").asLong()).isEqualTo(1);
        assertThat(awaitingAcceptance.path("issues").get(0).path("id").asText()).isEqualTo(issueId);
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
        assertDeadline(taken, deadline, false, 0);
        verifyFollowUpAtDeadline(hq, manager, night, outsider, issue, deadline);
        assertThat(noticesOf(manager, "ISSUE_OVERDUE", issueId)).hasSize(1);
        assertThat(noticesOf(manager, "ISSUE_OVERDUE", otherIssueId)).hasSize(1);
        assertThat(noticesOf(assignee, "ISSUE_OVERDUE", issueId)).isEmpty();

        var secondPhoto = attachment(assignee.username());
        var resent = write(assignee, issue + "/attempts", fix(secondPhoto), 200);
        assertThat(resent.path("reworkRequired").asBoolean()).isFalse();
        assertThat(resent.path("attempts").size()).isEqualTo(2);
        assertThat(resent.path("attempts").get(0).path("attachmentId").asText()).isEqualTo(firstPhoto);
        assertThat(resent.path("attempts").get(0).path("review").path("decision").asText()).isEqualTo("RETURN");
        assertDeadline(resent, deadline, true, 1);
        assertThat(noticesOf(manager, "REVIEW_REQUESTED", issueId)).hasSize(2);
        assertThat(unreadNoticeCount(manager)).isEqualTo(3);
        var awaitingReview = read(hq, FOLLOW_UP_PATH + "?status=AWAITING_REVIEW&overdueOnly=true");
        assertThat(awaitingReview.path("total").asLong()).isEqualTo(1);
        assertThat(awaitingReview.path("issues").get(0).path("id").asText()).isEqualTo(issueId);
        var northBacklog = storeBacklog(awaitingReview, STORE_ID);
        assertThat(northBacklog.path("awaitingReview").asLong()).isEqualTo(1);
        assertThat(northBacklog.path("inProgress").asLong()).isEqualTo(1);
        write(manager, firstReview, Map.of("decision", "APPROVE"), 409);
        var secondId = resent.path("attempts").get(1).path("id").asText();
        var finalReview = issue + "/attempts/" + secondId + "/review";
        write(manager, finalReview, Map.of("decision", "APPROVE"), 200);
        write(manager, finalReview, Map.of("decision", "APPROVE"), 409);
        assertSingleNotice(assignee, "ISSUE_CLOSED", issueId);
        assertThat(noticesOf(night, "ISSUE_CLOSED", issueId)).isEmpty();
        write(manager, NOTIFICATIONS_PATH + "/read-all", Map.of(), 204);
        assertThat(unreadNoticeCount(manager)).isZero();
        assertThat(read(manager, NOTIFICATIONS_PATH).path("total").asLong()).isEqualTo(4);
        assertThat(unreadNoticeCount(assignee)).isPositive();
        var closed = read(hq, issue);
        assertThat(closed.path("businessDate").asText()).isEqualTo("2026-06-10");
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertDeadline(closed, deadline, false, 0);
        write(manager, issue + "/follow-ups", Map.of("note", "验证已关单"), 409);
        assertThat(read(hq, FOLLOW_UP_PATH + "?overdueOnly=true").path("total").asLong()).isEqualTo(1);
        assertThat(closed.path("found").path("attachmentId").asText()).isEqualTo(foundPhoto);
        assertThat(closed.path("timeline").valueStream().map(event -> event.path("type").asText()).toList())
            .containsExactly("CREATED", "FIX_SUBMITTED", "RETURNED", "HANDOVER_REQUESTED", "HANDOVER_ACCEPTED",
                "FOLLOW_UP_NOTED", "FIX_RESUBMITTED", "CLOSED");
        assertThat(read(hq, "/api/workspace?businessDate=2026-06-10").path("issues").size()).isEqualTo(2);
        assertThat(read(hq, "/api/workspace").path("issues").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM attachments WHERE claimed_at IS NOT NULL", Integer.class)).isEqualTo(3);

        String otherIssue = "/api/issues/" + otherIssueId;
        var oldHandover = write(night, otherIssue + "/handovers",
            Map.of("targetShiftId", "morning-shift", "done", "已清洁", "next", "把工具放回原位"), 200);
        var managerView = read(manager, otherIssue);
        assertThat(texts(managerView.path("allowedActions"))).containsExactlyInAnyOrder("REASSIGN", "FOLLOW_UP");
        assertThat(managerView.path("reassignmentTargets").valueStream()
            .map(target -> target.path("accountId").asText()).toList())
            .containsExactlyInAnyOrder("morning", "another-morning");
        write(hq, otherIssue + "/reassignments", replacement, 403);
        write(outsider, otherIssue + "/reassignments", replacement, 404);
        write(manager, otherIssue + "/reassignments",
            Map.of("accountId", "morning", "shiftId", "night-shift", "note", "选择了错误班次"), 400);
        var reassigned = write(manager, otherIssue + "/reassignments", replacement, 200);
        assertThat(reassigned.path("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(reassigned.path("assignee").path("id").asText()).isEqualTo("morning");
        assertSingleNotice(morning, "REASSIGNED", otherIssueId);
        assertThat(noticesOf(another, "REASSIGNED", otherIssueId)).isEmpty();
        assertDeadline(reassigned, deadline, true, 1);
        assertThat(reassigned.path("handover").path("cancelledAt").isTextual()).isTrue();
        assertThat(reassigned.path("handover").path("next").asText()).isEqualTo("把工具放回原位");
        var event = reassigned.path("timeline").get(2);
        assertThat(event.path("type").asText()).isEqualTo("REASSIGNED");
        assertThat(event.path("by").path("id").asText()).isEqualTo("manager");
        assertThat(event.path("note").asText()).contains("夜班员工调店");
        String staleAccept = otherIssue + "/handovers/" + oldHandover.path("handover").path("id").asText() + "/accept";
        write(morning, staleAccept, Map.of(), 409);
        write(morning, otherIssue + "/handovers",
            Map.of("targetShiftId", "night-shift", "done", "已归位", "next", "检查工具数量"), 200);
        write(morning, staleAccept, Map.of(), 409);
        verifyAdministration(hq, manager, night, issue, otherIssue);
        verifyPlanning(hq, manager);
        verifyWeeklyReport(hq);
    }

    private void verifyReviewNotice(Client hq, Client manager, Client staff, Client outsider, String issueId)
        throws Exception {
        var listing = read(manager, NOTIFICATIONS_PATH + "?unreadOnly=true&page=1");
        assertThat(listing.path("items").size()).isEqualTo(1);
        assertThat(listing.path("total").asLong()).isEqualTo(1);
        assertThat(listing.path("unreadCount").asLong()).isEqualTo(1);
        assertThat(listing.path("page").asInt()).isEqualTo(1);
        assertThat(listing.path("pageSize").asInt()).isEqualTo(30);
        var secondPage = read(manager, NOTIFICATIONS_PATH + "?page=2");
        assertThat(secondPage.path("items").size()).isZero();
        assertThat(secondPage.path("total").asLong()).isEqualTo(1);
        var notice = listing.path("items").get(0);
        assertThat(notice.path("kind").asText()).isEqualTo("REVIEW_REQUESTED");
        assertThat(notice.path("issueId").asText()).isEqualTo(issueId);
        assertThat(notice.path("issueCode").asText()).isEqualTo("YC-0042");
        assertThat(notice.path("storeZoneId").asText()).isEqualTo("Asia/Shanghai");
        assertThat(notice.path("readAt").isNull()).isTrue();
        assertThat(notice.path("id").isTextual()).isTrue();

        mvc.perform(get(NOTIFICATIONS_PATH).session(hq.session())).andExpect(status().isForbidden());
        assertThat(unreadNoticeCount(staff)).isZero();
        assertThat(unreadNoticeCount(outsider)).isZero();
        String readPath = NOTIFICATIONS_PATH + "/" + notice.path("id").asText() + "/read";
        write(staff, readPath, Map.of(), 404);
        write(outsider, readPath, Map.of(), 404);
        write(manager, readPath, Map.of(), 204);
        var readAt = assertSingleNotice(manager, "REVIEW_REQUESTED", issueId).path("readAt").asText();
        assertThat(readAt).isNotBlank();
        clock.at.set(clock.instant().plusSeconds(1));
        write(manager, readPath, Map.of(), 204);
        assertThat(unreadNoticeCount(manager)).isZero();
        assertThat(read(manager, NOTIFICATIONS_PATH + "?unreadOnly=true").path("items").size()).isZero();
        assertThat(assertSingleNotice(manager, "REVIEW_REQUESTED", issueId).path("readAt").asText()).isEqualTo(readAt);
    }

    private JsonNode assertSingleNotice(Client client, String kind, String issueId) throws Exception {
        var matches = noticesOf(client, kind, issueId);
        assertThat(matches).hasSize(1);
        return matches.getFirst();
    }

    private List<JsonNode> noticesOf(Client client, String kind, String issueId) throws Exception {
        return read(client, NOTIFICATIONS_PATH).path("items").valueStream()
            .filter(row -> kind.equals(row.path("kind").asText()) && issueId.equals(row.path("issueId").asText()))
            .toList();
    }

    private long unreadNoticeCount(Client client) throws Exception {
        return read(client, NOTIFICATIONS_PATH + "/unread-count").path("unreadCount").asLong();
    }

    private void verifyWeeklyReport(Client otherOrganizationHq) throws Exception {
        seedWeeklyReport();
        clock.at.set(Instant.parse("2026-06-14T23:00:00Z"));
        var hq = login("reports-hq");
        var manager = login("reports-manager");
        var staff = login("reports-staff-a");
        String previousWeek = WEEKLY_REPORT_PATH + "?weekStart=2026-06-11";

        var report = read(hq, previousWeek);
        assertThat(report.path("weekStart").asText()).isEqualTo("2026-06-08");
        assertThat(report.path("weekEnd").asText()).isEqualTo("2026-06-14");
        assertThat(storeIds(report.path("stores"), "id")).containsExactlyInAnyOrder("reports-a", "reports-b", "reports-c");
        assertReportStats(report.path("summary"), 2, 1, 1, 0, 4, 3);
        assertThat(storeIds(report.path("byStore"), "storeId")).containsExactlyInAnyOrder("reports-a", "reports-b", "reports-c");
        var emptyStore = report.path("byStore").valueStream()
            .filter(row -> "reports-c".equals(row.path("storeId").asText())).findFirst().orElseThrow();
        assertReportStats(emptyStore.path("stats"), 0, 0, 0, 0, 0, 0);

        var daily = report.path("daily");
        assertThat(daily.size()).isEqualTo(7);
        assertThat(daily.get(0).path("date").asText()).isEqualTo("2026-06-08");
        assertThat(daily.get(6).path("date").asText()).isEqualTo("2026-06-14");
        assertReportStats(daily.get(0).path("stats"), 1, 0, 0, 0, 2, 2);
        assertReportStats(daily.get(1).path("stats"), 0, 0, 0, 0, 0, 0);
        assertReportStats(daily.get(6).path("stats"), 1, 1, 1, 0, 2, 1);

        var recurring = report.path("recurring");
        assertThat(recurring.size()).isEqualTo(1);
        var recurringIssue = recurring.get(0);
        assertThat(recurringIssue.path("title").asText()).isEqualTo("地面有积水");
        assertThat(recurringIssue.path("area").asText()).isEqualTo("前厅");
        assertThat(recurringIssue.path("occurrences").asLong()).isEqualTo(3);
        assertThat(recurringIssue.path("affectedStores").asLong()).isEqualTo(2);
        assertThat(recurringIssue.path("openCount").asLong()).isEqualTo(2);
        assertThat(recurringIssue.path("latestIssueId").asText()).isEqualTo("weekly-late-issue");

        var current = read(hq, WEEKLY_REPORT_PATH);
        assertThat(current.path("weekStart").asText()).isEqualTo("2026-06-15");
        assertThat(current.path("weekEnd").asText()).isEqualTo("2026-06-21");
        assertReportStats(current.path("summary"), 0, 0, 0, 2, 0, 0);
        assertThat(read(hq, WEEKLY_REPORT_PATH + "?storeId=reports-c").path("weekStart").asText())
            .isEqualTo("2026-06-08");

        var filtered = read(hq, previousWeek + "&storeId=reports-b");
        assertThat(storeIds(filtered.path("stores"), "id")).containsExactlyInAnyOrder("reports-a", "reports-b", "reports-c");
        assertThat(storeIds(filtered.path("byStore"), "storeId")).containsExactly("reports-b");
        assertReportStats(filtered.path("summary"), 1, 0, 0, 0, 1, 1);
        assertThat(filtered.path("recurring").size()).isZero();

        var ownStore = read(manager, previousWeek);
        assertThat(storeIds(ownStore.path("stores"), "id")).containsExactly("reports-a");
        assertThat(storeIds(ownStore.path("byStore"), "storeId")).containsExactly("reports-a");
        assertReportStats(ownStore.path("summary"), 1, 1, 1, 0, 3, 2);
        assertThat(ownStore.path("recurring").get(0).path("occurrences").asLong()).isEqualTo(2);
        assertThat(ownStore.path("recurring").get(0).path("affectedStores").asLong()).isEqualTo(1);
        mvc.perform(get(previousWeek + "&storeId=reports-b").session(manager.session())).andExpect(status().isNotFound());
        mvc.perform(get(previousWeek + "&storeId=reports-a").session(otherOrganizationHq.session()))
            .andExpect(status().isNotFound());
        mvc.perform(get(previousWeek).session(staff.session())).andExpect(status().isForbidden());
    }

    private static List<String> storeIds(JsonNode stores, String field) {
        return stores.valueStream().map(store -> store.path(field).asText()).toList();
    }

    private static void assertReportStats(JsonNode stats, long onTime, long late, long missed, long pending,
                                          long issues, long open) {
        assertThat(stats.get("onTimeCount").asLong()).as("onTimeCount").isEqualTo(onTime);
        assertThat(stats.get("lateCount").asLong()).as("lateCount").isEqualTo(late);
        assertThat(stats.get("missedCount").asLong()).as("missedCount").isEqualTo(missed);
        assertThat(stats.get("pendingCount").asLong()).as("pendingCount").isEqualTo(pending);
        assertThat(stats.get("issueCount").asLong()).as("issueCount").isEqualTo(issues);
        assertThat(stats.get("openIssueCount").asLong()).as("openIssueCount").isEqualTo(open);
    }

    private void seedWeeklyReport() {
        jdbc.execute("""
            INSERT INTO organizations (id, name) VALUES ('reports-org', '周报独立组织');
            INSERT INTO stores (id, organization_id, name, zone_id, business_day_start)
            VALUES ('reports-a', 'reports-org', 'A 周报门店', 'Asia/Shanghai', '06:00'),
                   ('reports-b', 'reports-org', 'B 周报门店', 'Asia/Shanghai', '06:00'),
                   ('reports-c', 'reports-org', 'C 周报门店', 'Asia/Shanghai', '09:00');
            INSERT INTO store_shifts (id, store_id, name, starts_at, ends_at)
            VALUES ('reports-shift-a', 'reports-a', '营业班', '08:00', '23:59'),
                   ('reports-shift-b', 'reports-b', '营业班', '08:00', '23:59');
            """);
        String hash = passwords.encode(PASSWORD);
        jdbc.update("""
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            VALUES ('reports-hq', 'reports-org', NULL, 'reports-hq', '周报总部', 'HQ', ?),
                   ('reports-manager', 'reports-org', 'reports-a', 'reports-manager', '周报店长', 'MANAGER', ?),
                   ('reports-staff-a', 'reports-org', 'reports-a', 'reports-staff-a', '周报店员 A', 'STAFF', ?),
                   ('reports-staff-b', 'reports-org', 'reports-b', 'reports-staff-b', '周报店员 B', 'STAFF', ?)
            """, hash, hash, hash, hash);
        // 直接准备已派发快照，区分营业日、提交时间和同日不同轮次。
        jdbc.execute("""
            INSERT INTO closing_plans (id, store_id, shift_id, title, template_version, starts_on, ends_before, inspection_type)
            VALUES ('reports-plan-a', 'reports-a', 'reports-shift-a', '周报巡检 A', 1, '2026-06-07', '2026-06-16', 'ROUTINE'),
                   ('reports-plan-b', 'reports-b', 'reports-shift-b', '周报巡检 B', 1, '2026-06-14', '2026-06-16', 'ROUTINE');
            INSERT INTO inspections
                (id, plan_id, store_id, shift_id, business_date, title, shift_name, template_version, due_at,
                 submitted_by, submitted_at, inspection_type, round_number, round_name, available_at)
            VALUES ('weekly-before', 'reports-plan-a', 'reports-a', 'reports-shift-a', '2026-06-07',
                    '周报巡检 A', '营业班', 1, '2026-06-07T09:00Z', 'reports-staff-a', '2026-06-07T08:00Z',
                    'ROUTINE', 1, '第一轮', '2026-06-07T07:00Z'),
                   ('weekly-monday', 'reports-plan-a', 'reports-a', 'reports-shift-a', '2026-06-08',
                    '周报巡检 A', '营业班', 1, '2026-06-08T09:00Z', 'reports-staff-a', '2026-06-08T09:00Z',
                    'ROUTINE', 1, '第一轮', '2026-06-08T07:00Z'),
                   ('weekly-late', 'reports-plan-a', 'reports-a', 'reports-shift-a', '2026-06-14',
                    '周报巡检 A', '营业班', 1, '2026-06-14T17:00Z', 'reports-staff-a', '2026-06-14T22:15Z',
                    'ROUTINE', 1, '第一轮', '2026-06-14T07:00Z'),
                   ('weekly-missed', 'reports-plan-a', 'reports-a', 'reports-shift-a', '2026-06-14',
                    '周报巡检 A', '营业班', 1, '2026-06-14T20:00Z', NULL, NULL,
                    'ROUTINE', 2, '第二轮', '2026-06-14T19:00Z'),
                   ('weekly-at-due', 'reports-plan-a', 'reports-a', 'reports-shift-a', '2026-06-15',
                    '周报巡检 A', '营业班', 1, '2026-06-14T23:00Z', NULL, NULL,
                    'ROUTINE', 1, '第一轮', '2026-06-14T22:00Z'),
                   ('weekly-b-submitted', 'reports-plan-b', 'reports-b', 'reports-shift-b', '2026-06-14',
                    '周报巡检 B', '营业班', 1, '2026-06-14T09:00Z', 'reports-staff-b', '2026-06-14T08:45Z',
                    'ROUTINE', 1, '第一轮', '2026-06-14T07:00Z'),
                   ('weekly-b-pending', 'reports-plan-b', 'reports-b', 'reports-shift-b', '2026-06-15',
                    '周报巡检 B', '营业班', 1, '2026-06-15T04:00Z', NULL, NULL,
                    'ROUTINE', 1, '第一轮', '2026-06-15T03:00Z');
            INSERT INTO inspection_items
                (id, inspection_id, store_id, position, title, area, creates_issue, requires_photo_on_failure, result)
            VALUES ('weekly-before-item', 'weekly-before', 'reports-a', 1, '地面有积水', '前厅', true, false, 'FAIL'),
                   ('weekly-mon-front', 'weekly-monday', 'reports-a', 1, ' 地面有积水 ', ' 前厅 ', true, false, 'FAIL'),
                   ('weekly-mon-kitchen', 'weekly-monday', 'reports-a', 2, '地面有积水', '后厨', true, false, 'FAIL'),
                   ('weekly-late-item', 'weekly-late', 'reports-a', 1, '地面有积水', '前厅', true, false, 'FAIL'),
                   ('weekly-b-item', 'weekly-b-submitted', 'reports-b', 1, '地面有积水', '前厅', true, false, 'FAIL');
            INSERT INTO issues (id, code, item_id, store_id, status, assignee_id, assignee_shift_id, due_at)
            VALUES ('weekly-before-issue', 'WEEK-BEFORE', 'weekly-before-item', 'reports-a', 'IN_PROGRESS',
                    'reports-staff-a', 'reports-shift-a', '2026-06-08T08:00Z'),
                   ('weekly-mon-front-issue', 'WEEK-MON-1', 'weekly-mon-front', 'reports-a', 'IN_PROGRESS',
                    'reports-staff-a', 'reports-shift-a', '2026-06-09T09:00Z'),
                   ('weekly-mon-kitchen-issue', 'WEEK-MON-2', 'weekly-mon-kitchen', 'reports-a', 'AWAITING_REVIEW',
                    'reports-staff-a', 'reports-shift-a', '2026-06-09T09:00Z'),
                   ('weekly-late-issue', 'WEEK-LATE', 'weekly-late-item', 'reports-a', 'CLOSED',
                    'reports-staff-a', 'reports-shift-a', '2026-06-15T22:15Z'),
                   ('weekly-z-b-issue', 'WEEK-B', 'weekly-b-item', 'reports-b', 'AWAITING_ACCEPTANCE',
                    'reports-staff-b', 'reports-shift-b', '2026-06-15T08:45Z');
            """);
    }

    private void verifyFollowUpAtDeadline(Client hq, Client manager, Client staff, Client outsider, String issuePath,
                                          Instant deadline) throws Exception {
        var note = Map.of("note", "门垫仍需处理，已联系接班员工");
        String notePath = issuePath + "/follow-ups";
        write(staff, notePath, note, 403);
        write(hq, notePath, note, 403);
        write(outsider, notePath, note, 404);
        write(manager, notePath, Map.of("note", " "), 400);
        mvc.perform(get(FOLLOW_UP_PATH).session(staff.session())).andExpect(status().isForbidden());
        mvc.perform(get(FOLLOW_UP_PATH + "?storeId=" + STORE_ID).session(outsider.session()))
            .andExpect(status().isNotFound());
        var outsiderBacklog = read(outsider, FOLLOW_UP_PATH);
        assertThat(outsiderBacklog.path("stores").valueStream().map(store -> store.path("storeId").asText()).toList())
            .containsExactly("other");
        assertThat(outsiderBacklog.path("total").asLong()).isZero();

        clock.at.set(deadline);
        assertDeadline(read(hq, issuePath), deadline, false, 0);
        assertThat(read(hq, FOLLOW_UP_PATH + "?overdueOnly=true").path("total").asLong()).isZero();
        notices.sweepOverdue();
        assertThat(read(manager, NOTIFICATIONS_PATH).path("items").valueStream()
            .noneMatch(row -> "ISSUE_OVERDUE".equals(row.path("kind").asText()))).isTrue();
        clock.at.set(deadline.plusNanos(200));
        assertDeadline(read(hq, issuePath), deadline, false, 0);
        assertThat(read(hq, FOLLOW_UP_PATH + "?overdueOnly=true").path("total").asLong()).isZero();

        clock.at.set(deadline.plusNanos(1_000));
        notices.sweepOverdue();
        var issueId = read(hq, issuePath).path("id").asText();
        assertSingleNotice(manager, "ISSUE_OVERDUE", issueId);
        clock.at.set(deadline.plusSeconds(90));
        notices.sweepOverdue();
        notices.sweepOverdue();
        var queue = read(hq, FOLLOW_UP_PATH + "?overdueOnly=true");
        assertThat(queue.path("total").asLong()).isEqualTo(2);
        assertThat(queue.path("pageSize").asInt()).isEqualTo(30);
        for (var entry : queue.path("issues")) {
            assertDeadline(entry, deadline, true, 1);
            assertThat(entry.path("businessDate").asText()).isEqualTo("2026-06-10");
        }
        var north = storeBacklog(queue, STORE_ID);
        assertThat(north.path("openCount").asLong()).isEqualTo(2);
        assertThat(north.path("overdueCount").asLong()).isEqualTo(2);
        assertThat(north.path("maxOverdueMinutes").asLong()).isEqualTo(1);
        assertThat(storeBacklog(queue, "other").path("openCount").asLong()).isZero();
        var secondPage = read(manager, FOLLOW_UP_PATH + "?page=2");
        assertThat(secondPage.path("total").asLong()).isEqualTo(2);
        assertThat(secondPage.path("issues").size()).isZero();

        var followed = write(manager, notePath, note, 200);
        assertDeadline(followed, deadline, true, 1);
        assertThat(followed.path("status").asText()).isEqualTo("IN_PROGRESS");
        var timeline = read(hq, issuePath).path("timeline");
        var event = timeline.get(timeline.size() - 1);
        assertThat(event.path("type").asText()).isEqualTo("FOLLOW_UP_NOTED");
        assertThat(event.path("by").path("id").asText()).isEqualTo("manager");
        assertThat(event.path("note").asText()).isEqualTo(note.get("note"));
    }

    private static JsonNode storeBacklog(JsonNode overview, String storeId) {
        return overview.path("stores").valueStream().filter(row -> storeId.equals(row.path("storeId").asText()))
            .findFirst().orElseThrow();
    }

    private static void assertDeadline(JsonNode issue, Instant expected, boolean overdue, long overdueMinutes) {
        assertThat(OffsetDateTime.parse(issue.path("dueAt").asText()).toInstant()).isEqualTo(expected);
        assertThat(issue.path("overdue").asBoolean(!overdue)).isEqualTo(overdue);
        assertThat(issue.path("overdueMinutes").asLong(-1)).isEqualTo(overdueMinutes);
    }

    private void verifyAdministration(Client administrator, Client manager, Client night, String closedIssue,
                                      String pendingIssue) throws Exception {
        String pendingId = pendingIssue.substring(pendingIssue.lastIndexOf('/') + 1);
        var previousNotice = assertSingleNotice(night, "HANDOVER_REQUESTED", pendingId);
        mvc.perform(get("/api/admin").session(manager.session())).andExpect(status().isForbidden());
        write(administrator, "/api/admin/stores",
            Map.of("name", "南街店", "zoneId", "Asia/Shanghai", "businessDayStart", "06:00"), 204);
        var south = read(administrator, "/api/admin").path("stores").valueStream()
            .filter(store -> "南街店".equals(store.path("name").asText())).findFirst().orElseThrow();
        String storeId = south.path("id").asText();
        write(administrator, "/api/admin/stores/" + storeId + "/shifts",
            Map.of("name", "早班", "startsAt", "07:00", "endsAt", "15:00"), 204);
        var shift = read(administrator, "/api/admin").path("shifts").valueStream()
            .filter(row -> storeId.equals(row.path("storeId").asText())).findFirst().orElseThrow();
        String shiftId = shift.path("id").asText();

        var transfer = Map.of("displayName", "夜班店员", "role", "STAFF", "storeId", storeId,
            "shiftIds", List.of(shiftId), "enabled", true, "canManage", false);
        String nightPath = "/api/admin/users/night";
        update(administrator, "/api/admin/users/manager", Map.of("displayName", "北街店店长", "role", "MANAGER",
            "storeId", "north-street", "shiftIds", List.of(), "enabled", false, "canManage", false), 409);
        write(administrator, "/api/admin/users", Map.of("username", "new-north-staff", "displayName", "待开通夜班店员",
            "storeId", "north-street", "role", "STAFF", "shiftIds", List.of("night-shift"), "password", PASSWORD), 204);
        update(administrator, nightPath, transfer, 409);
        write(manager, pendingIssue + "/reassignments",
            Map.of("accountId", "another-morning", "shiftId", "morning-shift", "note", "调整店员班次"), 200);
        update(administrator, nightPath, transfer, 204);
        mvc.perform(get("/api/workspace").session(night.session())).andExpect(status().isUnauthorized());
        var transferred = login("night");
        assertThat(read(transferred, "/api/workspace").path("stores").valueStream()
            .map(store -> store.path("id").asText()).toList()).containsExactly(storeId);
        assertThat(read(transferred, NOTIFICATIONS_PATH).path("total").asLong()).isZero();
        assertThat(unreadNoticeCount(transferred)).isZero();
        write(transferred, NOTIFICATIONS_PATH + "/" + previousNotice.path("id").asText() + "/read", Map.of(), 404);
        mvc.perform(get(closedIssue).session(transferred.session())).andExpect(status().isNotFound());
        assertThat(read(manager, closedIssue).path("found").path("by").path("id").asText()).isEqualTo("night");

        write(administrator, "/api/admin/users", Map.of("username", "south-staff", "displayName", "新店店员",
            "storeId", storeId, "role", "STAFF", "shiftIds", List.of(shiftId), "password", PASSWORD), 204);
        var newUser = login("south-staff");
        assertThat(read(newUser, "/api/session").path("mustChangePassword").asBoolean()).isTrue();
        mvc.perform(get("/api/workspace").session(newUser.session())).andExpect(status().isForbidden());
        String personalPassword = UUID.randomUUID().toString();
        write(newUser, "/api/session/password", Map.of("currentPassword", PASSWORD, "newPassword", personalPassword), 204);
        var active = login("south-staff", personalPassword);
        var user = read(administrator, "/api/admin").path("users").valueStream()
            .filter(row -> "south-staff".equals(row.path("username").asText())).findFirst().orElseThrow();
        write(administrator, "/api/admin/users/" + user.path("id").asText() + "/password", Map.of("password", PASSWORD), 204);
        mvc.perform(get("/api/session").session(active.session())).andExpect(status().isUnauthorized());
        var resetSession = login("south-staff");
        update(administrator, "/api/admin/users/" + user.path("id").asText(),
            Map.of("displayName", "新店店员", "role", "STAFF", "storeId", storeId,
                "shiftIds", List.of(), "enabled", false, "canManage", false), 204);
        mvc.perform(get("/api/session").session(resetSession.session())).andExpect(status().isUnauthorized());
    }

    private void verifyPlanning(Client hq, Client manager) throws Exception {
        String planningPath = "/api/planning";
        String templatesPath = planningPath + "/templates";
        String plansPath = planningPath + "/plans";
        mvc.perform(get(planningPath).session(manager.session())).andExpect(status().isForbidden());

        var staff = login("night");
        var directory = read(hq, planningPath);
        var store = directory.path("stores").valueStream()
            .filter(row -> "南街店".equals(row.path("name").asText())).findFirst().orElseThrow();
        String storeId = store.path("id").asText();
        String shiftId = directory.path("shifts").valueStream()
            .filter(row -> storeId.equals(row.path("storeId").asText())).findFirst().orElseThrow()
            .path("id").asText();
        assertThat(store.path("businessDate").asText()).isEqualTo("2026-06-11");

        var firstItem = Map.of("title", "清洁操作台", "area", "后厨", "createsIssue", true,
            "requiresPhotoOnFailure", false);
        var original = Map.of("title", "门店闭店检查", "items", List.of(firstItem));
        write(manager, templatesPath, original, 403);
        write(hq, templatesPath, original, 204);
        var template = read(hq, planningPath).path("templates").get(0);
        String templateId = template.path("id").asText();
        assertThat(template.path("version").asInt()).isEqualTo(1);
        assertThat(template.path("items").get(0).path("title").asText()).isEqualTo("清洁操作台");

        jdbc.update("INSERT INTO organizations VALUES ('other-org', '另一品牌')");
        jdbc.update("""
            INSERT INTO accounts (id, organization_id, username, display_name, role, password_hash)
            VALUES ('other-hq', 'other-org', 'other-hq', '另一品牌总部', 'HQ', ?)
            """, passwords.encode(PASSWORD));
        var otherHq = login("other-hq");
        assertThat(read(otherHq, planningPath).path("templates").size()).isZero();
        var otherOrganizationBacklog = read(otherHq, FOLLOW_UP_PATH);
        assertThat(otherOrganizationBacklog.path("stores").size()).isZero();
        assertThat(otherOrganizationBacklog.path("total").asLong()).isZero();
        mvc.perform(get(FOLLOW_UP_PATH + "?storeId=" + STORE_ID).session(otherHq.session()))
            .andExpect(status().isNotFound());
        write(otherHq, templatesPath, original, 204);
        var outsideTemplateId = read(otherHq, planningPath).path("templates").get(0).path("id").asText();
        assertThat(read(hq, planningPath).path("templates").size()).isEqualTo(1);
        update(otherHq, templatesPath + "/" + templateId,
            Map.of("title", "越权覆盖", "items", List.of(firstItem), "expectedVersion", 1), 404);
        write(hq, plansPath, Map.of("templateId", outsideTemplateId, "templateVersion", 1, "storeId", storeId,
            "shiftId", shiftId, "startsOn", "2026-06-11"), 404);
        write(otherHq, plansPath, Map.of("templateId", outsideTemplateId, "templateVersion", 1, "storeId", storeId,
            "shiftId", shiftId, "startsOn", "2026-06-11"), 404);
        write(hq, plansPath, Map.of("templateId", templateId, "templateVersion", 1, "storeId", storeId,
            "shiftId", "night-shift", "startsOn", "2026-06-11"), 404);

        var newPlan = Map.of("templateId", templateId, "templateVersion", 1, "storeId", storeId,
            "shiftId", shiftId, "startsOn", "2026-06-11");
        write(hq, plansPath, newPlan, 204);
        write(hq, plansPath, newPlan, 409);
        var plan = read(hq, planningPath).path("plans").valueStream()
            .filter(row -> templateId.equals(row.path("templateId").asText())).findFirst().orElseThrow();
        assertThat(plan.path("inspectionType").asText()).isEqualTo("CLOSING");
        String planPath = plansPath + "/" + plan.path("id").asText();
        var firstCheck = onlyInspection(staff, "2026-06-11");
        String firstCheckPath = "/api/inspections/" + firstCheck.path("id").asText();
        assertThat(firstCheck.path("title").asText()).isEqualTo("门店闭店检查");
        assertThat(OffsetDateTime.parse(firstCheck.path("dueAt").asText()).toInstant())
            .isEqualTo(Instant.parse("2026-06-11T07:00:00Z"));
        assertThat(texts(firstCheck.path("allowedActions"))).containsExactly("SUBMIT");
        mvc.perform(get(firstCheckPath).session(manager.session())).andExpect(status().isNotFound());
        var firstDetail = read(staff, firstCheckPath);
        assertThat(firstDetail.path("items").get(0).path("title").asText()).isEqualTo("清洁操作台");
        write(staff, firstCheckPath + "/submit", Map.of("items", List.of(Map.of(
            "itemId", firstDetail.path("items").get(0).path("id").asText(), "result", "PASS"))), 200);
        String closedOpeningIssueId = verifyOpeningCheck(hq, manager, staff, storeId, shiftId, templateId);

        var secondItem = Map.of("title", "清洁并拍照确认操作台", "area", "备餐区", "createsIssue", true,
            "requiresPhotoOnFailure", true);
        var revision = Map.of("title", "门店闭店检查新版", "items", List.of(secondItem), "expectedVersion", 1);
        update(hq, templatesPath + "/" + templateId, revision, 204);
        update(hq, templatesPath + "/" + templateId, revision, 409);
        assertThat(read(hq, planningPath).path("templates").get(0).path("version").asInt()).isEqualTo(2);

        clock.at.set(Instant.parse("2026-06-11T23:30:00Z"));
        generation.generate();
        var pinned = onlyInspection(staff, "2026-06-12");
        assertThat(pinned.path("title").asText()).isEqualTo("门店闭店检查");
        update(otherHq, planPath + "/version", Map.of("templateVersion", 2), 404);
        update(hq, planPath + "/version", Map.of("templateVersion", 2), 204);
        var selected = read(hq, planningPath).path("plans").valueStream()
            .filter(row -> plan.path("id").asText().equals(row.path("id").asText())).findFirst().orElseThrow();
        assertThat(selected.path("revisionStartsOn").asText()).isEqualTo("2026-06-13");

        clock.at.set(Instant.parse("2026-06-12T23:30:00Z"));
        generation.generate();
        generation.generate();
        var nextCheck = onlyInspection(staff, "2026-06-13");
        assertThat(nextCheck.path("title").asText()).isEqualTo("门店闭店检查新版");
        var now = read(staff, "/api/inspections/" + nextCheck.path("id").asText()).path("items").get(0);
        assertThat(now.path("title").asText()).isEqualTo("清洁并拍照确认操作台");
        assertThat(now.path("area").asText()).isEqualTo("备餐区");
        assertThat(now.path("requiresPhotoOnFailure").asBoolean()).isTrue();
        var history = read(staff, firstCheckPath);
        assertThat(history.path("title").asText()).isEqualTo("门店闭店检查");
        assertThat(history.path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(history.path("items").get(0).path("title").asText()).isEqualTo("清洁操作台");
        assertThat(history.path("items").get(0).path("requiresPhotoOnFailure").asBoolean()).isFalse();

        update(hq, templatesPath + "/" + templateId, Map.of("title", "计划停发前的新版本", "items", List.of(firstItem),
            "expectedVersion", 2), 204);
        update(hq, planPath + "/version", Map.of("templateVersion", 3), 204);
        write(otherHq, planPath + "/stop", Map.of(), 404);
        write(hq, planPath + "/stop", Map.of(), 204);
        var stopped = read(hq, planningPath).path("plans").valueStream()
            .filter(row -> row.path("id").asText().equals(plan.path("id").asText())).findFirst().orElseThrow();
        assertThat(stopped.path("endsBefore").asText()).isEqualTo("2026-06-14");
        assertThat(stopped.path("version").asInt()).isEqualTo(2);
        clock.at.set(Instant.parse("2026-06-13T23:30:00Z"));
        generation.generate();
        assertThat(read(staff, "/api/workspace?businessDate=2026-06-14").path("inspections").size()).isZero();
        onlyInspection(staff, "2026-06-13");
        verifyRoutineChecks(hq, staff, storeId, shiftId, templateId);
        notices.sweepOverdue();
        assertThat(noticesOf(login("south-manager"), "ISSUE_OVERDUE", closedOpeningIssueId)).isEmpty();
    }

    private JsonNode onlyInspection(Client staff, String date) throws Exception {
        var inspections = read(staff, "/api/workspace?businessDate=" + date).path("inspections");
        assertThat(inspections.size()).isEqualTo(1);
        return inspections.get(0);
    }

    private String verifyOpeningCheck(Client hq, Client otherStoreManager, Client staff,
                                    String storeId, String shiftId, String templateId) throws Exception {
        String date = "2026-06-11";
        var openingPlan = Map.of("storeId", storeId, "shiftId", shiftId, "templateId", templateId,
            "templateVersion", 1, "startsOn", date, "inspectionType", "OPENING");
        write(hq, "/api/planning/plans", openingPlan, 204);
        write(hq, "/api/planning/plans", openingPlan, 409);
        generation.generate();

        var checks = read(staff, "/api/workspace?businessDate=" + date).path("inspections").valueStream().toList();
        assertThat(checks).extracting(check -> check.path("inspectionType").asText())
            .containsExactlyInAnyOrder("OPENING", "CLOSING");
        var opening = checks.stream().filter(check -> "OPENING".equals(check.path("inspectionType").asText()))
            .findFirst().orElseThrow();
        assertThat(opening.path("businessDate").asText()).isEqualTo(date);
        assertThat(OffsetDateTime.parse(opening.path("dueAt").asText()).toInstant())
            .isEqualTo(Instant.parse("2026-06-10T23:00:00Z"));
        assertThat(opening.path("status").asText()).isEqualTo("OVERDUE");
        String openingPath = "/api/inspections/" + opening.path("id").asText();
        mvc.perform(get(openingPath).session(otherStoreManager.session())).andExpect(status().isNotFound());
        var detail = read(staff, openingPath);
        assertThat(detail.path("inspectionType").asText()).isEqualTo("OPENING");
        var result = write(staff, openingPath + "/submit", Map.of("items", List.of(Map.of(
            "itemId", detail.path("items").get(0).path("id").asText(), "result", "FAIL", "note", "操作台需要清洁"))), 200);
        assertThat(result.path("inspectionType").asText()).isEqualTo("OPENING");
        assertThat(result.path("status").asText()).isEqualTo("SUBMITTED");

        var issueId = result.path("items").get(0).path("issueId").asText();
        assertThat(issueId).isNotBlank();
        String issuePath = "/api/issues/" + issueId;
        var attempt = write(staff, issuePath + "/attempts",
            Map.of("note", "已清洁操作台", "attachmentId", attachment(staff.username(), storeId)), 200);
        var reviewPath = issuePath + "/attempts/" + attempt.path("attempts").get(0).path("id").asText() + "/review";
        write(otherStoreManager, reviewPath, Map.of("decision", "APPROVE"), 404);
        jdbc.update("""
            INSERT INTO accounts (id, organization_id, username, display_name, role, store_id, password_hash)
            VALUES ('south-manager', 'org-demo', 'south-manager', '南街店长', 'MANAGER', ?, ?)
            """, storeId, passwords.encode(PASSWORD));
        var closed = write(login("south-manager"), reviewPath, Map.of("decision", "APPROVE"), 200);
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("inspection").path("id").asText()).isEqualTo(opening.path("id").asText());
        assertThat(read(hq, issuePath).path("timeline").valueStream().map(event -> event.path("type").asText()).toList())
            .containsExactly("CREATED", "FIX_SUBMITTED", "CLOSED");

        var planId = read(hq, "/api/planning").path("plans").valueStream()
            .filter(row -> storeId.equals(row.path("storeId").asText()) && "OPENING".equals(row.path("inspectionType").asText()))
            .findFirst().orElseThrow().path("id").asText();
        write(hq, "/api/planning/plans/" + planId + "/stop", Map.of(), 204);
        return issueId;
    }

    private void verifyRoutineChecks(Client hq, Client staff, String storeId, String shiftId, String templateId)
            throws Exception {
        var date = "2026-06-14";
        var rounds = List.of(
            Map.of("name", "午间巡检", "startsAt", "11:00", "endsAt", "11:45"),
            Map.of("name", "夜间巡检", "startsAt", "23:45", "endsAt", "00:15"),
            Map.of("name", "凌晨巡检", "startsAt", "05:30", "endsAt", "06:00"));
        var plan = Map.of("storeId", storeId, "shiftId", shiftId, "templateId", templateId, "templateVersion", 1,
            "startsOn", date, "inspectionType", "ROUTINE", "rounds", rounds);
        String plansPath = "/api/planning/plans";
        var invalid = new HashMap<String, Object>(plan);
        invalid.put("rounds", List.of(rounds.getFirst(), Map.of("name", "重叠巡检", "startsAt", "11:30", "endsAt", "12:00")));
        write(hq, plansPath, invalid, 400);
        invalid.put("rounds", List.of(Map.of("name", "越界巡检", "startsAt", "05:30", "endsAt", "06:30")));
        write(hq, plansPath, invalid, 400);
        write(hq, plansPath, plan, 204);
        write(hq, plansPath, plan, 409);
        update(hq, "/api/admin/stores/" + storeId,
            Map.of("name", "南街店", "zoneId", "Asia/Shanghai", "businessDayStart", "11:15"), 409);
        var configured = read(hq, "/api/planning").path("plans").valueStream()
            .filter(row -> "ROUTINE".equals(row.path("inspectionType").asText())).findFirst().orElseThrow();
        assertThat(configured.path("rounds").valueStream().map(row -> row.path("name").asText()).toList())
            .containsExactly("午间巡检", "夜间巡检", "凌晨巡检");
        assertThat(LocalTime.parse(configured.path("rounds").get(0).path("startsAt").asText()))
            .isEqualTo(LocalTime.of(11, 0));
        String planId = configured.path("id").asText();

        var checks = routineInspections(staff, date);
        assertThat(checks).extracting(check -> check.path("roundNumber").asInt()).containsExactly(1, 2, 3);
        assertThat(checks).extracting(check -> check.path("roundName").asText())
            .containsExactly("午间巡检", "夜间巡检", "凌晨巡检");
        assertThat(checks).allSatisfy(check -> {
            assertThat(check.path("status").asText()).isEqualTo("UPCOMING");
            assertThat(texts(check.path("allowedActions"))).isEmpty();
        });
        assertThat(inspectInstant(checks.getFirst(), "availableAt")).isEqualTo(Instant.parse("2026-06-14T03:00:00Z"));
        assertThat(inspectInstant(checks.get(1), "dueAt")).isEqualTo(Instant.parse("2026-06-14T16:15:00Z"));
        assertThat(inspectInstant(checks.getLast(), "dueAt")).isEqualTo(Instant.parse("2026-06-14T22:00:00Z"));

        generation.generate();
        generation.generate();
        assertThat(routineInspections(staff, date)).extracting(check -> check.path("id").asText())
            .containsExactlyElementsOf(checks.stream().map(check -> check.path("id").asText()).toList());
        String firstPath = "/api/inspections/" + checks.getFirst().path("id").asText();
        String secondPath = "/api/inspections/" + checks.get(1).path("id").asText();
        var firstItem = read(staff, firstPath).path("items").get(0);
        var failure = Map.of("items", List.of(Map.of("itemId", firstItem.path("id").asText(),
            "result", "FAIL", "note", "操作台未清洁")));
        write(staff, firstPath + "/submit", failure, 409);

        clock.at.set(Instant.parse("2026-06-14T03:00:00Z"));
        var started = read(staff, firstPath);
        assertThat(started.path("status").asText()).isEqualTo("PENDING");
        assertThat(texts(started.path("allowedActions"))).containsExactly("SUBMIT");
        var issueId = write(staff, firstPath + "/submit", failure, 200)
            .path("items").get(0).path("issueId").asText();
        assertThat(issueId).isNotBlank();
        var backlog = read(hq, FOLLOW_UP_PATH);
        assertThat(backlog.path("issues").valueStream().map(row -> row.path("storeId").asText()).toList())
            .containsExactly(STORE_ID, storeId);
        assertThat(storeBacklog(backlog, storeId).path("openCount").asLong()).isEqualTo(1);
        assertThat(storeBacklog(backlog, storeId).path("overdueCount").asLong()).isZero();
        var storeQueue = read(hq, FOLLOW_UP_PATH + "?storeId=" + storeId);
        assertThat(storeQueue.path("total").asLong()).isEqualTo(1);
        assertThat(storeQueue.path("issues").get(0).path("id").asText()).isEqualTo(issueId);
        assertThat(storeBacklog(storeQueue, STORE_ID).path("overdueCount").asLong()).isEqualTo(1);
        String issuePath = "/api/issues/" + issueId;
        var attempt = write(staff, issuePath + "/attempts", fix(attachment(staff.username(), storeId)), 200);
        var reviewPath = issuePath + "/attempts/" + attempt.path("attempts").get(0).path("id").asText() + "/review";
        var closed = write(login("south-manager"), reviewPath, Map.of("decision", "APPROVE"), 200);
        assertThat(closed.path("status").asText()).isEqualTo("CLOSED");
        assertThat(closed.path("inspection").path("id").asText()).isEqualTo(checks.getFirst().path("id").asText());

        var second = read(staff, secondPath);
        assertThat(second.path("status").asText()).isEqualTo("UPCOMING");
        var secondItem = second.path("items").get(0);
        assertThat(secondItem.path("id").asText()).isNotEqualTo(firstItem.path("id").asText());
        assertThat(secondItem.path("result").isNull()).isTrue();
        clock.at.set(Instant.parse("2026-06-14T16:16:00Z"));
        assertThat(read(staff, secondPath).path("status").asText()).isEqualTo("OVERDUE");
        var submitted = write(staff, secondPath + "/submit",
            Map.of("items", List.of(Map.of("itemId", secondItem.path("id").asText(), "result", "PASS"))), 200);
        assertThat(submitted.path("status").asText()).isEqualTo("SUBMITTED");

        update(hq, plansPath + "/" + planId + "/version", Map.of("templateVersion", 2), 204);
        clock.at.set(Instant.parse("2026-06-14T22:00:00Z"));
        generation.generate();
        var nextDay = routineInspections(staff, "2026-06-15");
        assertThat(nextDay).extracting(check -> check.path("roundNumber").asInt()).containsExactly(1, 2, 3);
        assertThat(nextDay).extracting(check -> check.path("title").asText()).containsOnly("门店闭店检查新版");
        var firstHistory = read(staff, firstPath);
        assertThat(firstHistory.path("items").get(0).path("title").asText()).isEqualTo("清洁操作台");
        assertThat(inspectInstant(firstHistory, "availableAt")).isEqualTo(inspectInstant(checks.getFirst(), "availableAt"));
    }

    private List<JsonNode> routineInspections(Client staff, String date) throws Exception {
        return read(staff, "/api/workspace?businessDate=" + date).path("inspections").valueStream()
            .filter(check -> "ROUTINE".equals(check.path("inspectionType").asText())).toList();
    }

    private Instant inspectInstant(JsonNode check, String field) {
        return OffsetDateTime.parse(check.path(field).asText()).toInstant();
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
        return attachment(uploader, "north-street");
    }

    private String attachment(String uploader, String storeId) {
        var id = UUID.randomUUID().toString();
        jdbc.update("""
            INSERT INTO attachments (id, store_id, uploader_id, object_key, file_name, content_type, byte_size)
            VALUES (?, ?, ?, ?, '证据.png', 'image/png', 64)
            """, id, storeId, uploader, "photos/" + id);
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
        return login(username, PASSWORD);
    }

    private Client login(String username, String password) throws Exception {
        var csrf = mvc.perform(get("/api/csrf")).andExpect(status().isOk()).andReturn();
        var anonymous = (MockHttpSession) csrf.getRequest().getSession(false);
        var token = body(csrf);
        var loggedIn = mvc.perform(post("/api/session").session(anonymous).contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .param("username", username).param("password", password)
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

    private void update(Client client, String path, Map<String, ?> payload, int expected) throws Exception {
        mvc.perform(put(path).session(client.session()).header(client.header(), client.token())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(payload)))
            .andExpect(status().is(expected));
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
