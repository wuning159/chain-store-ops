package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NoticeKind.*;
import static cn.chainstore.ops.notification.WebhookDeliveryMapper.State.DELIVERED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import cn.chainstore.ops.notification.WebhookDeliveryMapper.Delivery;
import cn.chainstore.ops.notification.WebhookSender.Message;
import cn.chainstore.ops.notification.WebhookSender.Result;
import cn.chainstore.ops.notification.WebhookSettings.Subscription;
import cn.chainstore.ops.notification.WebhookSettings.Target;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class WebhookDeliveryTest {
    private static final String SCHEMA = "webhook_delivery_" + UUID.randomUUID().toString().replace("-", "");
    private static final Instant START = Instant.parse("2026-06-10T12:00:00Z");
    private static final String TARGETS = """
        [{"id":"ops","provider":"WEBHOOK","url":"https://ops.example.invalid/issues","secret":"test-signing-key",
          "organizationId":"ops-org","events":["REVIEW_REQUESTED","ISSUE_OVERDUE"]}]
        """;
    private final AtomicReference<Instant> at = new AtomicReference<>(START);
    @Autowired JdbcTemplate jdbc;
    @Autowired WebhookDeliveryMapper mapper;
    @Autowired WebhookDispatcher dispatcher;
    @Autowired WebhookSettings settings;
    @MockitoBean WebhookSender sender;
    @MockitoBean Clock clock;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> {
            String url = System.getenv("CHAINSTORE_TEST_DB_URL");
            return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        });
        registry.add("spring.datasource.username", () -> System.getenv("CHAINSTORE_TEST_DB_USER"));
        registry.add("spring.datasource.password", () -> System.getenv("CHAINSTORE_TEST_DB_PASSWORD"));
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("chainstore.notification.webhooks", () -> TARGETS);
    }

    @BeforeAll
    static void seed(@Autowired JdbcTemplate jdbc, @Autowired ScheduledAnnotationBeanPostProcessor scheduler) {
        scheduler.getScheduledTasks().forEach(ScheduledTask::cancel);
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        jdbc.execute("""
            INSERT INTO organizations VALUES ('ops-org', '测试总部');
            INSERT INTO stores VALUES ('ops-store', 'ops-org', '北街测试店', 'Asia/Shanghai', '06:00');
            INSERT INTO store_shifts VALUES ('ops-shift', 'ops-store', '夜班', '18:00', '02:00');
            INSERT INTO accounts (id, organization_id, store_id, username, display_name, role, password_hash)
                VALUES ('ops-staff', 'ops-org', 'ops-store', 'ops-staff', '测试店员', 'STAFF', 'unused');
            INSERT INTO issue_reports (id, store_id, reported_by, request_id, business_date, reported_at,
                title, area, note, initial_account_id, initial_shift_id)
                VALUES ('ops-report', 'ops-store', 'ops-staff', gen_random_uuid(), '2026-06-10', '2026-06-10T10:00Z',
                     '测试现场说明', '前厅', '内部记录', 'ops-staff', 'ops-shift');
            INSERT INTO issues (id, code, report_id, store_id, status, assignee_id, assignee_shift_id, due_at)
                VALUES ('ops-issue', 'YC-TEST', 'ops-report', 'ops-store', 'IN_PROGRESS', 'ops-staff', 'ops-shift',
                     '2026-06-10T11:00Z');
            """);
    }

    @AfterAll
    static void clean(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @BeforeEach
    void resetFixture() {
        at.set(START);
        when(clock.instant()).thenAnswer(call -> at.get());
        jdbc.update("DELETE FROM issue_webhook_deliveries");
        jdbc.update("UPDATE issues SET status = 'IN_PROGRESS' WHERE id = 'ops-issue'");
    }

    @Test
    void retriesWithStablePayloadThenStopsAfterSuccess() {
        enqueue(REVIEW_REQUESTED, "review-1");
        when(sender.send(any(), any(), any())).thenReturn(new Result(false, true, "HTTP_429"), new Result(true, false, null));
        dispatcher.dispatch();
        assertState("PENDING", 1, "HTTP_429");
        dispatcher.dispatch();
        verify(sender).send(any(), any(), any());

        at.set(START.plusSeconds(60));
        dispatcher.dispatch();
        assertState("DELIVERED", 2, null);
        dispatcher.dispatch();
        ArgumentCaptor<Message> message = ArgumentCaptor.forClass(Message.class);
        verify(sender, times(2)).send(any(), message.capture(), any());
        assertThat(message.getAllValues().getFirst()).isEqualTo(message.getAllValues().getLast());
        assertThat(message.getValue().deliveryId()).isEqualTo(row().get("id"));
    }

    @Test
    void capsRetriesCancelsClosedIssuesAndLeavesUnmatchedRoutesPending() {
        enqueue(REVIEW_REQUESTED, "review-2");
        when(sender.send(any(), any(), any())).thenReturn(new Result(false, true, "HTTP_503"));
        for (long elapsedMinutes : List.of(0L, 1L, 6L, 21L, 81L, 141L)) {
            at.set(START.plusSeconds(TimeUnit.MINUTES.toSeconds(elapsedMinutes)));
            dispatcher.dispatch();
        }
        assertState("FAILED", 5, "HTTP_503");
        verify(sender, times(5)).send(any(), any(), any());

        jdbc.update("DELETE FROM issue_webhook_deliveries");
        enqueue(ISSUE_OVERDUE, "ops-issue");
        jdbc.update("UPDATE issues SET status = 'CLOSED' WHERE id = 'ops-issue'");
        dispatcher.dispatch();
        assertState("CANCELLED", 0, "ISSUE_CLOSED");

        jdbc.update("DELETE FROM issue_webhook_deliveries");
        enqueue(REVIEW_REQUESTED, "review-3");
        jdbc.update("UPDATE issue_webhook_deliveries SET target_fingerprint = 'old-scope'");
        dispatcher.dispatch();
        assertState("PENDING", 0, null);
        verifyNoMoreInteractions(sender);
    }

    @Test
    void onlyOneWorkerReclaimsExpiredLeaseAndOldTokenCannotFinish() throws Exception {
        enqueue(REVIEW_REQUESTED, "review-4");
        OffsetDateTime now = START.atOffset(ZoneOffset.UTC);
        List<Subscription> subscriptions = settings.subscriptions();
        String previousToken = UUID.randomUUID().toString();
        Delivery original = mapper.claim(now, now.plusMinutes(1), previousToken, subscriptions);
        assertThat(original).isNotNull();
        assertThat(mapper.claim(now, now.plusMinutes(1), UUID.randomUUID().toString(), subscriptions)).isNull();

        OffsetDateTime leaseExpired = now.plusMinutes(1);
        String firstToken = UUID.randomUUID().toString();
        String secondToken = UUID.randomUUID().toString();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Delivery> first = pool.submit(() -> {
                start.await();
                return mapper.claim(leaseExpired, leaseExpired.plusMinutes(1), firstToken, subscriptions);
            });
            Future<Delivery> second = pool.submit(() -> {
                start.await();
                return mapper.claim(leaseExpired, leaseExpired.plusMinutes(1), secondToken, subscriptions);
            });
            start.countDown();
            Delivery left = first.get(15, TimeUnit.SECONDS);
            Delivery right = second.get(15, TimeUnit.SECONDS);
            assertThat((left == null) ^ (right == null)).isTrue();
            Delivery winner = left == null ? right : left;
            String token = left == null ? secondToken : firstToken;
            assertThat(winner.id()).isEqualTo(original.id());
            assertThat(mapper.finish(original.id(), previousToken, DELIVERED, 1, leaseExpired, null)).isZero();
            assertThat(mapper.finish(winner.id(), token, DELIVERED, 1, leaseExpired, null)).isOne();
        }
        assertState("DELIVERED", 1, null);
    }

    @Test
    void rejectsInvalidConfigurationWithoutDisclosingCredentials() {
        assertThatThrownBy(() -> new WebhookSettings(TARGETS.replace("https://", "http://"), 0))
            .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("test-signing-key");
        assertThatThrownBy(() -> new WebhookSettings(TARGETS.replace("ops.example.invalid", "invalid host"), 0))
            .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("test-signing-key").hasNoCause();
        assertThatThrownBy(() -> new WebhookSettings(TARGETS.replace("\"events\":", "\"storeID\":\"ops-store\",\"events\":"), 0))
            .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("test-signing-key");
        assertThat(new WebhookSettings("[]", 0).forEvent(ISSUE_ESCALATED)).isEmpty();
    }

    @Test
    void readsDeploymentJsonWithoutExpandingPlaceholdersInsideCredentials() {
        StandardEnvironment environment = new StandardEnvironment();
        String secret = "literal-${chainstore.undefined-secret-part}";
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("webhook-test-env", Map.of(
            "CHAINSTORE_NOTIFICATION_WEBHOOKS", TARGETS.replace("test-signing-key", secret))));
        assertThat(new WebhookSettings(environment, 0).target("ops").secret()).isEqualTo(secret);
    }

    private void enqueue(NoticeKind kind, String sourceId) {
        Target target = settings.target("ops");
        mapper.enqueue(target, target.fingerprint(), kind, sourceId, "ops-issue", at.get().atOffset(ZoneOffset.UTC));
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT id::text, state, attempts, last_error FROM issue_webhook_deliveries");
    }

    private void assertState(String state, int attempts, String error) {
        assertThat(row()).containsEntry("state", state).containsEntry("attempts", attempts).containsEntry("last_error", error);
    }
}
