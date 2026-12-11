package cn.chainstore.ops.closing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import cn.chainstore.ops.notification.IssueNoticePublisher;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class WebhookWorkflowTest extends WorkflowTestSupport {
    private static final String SCHEMA = "webhook_workflow_" + UUID.randomUUID().toString().replace("-", "");
    private static final String NORTH = "north-street";
    private static final String NIGHT_SHIFT = "night-shift";
    private static final String MORNING_SHIFT = "morning-shift";
    private static final String HANDOVER = "HANDOVER_REQUESTED";
    private static final String REVIEW = "REVIEW_REQUESTED";
    private static final String RETURNED = "FIX_RETURNED";
    private static final String OVERDUE = "ISSUE_OVERDUE";
    private static final String ESCALATED = "ISSUE_ESCALATED";
    private static final int ESCALATION_HOURS = 2;
    private static final int CONCURRENCY_TIMEOUT_SECONDS = 30;

    @Autowired IssueNoticePublisher notices;
    @Autowired PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        configureSchema(properties, SCHEMA);
        properties.add("chainstore.issue.escalation-hours", () -> ESCALATION_HOURS);
        properties.add("chainstore.notification.webhooks", () -> """
            [
              {"id":"demo-wide","provider":"WEBHOOK","url":"https://example.invalid/demo","secret":"fixture-only",
               "organizationId":"org-demo","events":["HANDOVER_REQUESTED","REVIEW_REQUESTED","FIX_RETURNED",
                   "ISSUE_OVERDUE","ISSUE_ESCALATED"]},
              {"id":"north-review","provider":"WEBHOOK","url":"https://example.invalid/north","secret":"fixture-only",
               "organizationId":"org-demo","storeId":"north-street",
               "events":["HANDOVER_REQUESTED","REVIEW_REQUESTED","ISSUE_ESCALATED"]},
              {"id":"annex-queue","provider":"WEBHOOK","url":"https://example.invalid/annex","secret":"fixture-only",
               "organizationId":"org-demo","storeId":"annex","events":["HANDOVER_REQUESTED"]},
              {"id":"other-wide","provider":"WEBHOOK","url":"https://example.invalid/other","secret":"fixture-only",
               "organizationId":"org-other","events":["HANDOVER_REQUESTED","ISSUE_OVERDUE","ISSUE_ESCALATED"]}
            ]
            """);
    }

    @BeforeAll
    static void fixtures(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        // 用可控时钟及手动扫描验证阈值，测试地址不会被后台投递。
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('org-other', '其他组织');
            INSERT INTO stores VALUES ('annex', 'org-demo', '西街店', 'Asia/Shanghai', '06:00'),
                                      ('island', 'org-other', '海岛店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts
            SELECT s.id || '-' || sh.id, s.id, sh.name, sh.starts_at, sh.ends_at
            FROM store_shifts sh CROSS JOIN stores s
            WHERE sh.store_id = 'north-street' AND s.id IN ('annex', 'island');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
            SELECT s.id || '-' || a.id, s.organization_id, s.id, s.id || '-' || a.username,
                   a.display_name, a.role, a.password_hash
            FROM accounts a CROSS JOIN stores s
            WHERE a.store_id = 'north-street' AND s.id IN ('annex', 'island');
            INSERT INTO staff_shifts
            SELECT s.id || '-' || m.account_id, s.id, s.id || '-' || m.shift_id
            FROM staff_shifts m CROSS JOIN stores s
            WHERE m.store_id = 'north-street' AND s.id IN ('annex', 'island');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash, enabled)
            SELECT extra.id, a.organization_id, a.store_id, extra.id, extra.id, a.role, a.password_hash, extra.enabled
            FROM accounts a JOIN (VALUES ('second-manager', 'manager', true), ('disabled-manager', 'manager', false),
                                           ('second-morning', 'morning', true)) AS extra(id, original, enabled)
                 ON extra.original = a.id;
            INSERT INTO staff_shifts VALUES ('second-morning', 'north-street', 'morning-shift');
            """);
    }

    @AfterAll
    static void dropSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void queuesRealHandoverAndReviewActionsByTargetAndRollsBackWithTheBusinessAction() throws Exception {
        clock.at.set(NIGHT);
        Client night = login("night");
        Client morning = login("morning");
        Client manager = login("manager");
        String issueId = report(night, NIGHT_SHIFT).get("id").asText();
        assertThat(queued(issueId)).isEmpty();

        TransactionTemplate transactions = new TransactionTemplate(transactionManager);
        transactions.executeWithoutResult(transaction -> {
            String rolledBackHandover = assertDoesNotThrow(() -> handover(night, issueId, MORNING_SHIFT));
            assertThat(queued(issueId)).containsExactlyInAnyOrder(
                new Delivery("demo-wide", HANDOVER, rolledBackHandover),
                new Delivery("north-review", HANDOVER, rolledBackHandover));
            transaction.setRollbackOnly();
        });
        assertThat(queued(issueId)).isEmpty();
        assertThat(read(night, issuePath(issueId)).get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(noticeItems(morning, issueId, HANDOVER)).isEmpty();

        String handoverId = handover(night, issueId, MORNING_SHIFT);
        transactions.executeWithoutResult(transaction -> notices.handoverRequested(issueId, NORTH, MORNING_SHIFT,
            night.username(), handoverId, OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)));
        assertThat(noticeItems(morning, issueId, HANDOVER)).hasSize(1);
        assertThat(noticeItems(login("second-morning"), issueId, HANDOVER)).hasSize(1);
        write(morning, issuePath(issueId) + "/handovers/" + handoverId + "/accept", Map.of(), 200);

        String firstAttempt = submitFix(morning, NORTH, issueId, 0);
        write(manager, reviewPath(issueId, firstAttempt), Map.of("decision", "RETURN", "reason", "仍有积水"), 200);
        String secondAttempt = submitFix(morning, NORTH, issueId, 1);
        JsonNode closed = write(manager, reviewPath(issueId, secondAttempt), Map.of("decision", "APPROVE"), 200);
        assertThat(closed.get("status").asText()).isEqualTo("CLOSED");
        assertThat(noticeItems(manager, issueId, REVIEW)).hasSize(2);
        assertThat(noticeItems(morning, issueId, RETURNED)).hasSize(1);
        assertThat(queued(issueId)).containsExactlyInAnyOrder(
            new Delivery("demo-wide", HANDOVER, handoverId), new Delivery("north-review", HANDOVER, handoverId),
            new Delivery("demo-wide", REVIEW, firstAttempt), new Delivery("north-review", REVIEW, firstAttempt),
            new Delivery("demo-wide", RETURNED, firstAttempt),
            new Delivery("demo-wide", REVIEW, secondAttempt), new Delivery("north-review", REVIEW, secondAttempt));

        Client annexNight = login("annex-night");
        String annexIssue = report(annexNight, "annex-night-shift").get("id").asText();
        String annexHandover = handover(annexNight, annexIssue, "annex-morning-shift");
        assertThat(queued(annexIssue)).containsExactlyInAnyOrder(
            new Delivery("demo-wide", HANDOVER, annexHandover), new Delivery("annex-queue", HANDOVER, annexHandover));

        Client islandNight = login("island-night");
        String islandIssue = report(islandNight, "island-night-shift").get("id").asText();
        String islandHandover = handover(islandNight, islandIssue, "island-morning-shift");
        assertThat(queued(islandIssue)).containsExactly(new Delivery("other-wide", HANDOVER, islandHandover));
    }

    @Test
    void honorsStrictEscalationThresholdsDuringStoreClosureAndDeduplicatesConcurrentScans() throws Exception {
        clock.at.set(Instant.parse("2026-12-12T21:59:00Z"));
        jdbc.update("INSERT INTO inspection_exemptions VALUES (?, DATE '2026-12-14', 'CLOSED')", NORTH);
        Client night = login("night");
        Client manager = login("manager");
        JsonNode issue = report(night, NIGHT_SHIFT);
        String issueId = issue.get("id").asText();
        Instant dueAt = OffsetDateTime.parse(issue.get("dueAt").asText()).toInstant();
        Instant escalateAt = dueAt.plus(Duration.ofHours(ESCALATION_HOURS));

        String closedBeforeDue = report(night, NIGHT_SHIFT).get("id").asText();
        String earlyFix = submitFix(night, NORTH, closedBeforeDue, 0);
        write(manager, reviewPath(closedBeforeDue, earlyFix), Map.of("decision", "APPROVE"), 200);

        clock.at.set(dueAt.minusSeconds(1));
        notices.sweepOverdue();
        assertThat(queued(issueId)).isEmpty();
        clock.at.set(dueAt);
        notices.sweepOverdue();
        assertThat(queued(issueId)).isEmpty();
        assertThat(noticeItems(manager, issueId, OVERDUE)).isEmpty();

        clock.at.set(dueAt.plusSeconds(1));
        notices.sweepOverdue();
        assertThat(queued(issueId)).containsExactly(new Delivery("demo-wide", OVERDUE, issueId));
        assertThat(noticeItems(manager, issueId, OVERDUE)).hasSize(1);
        clock.at.set(escalateAt.minusSeconds(1));
        notices.sweepOverdue();
        assertThat(noticeItems(manager, issueId, ESCALATED)).isEmpty();
        clock.at.set(escalateAt);
        notices.sweepOverdue();
        assertThat(noticeItems(manager, issueId, ESCALATED)).isEmpty();
        assertThat(queued(issueId)).containsExactly(new Delivery("demo-wide", OVERDUE, issueId));

        clock.at.set(escalateAt.plusSeconds(1));
        sweepConcurrently();
        notices.sweepOverdue();
        assertThat(queued(issueId)).containsExactlyInAnyOrder(new Delivery("demo-wide", OVERDUE, issueId),
            new Delivery("demo-wide", ESCALATED, issueId), new Delivery("north-review", ESCALATED, issueId));
        assertThat(recipients(issueId, ESCALATED)).containsExactlyInAnyOrder("manager", "second-manager");
        assertThat(recipients(issueId, OVERDUE)).containsExactlyInAnyOrder("manager", "second-manager");
        List<JsonNode> escalations = noticeItems(manager, issueId, ESCALATED);
        assertThat(escalations).hasSize(1);
        JsonNode managerNotice = escalations.getFirst();
        assertThat(managerNotice.get("issueCode")).isEqualTo(issue.get("code"));
        assertThat(read(manager, issuePath(issueId)).get("id").asText()).isEqualTo(issueId);
        for (Client other : List.of(night, login("annex-manager"), login("island-manager"))) {
            assertThat(noticeItems(other, issueId, ESCALATED)).isEmpty();
            write(other, "/api/notifications/" + managerNotice.get("id").asText() + "/read", Map.of(), 404);
        }
        assertThat(queued(closedBeforeDue)).noneMatch(delivery -> List.of(OVERDUE, ESCALATED).contains(delivery.kind()));
        assertThat(recipients(closedBeforeDue, ESCALATED)).isEmpty();

        String finalFix = submitFix(night, NORTH, issueId, 0);
        write(manager, reviewPath(issueId, finalFix), Map.of("decision", "APPROVE"), 200);
        clock.at.set(escalateAt.plus(Duration.ofDays(1)));
        notices.sweepOverdue();
        assertThat(queued(issueId).stream().filter(delivery -> delivery.kind().equals(ESCALATED)).toList())
            .containsExactlyInAnyOrder(new Delivery("demo-wide", ESCALATED, issueId),
                new Delivery("north-review", ESCALATED, issueId));
        assertThat(noticeItems(manager, issueId, ESCALATED)).containsExactly(managerNotice);
    }

    private void sweepConcurrently() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> sweep = () -> {
            start.await();
            return notices.sweepOverdue();
        };
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> first = executor.submit(sweep);
            Future<Integer> second = executor.submit(sweep);
            start.countDown();
            first.get(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            second.get(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private JsonNode report(Client staff, String shift) throws Exception {
        return write(staff, "/api/issues/reports", Map.of("requestId", UUID.randomUUID().toString(),
            "title", "冷柜渗水", "area", "后厨", "note", "冷柜旁发现积水", "accountId", staff.username(), "shiftId", shift), 200);
    }

    private String handover(Client staff, String issueId, String targetShift) throws Exception {
        return write(staff, issuePath(issueId) + "/handovers", Map.of("targetShiftId", targetShift,
            "done", "已隔离积水区域", "next", "检查排水管"), 200).at("/handover/id").asText();
    }

    private String submitFix(Client staff, String store, String issueId, int previousAttempts) throws Exception {
        JsonNode updated = write(staff, issuePath(issueId) + "/attempts",
            Map.of("note", "已更换排水管", "attachmentId", attachment(staff.username(), store)), 200);
        return updated.at("/attempts/" + previousAttempts + "/id").asText();
    }

    private static String issuePath(String issueId) {
        return "/api/issues/" + issueId;
    }

    private static String reviewPath(String issueId, String attemptId) {
        return issuePath(issueId) + "/attempts/" + attemptId + "/review";
    }

    private List<Delivery> queued(String issueId) {
        return jdbc.query("SELECT target_id, kind, source_id FROM issue_webhook_deliveries WHERE issue_id = ?",
            (row, index) -> new Delivery(row.getString(1), row.getString(2), row.getString(3)), issueId);
    }

    private List<String> recipients(String issueId, String kind) {
        return jdbc.queryForList("SELECT recipient_id FROM issue_notifications WHERE issue_id = ? AND kind = ?",
            String.class, issueId, kind);
    }

    private List<JsonNode> noticeItems(Client client, String issueId, String kind) throws Exception {
        return read(client, "/api/notifications").get("items").valueStream()
            .filter(row -> row.get("issueId").asText().equals(issueId) && row.get("kind").asText().equals(kind)).toList();
    }

    private record Delivery(String target, String kind, String source) {}
}
