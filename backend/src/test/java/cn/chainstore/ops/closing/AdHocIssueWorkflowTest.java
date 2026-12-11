package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.chainstore.ops.notification.IssueNoticePublisher;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class AdHocIssueWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "report_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String REPORTS = "/api/issues/reports";
    private static final String TARGETS = "/api/issues/report-targets";
    private static final String WEEK = "/api/reports/weekly?weekStart=2026-06-08";
    private static final Instant BEFORE_MONDAY_CUTOFF = Instant.parse("2026-06-14T21:59:00Z");

    @Autowired IssueNoticePublisher notices;
    @Autowired ClosingGeneration generation;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
    }

    @BeforeAll
    static void seedStoreWithoutPlans(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("""
            INSERT INTO stores VALUES ('annex', 'org-demo', '无计划门店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts
            SELECT 'annex-' || id, 'annex', name, starts_at, ends_at FROM store_shifts WHERE store_id = 'north-street';
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT 'annex-' || id, organization_id, 'annex', 'annex-' || username, display_name, role, password_hash
            FROM accounts WHERE store_id = 'north-street';
            INSERT INTO staff_shifts
            SELECT 'annex-' || account_id, 'annex', 'annex-' || shift_id FROM staff_shifts WHERE store_id = 'north-street';
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash,
                                  enabled, must_change_password)
            SELECT flag.id, a.organization_id, a.store_id, flag.id, flag.id, 'STAFF', a.password_hash,
                   flag.enabled, flag.must_change FROM accounts a
            CROSS JOIN (VALUES ('disabled', false, false), ('pending', true, true)) AS flag(id, enabled, must_change)
            WHERE a.id = 'night';
            INSERT INTO staff_shifts VALUES ('disabled','north-street','night-shift'),('pending','north-street','night-shift');
            """);
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void rejectsInvalidTargetDetailsAndPhotosWithoutPartialWrites() throws Exception {
        Client night = login("night");
        Client manager = login("manager");
        Client hq = login("hq");
        JsonNode targets = read(manager, TARGETS);
        assertThat(targets.get("storeId").asText()).isEqualTo("north-street");
        assertThat(values(targets.get("targets"), "accountId")).containsExactlyInAnyOrder("night", "morning");
        assertThat(values(read(night, TARGETS).get("targets"), "accountId")).containsExactly("night");
        mvc.perform(get(TARGETS).session(hq.session())).andExpect(status().isForbidden());

        Map<String, String> report = report("night", "night-shift");
        String photo = attachment("night");
        report.put("attachmentId", photo);
        int issuesBefore = count("SELECT count(*) FROM issues");
        int eventsBefore = count("SELECT count(*) FROM issue_events");
        int noticesBefore = count("SELECT count(*) FROM issue_notifications WHERE kind='REPORT_ASSIGNED'");
        write(hq, REPORTS, report, 403);
        write(night, REPORTS, with(report, "accountId", "morning"), 403);
        write(night, REPORTS, with(report, "shiftId", "morning-shift"), 400);
        write(manager, REPORTS, report("annex-night", "annex-night-shift"), 400);
        write(manager, REPORTS, report("disabled", "night-shift"), 400);
        write(manager, REPORTS, report("pending", "night-shift"), 400);
        for (String field : List.of("title", "area", "note")) {
            write(night, REPORTS, with(report, field, "  "), 400);
        }
        write(night, REPORTS, with(report, "requestId", "invalid"), 400);
        write(night, REPORTS, with(report, "title", "长".repeat(121)), 400);
        write(night, REPORTS, with(report, "area", "长".repeat(81)), 400);
        write(night, REPORTS, with(report, "note", "长".repeat(2001)), 400);
        write(night, REPORTS, with(report, "attachmentId", attachment("morning")), 404);
        write(night, REPORTS, with(report, "attachmentId", attachment("annex-night", "annex")), 404);
        assertThat(count("SELECT count(*) FROM issues")).isEqualTo(issuesBefore);
        assertThat(count("SELECT count(*) FROM issue_events")).isEqualTo(eventsBefore);
        assertThat(count("SELECT count(*) FROM issue_notifications WHERE kind='REPORT_ASSIGNED'")).isEqualTo(noticesBefore);
        assertThat(count("SELECT count(*) FROM attachments WHERE id=? AND claimed_at IS NULL", photo)).isOne();
    }

    @Test
    void rollsBackTheReportAndReleasesItsPhotoWhenAssignmentNotificationFails() throws Exception {
        clock.at.set(Instant.parse("2026-06-05T09:00:00Z"));
        Client manager = login("manager");
        String photo = attachment(manager.username());
        Map<String, String> report = with(report("night", "night-shift"), "attachmentId", photo);
        int issuesBefore = count("SELECT count(*) FROM issues");
        int eventsBefore = count("SELECT count(*) FROM issue_events");
        // 让建单的最后一步在真实事务里失败，随后用同一请求和现场照重试。
        jdbc.execute("ALTER TABLE issue_notifications ADD CONSTRAINT test_reject_assigned CHECK (kind <> 'REPORT_ASSIGNED') NOT VALID");
        try {
            assertThatThrownBy(() -> mvc.perform(manager.post(REPORTS).content(json.writeValueAsBytes(report))))
                .hasStackTraceContaining("test_reject_assigned");
        } finally {
            jdbc.execute("ALTER TABLE issue_notifications DROP CONSTRAINT test_reject_assigned");
        }
        assertThat(count("SELECT count(*) FROM issues")).isEqualTo(issuesBefore);
        assertThat(count("SELECT count(*) FROM issue_events")).isEqualTo(eventsBefore);
        assertThat(count("SELECT count(*) FROM issue_reports WHERE request_id=?", UUID.fromString(report.get("requestId")))).isZero();
        assertThat(count("SELECT count(*) FROM attachments WHERE id=? AND claimed_at IS NULL", photo)).isOne();
        JsonNode retried = write(manager, REPORTS, report, 200);
        assertThat(retried.at("/found/attachmentId").asText()).isEqualTo(photo);
        assertNotice(login("night"), retried.get("id").asText(), "REPORT_ASSIGNED", 1);
    }

    @Test
    void concurrentManagerReportIsProcessedOnceAndClosedAcrossBusinessWeeks() throws Exception {
        clock.at.set(BEFORE_MONDAY_CUTOFF);
        Client manager = login("annex-manager");
        Client night = login("annex-night");
        Client morning = login("annex-morning");
        Client outsider = login("manager");
        Client hq = login("hq");
        Map<String, String> payload = report("annex-night", "annex-night-shift");
        String photo = attachment(manager.username(), "annex");
        payload.put("attachmentId", photo);
        JsonNode issue;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            CountDownLatch start = new CountDownLatch(1);
            Callable<JsonNode> send = () -> {
                start.await();
                return write(manager, REPORTS, payload, 200);
            };
            Future<JsonNode> first = pool.submit(send);
            Future<JsonNode> second = pool.submit(send);
            start.countDown();
            issue = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS).get("id")).isEqualTo(issue.get("id"));
        }
        String id = issue.get("id").asText();
        String path = "/api/issues/" + id;
        Instant due = BEFORE_MONDAY_CUTOFF.plus(Duration.ofHours(24));
        assertThat(issue.get("code").asText()).matches("YC-[0-9]+");
        assertThat(issue.get("source").asText()).isEqualTo("AD_HOC");
        assertThat(issue.get("inspection").isNull()).isTrue();
        assertThat(issue.get("area").asText()).isEqualTo(payload.get("area"));
        assertThat(issue.at("/found/attachmentId").asText()).isEqualTo(photo);
        assertThat(issue.at("/found/by/id").asText()).isEqualTo(manager.username());
        assertThat(issue.at("/assignee/id").asText()).isEqualTo(night.username());
        assertThat(issue.get("businessDate").asText()).isEqualTo("2026-06-14");
        assertThat(values(issue.get("timeline"), "type")).containsExactly("CREATED");
        assertNotice(night, id, "REPORT_ASSIGNED", 1);
        assertNotice(morning, id, "REPORT_ASSIGNED", 0);
        assertThat(read(night, "/api/workspace").at("/issues/0/source").asText()).isEqualTo("AD_HOC");
        mvc.perform(get(path).session(outsider.session())).andExpect(status().isNotFound());
        write(manager, REPORTS, with(payload, "note", "更新后的说明"), 409);
        write(manager, REPORTS, with(payload, "requestId", UUID.randomUUID().toString()), 409);

        String filtered = WEEK + "&storeId=annex";
        JsonNode report = read(hq, filtered);
        assertOnlyAdHoc(report.get("summary"), 1, 1);
        assertOnlyAdHoc(report.at("/daily/6/stats"), 1, 1);
        assertOnlyAdHoc(read(manager, WEEK).at("/byStore/0/stats"), 1, 1);
        assertThat(report.get("recurring").size()).isZero();
        mvc.perform(get(filtered).session(outsider.session())).andExpect(status().isNotFound());
        String handover = write(night, path + "/handovers", Map.of("targetShiftId", "annex-morning-shift",
            "done", "已封锁漏水处", "next", "请检查管路"), 200).at("/handover/id").asText();
        assertNotice(morning, id, "HANDOVER_REQUESTED", 1);
        clock.at.set(due.plusSeconds(60));
        write(morning, path + "/handovers/" + handover + "/accept", Map.of(), 200);
        notices.sweepOverdue();
        assertNotice(manager, id, "ISSUE_OVERDUE", 1);
        JsonNode backlog = read(hq, "/api/follow-up?storeId=annex&overdueOnly=true");
        assertThat(backlog.get("total").asLong()).isOne();
        assertThat(backlog.at("/issues/0/source").asText()).isEqualTo("AD_HOC");
        write(manager, path + "/follow-ups", Map.of("note", "等待换管"), 200);
        write(manager, path + "/reassignments", Map.of("accountId", night.username(),
            "shiftId", "annex-night-shift", "note", "由维修夜班跟进"), 200);
        assertNotice(night, id, "REASSIGNED", 1);

        String firstPhoto = attachment(night.username(), "annex");
        JsonNode firstFix = write(night, path + "/attempts", Map.of("note", "管路已换", "attachmentId", firstPhoto), 200);
        String firstReview = path + "/attempts/" + firstFix.at("/attempts/0/id").asText() + "/review";
        write(manager, firstReview, Map.of("decision", "RETURN", "reason", "接头仍漏水"), 200);
        assertNotice(night, id, "FIX_RETURNED", 1);
        String secondPhoto = attachment(night.username(), "annex");
        JsonNode secondFix = write(night, path + "/attempts", Map.of("note", "重新密封", "attachmentId", secondPhoto), 200);
        assertNotice(manager, id, "REVIEW_REQUESTED", 2);
        String secondReview = path + "/attempts/" + secondFix.at("/attempts/1/id").asText() + "/review";
        JsonNode closed = write(manager, secondReview, Map.of("decision", "APPROVE"), 200);
        assertThat(values(closed.get("attempts"), "attachmentId")).containsExactly(firstPhoto, secondPhoto);
        assertThat(closed.at("/found/attachmentId").asText()).isEqualTo(photo);
        assertThat(OffsetDateTime.parse(closed.get("dueAt").asText()).toInstant()).isEqualTo(due);
        assertThat(values(closed.get("timeline"), "type")).containsExactly("CREATED", "HANDOVER_REQUESTED",
            "HANDOVER_ACCEPTED", "FOLLOW_UP_NOTED", "REASSIGNED", "FIX_SUBMITTED", "RETURNED", "FIX_RESUBMITTED", "CLOSED");
        assertNotice(night, id, "ISSUE_CLOSED", 1);
        assertThat(write(manager, REPORTS, payload, 200).get("status").asText()).isEqualTo("CLOSED");
        assertThat(read(hq, "/api/follow-up?storeId=annex").get("total").asLong()).isZero();
        assertOnlyAdHoc(read(hq, filtered).get("summary"), 1, 0);
        assertOnlyAdHoc(read(manager, "/api/reports/weekly?weekStart=2026-06-15").get("summary"), 0, 0);
    }

    @Test
    void staffReportsDoNotChangePlannedInspectionMetricsOrRepeatedItemRanking() throws Exception {
        clock.at.set(NIGHT);
        Client night = login("night");
        Client hq = login("hq");
        generation.generate();
        String inspectionId = read(night, "/api/workspace").at("/inspections/0/id").asText();
        String inspection = "/api/inspections/" + inspectionId;
        JsonNode items = read(night, inspection).get("items");
        JsonNode failed = items.get(0);
        String inspectionPhoto = attachment("night");
        List<Map<String, String>> results = items.valueStream().map(item -> item.equals(failed)
            ? Map.of("itemId", item.get("id").asText(), "result", "FAIL", "note", "地面积水", "attachmentId", inspectionPhoto)
            : Map.of("itemId", item.get("id").asText(), "result", "PASS")).toList();
        JsonNode submitted = write(night, inspection + "/submit", Map.of("items", results), 200);
        String original = submitted.at("/items/0/issueId").asText();
        assertThat(read(hq, "/api/issues/" + original).at("/inspection/id").asText()).isEqualTo(inspectionId);
        Map<String, String> payload = report("night", "night-shift");
        payload.put("title", failed.get("title").asText());
        payload.put("area", failed.get("area").asText());
        write(night, REPORTS, with(payload, "attachmentId", inspectionPhoto), 409);
        JsonNode first = write(night, REPORTS, payload, 200);
        Client morning = login("morning");
        String staffPhoto = attachment(morning.username());
        Map<String, String> another = with(payload, "accountId", morning.username());
        another.put("shiftId", "morning-shift");
        another.put("attachmentId", staffPhoto);
        JsonNode second = write(morning, REPORTS, another, 200);
        assertThat(second.get("id")).isNotEqualTo(first.get("id"));
        assertThat(first.at("/found/attachmentId").isNull()).isTrue();
        assertThat(second.at("/found/attachmentId").asText()).isEqualTo(staffPhoto);
        assertNotice(night, first.get("id").asText(), "REPORT_ASSIGNED", 0);
        JsonNode mixed = read(hq, WEEK + "&storeId=north-street");
        JsonNode stats = mixed.get("summary");
        assertThat(stats.get("onTimeCount").asLong()).isOne();
        assertThat(stats.get("issueCount").asLong()).isOne();
        assertThat(stats.get("openIssueCount").asLong()).isOne();
        assertThat(stats.get("adHocIssueCount").asLong()).isEqualTo(2);
        assertThat(stats.get("openAdHocIssueCount").asLong()).isEqualTo(2);
        assertThat(mixed.at("/daily/2/stats")).isEqualTo(stats);
        assertThat(mixed.get("recurring").size()).isZero();
    }

    private static Map<String, String> report(String account, String shift) {
        return new HashMap<>(Map.of("requestId", UUID.randomUUID().toString(), "title", "冷柜渗水", "area", "后厨",
            "note", "在冷柜左侧发现积水", "accountId", account, "shiftId", shift));
    }

    private static Map<String, String> with(Map<String, String> payload, String key, String value) {
        Map<String, String> changed = new HashMap<>(payload);
        changed.put(key, value);
        return changed;
    }

    private int count(String sql, Object... params) {
        return jdbc.queryForObject(sql, Integer.class, params);
    }

    private static List<String> values(JsonNode rows, String field) {
        return rows.valueStream().map(row -> row.get(field).asText()).toList();
    }

    private void assertNotice(Client client, String id, String kind, int expected) throws Exception {
        long matches = read(client, "/api/notifications").get("items").valueStream()
            .filter(row -> row.get("issueId").asText().equals(id) && row.get("kind").asText().equals(kind)).count();
        assertThat(matches).as("%s 收到的 %s", client.username(), kind).isEqualTo(expected);
    }

    private static void assertOnlyAdHoc(JsonNode stats, long issues, long open) {
        for (String field : List.of("onTimeCount", "lateCount", "missedCount", "pendingCount", "issueCount", "openIssueCount")) {
            assertThat(stats.get(field).asLong()).as(field).isZero();
        }
        assertThat(stats.get("adHocIssueCount").asLong()).isEqualTo(issues);
        assertThat(stats.get("openAdHocIssueCount").asLong()).isEqualTo(open);
    }
}
