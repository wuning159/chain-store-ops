package cn.chainstore.ops.attachment;

import static cn.chainstore.ops.identity.DemoIdentity.NIGHT_SHIFT_ID;
import static cn.chainstore.ops.identity.DemoIdentity.STORE_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import cn.chainstore.ops.common.ApiException;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.Role;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;

@SpringBootTest(properties = "chainstore.attachment.cleanup.enabled=false")
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "CHAINSTORE_TEST_DB_URL", matches = ".+")
class AttachmentCleanupTest {
    private static final String SCHEMA = "attachment_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final Account OWNER = new Account("night", "org-demo", STORE_ID, "night", "夜班店员", Role.STAFF);
    private static final long RETENTION_HOURS = 24;
    private static final Instant NOW = Instant.parse("2026-06-10T15:55:00Z");
    private static final Instant CUTOFF = NOW.minus(Duration.ofHours(RETENTION_HOURS));
    private static final Instant EXPIRED = CUTOFF.minusNanos(1_000);
    private static final Instant RETRY_AT = NOW.plus(Duration.ofMinutes(10));
    private static final long CONCURRENCY_TIMEOUT_SECONDS = 10;

    @Autowired JdbcTemplate jdbc;
    @Autowired AttachmentMapper mapper;
    @Autowired AttachmentService attachments;
    @Autowired PlatformTransactionManager manager;
    @Autowired ApplicationContext context;

    private AttachmentStorage storage;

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
        String password = UUID.randomUUID().toString();
        properties.add("CHAINSTORE_DEMO_PASSWORD", () -> password);
    }

    @BeforeEach
    void configureStorage() {
        storage = mock(AttachmentStorage.class);
        when(storage.isConfigured()).thenReturn(true);
    }

    @AfterEach
    void removeFixtures() {
        jdbc.update("DELETE FROM issue_attempts WHERE id = 'cleanup-attempt'");
        jdbc.update("DELETE FROM issues WHERE id = 'cleanup-issue'");
        jdbc.update("DELETE FROM issue_reports WHERE id = 'cleanup-report'");
        jdbc.update("DELETE FROM inspection_items WHERE id = 'cleanup-inspection-item'");
        jdbc.update("DELETE FROM inspections WHERE id = 'cleanup-inspection'");
        jdbc.update("DELETE FROM attachments WHERE id LIKE 'cleanup-%'");
    }

    @AfterAll
    static void removeTestSchema(@Autowired JdbcTemplate jdbc) {
        jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE");
    }

    @Test
    void cleansStrictlyExpiredOrphansAndKeepsAllBusinessEvidence() {
        assertThat(jdbc.queryForObject("SHOW server_version_num", Integer.class)).isBetween(180000, 189999);
        assertThat(jdbc.queryForList("""
                SELECT version FROM flyway_schema_history WHERE success AND version IN ('10', '11') ORDER BY installed_rank
                """, String.class)).containsExactly("10", "11");
        assertThat(context.getBeansOfType(TaskScheduler.class)).containsKeys("taskScheduler", "attachmentCleanupScheduler");

        String expired = photo("expired", EXPIRED);
        String cutoff = photo("cutoff", CUTOFF);
        String fresh = photo("fresh", CUTOFF.plusNanos(1_000));
        String claimed = photo("claimed", EXPIRED);
        claim(claimed);
        String inspectionPhoto = photo("inspection-photo", EXPIRED);
        String attemptPhoto = photo("attempt-photo", EXPIRED);
        String reportPhoto = photo("report-photo", EXPIRED);
        referenceInBusinessRecords(inspectionPhoto, attemptPhoto, reportPhoto);
        String foreignKey = "cleanup-outside-prefix";
        insertPhoto(foreignKey, "exports/" + foreignKey, EXPIRED);

        cleanup(NOW).sweep();

        verify(storage).deleteOrphan(objectKey(expired));
        verify(storage, times(1)).deleteOrphan(anyString());
        assertThat(remainingPhotos()).containsExactlyInAnyOrder(cutoff, fresh, claimed, inspectionPhoto, attemptPhoto,
            reportPhoto, foreignKey);
        assertThat(attachments.requireReadable(OWNER, claimed).claimedAt()).isNotNull();
        assertThat(attachments.requireReadable(OWNER, cutoff).claimedAt()).isNull();
    }

    @Test
    void skipsMissingStorageAndDisabledCleanup() {
        String expired = photo("disabled", EXPIRED);
        new AttachmentCleanup(mapper, storage, manager, Clock.fixed(NOW, ZoneOffset.UTC), false, RETENTION_HOURS).sweep();
        when(storage.isConfigured()).thenReturn(false);
        cleanup(NOW).sweep();

        verify(storage, never()).deleteOrphan(anyString());
        assertThat(retryAt(expired)).isNull();
        assertThat(attachments.requireReadable(OWNER, expired).claimedAt()).isNull();
    }

    @Test
    void processesAtMostFiftyPhotosPerSweep() {
        jdbc.update("""
                INSERT INTO attachments (id, store_id, uploader_id, object_key, file_name, content_type, byte_size, created_at)
                SELECT 'cleanup-batch-' || number, ?, ?, 'photos/cleanup-batch-' || number, 'test.png', 'image/png', 1, ?
                FROM generate_series(1, 51) AS number
                """, STORE_ID, OWNER.id(), offset(EXPIRED));

        cleanup(NOW).sweep();
        assertThat(remainingPhotos()).hasSize(1);
        verify(storage, times(50)).deleteOrphan(anyString());

        cleanup(NOW).sweep();
        assertThat(remainingPhotos()).isEmpty();
        verify(storage, times(51)).deleteOrphan(anyString());
    }

    @Test
    void skipsInFlightClaimsAndCanSweepAfterRollback() throws Exception {
        String committed = photo("commit-wins", EXPIRED);
        String rolledBack = photo("rollback", EXPIRED);
        CountDownLatch locked = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> submitting = executor.submit(() -> holdClaim(committed, false, locked, release));
            Future<?> cancelling = executor.submit(() -> holdClaim(rolledBack, true, locked, release));
            try {
                await(locked);
                cleanup(NOW).sweep();
                verify(storage, never()).deleteOrphan(anyString());
            } finally {
                release.countDown();
            }
            submitting.get(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            cancelling.get(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        cleanup(NOW).sweep();
        verify(storage).deleteOrphan(objectKey(rolledBack));
        verify(storage, never()).deleteOrphan(objectKey(committed));
        assertThat(remainingPhotos()).containsExactly(committed);
    }

    @Test
    void commitsTheFenceBeforeDeletionAndOtherWorkersCannotClaimIt() throws Exception {
        String id = photo("cleanup-wins", EXPIRED);
        CountDownLatch deleting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            deleting.countDown();
            await(release);
            return null;
        }).when(storage).deleteOrphan(objectKey(id));

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> sweeping = executor.submit(cleanup(NOW)::sweep);
            try {
                await(deleting);
                assertThat(retryAt(id)).isEqualTo(offset(RETRY_AT));
                assertFenced(id);
                cleanup(NOW).sweep();
                verify(storage, times(1)).deleteOrphan(objectKey(id));
            } finally {
                release.countDown();
            }
            sweeping.get(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        assertThat(remainingPhotos()).isEmpty();
    }

    @Test
    void retriesMissingObjectAfterUncertainStorageFailureAndKeepsTheFence() {
        String failed = photo("lost-response", EXPIRED.minusSeconds(1));
        String next = photo("following", EXPIRED);
        // 首次调用模拟对象已删但响应丢失，重试时存储对已不存在的键返回成功。
        doThrow(SdkClientException.create("删除响应丢失")).doNothing().when(storage).deleteOrphan(objectKey(failed));

        cleanup(NOW).sweep();
        verify(storage).deleteOrphan(objectKey(failed));
        verify(storage, never()).deleteOrphan(objectKey(next));
        assertThat(retryAt(failed)).isEqualTo(offset(RETRY_AT));
        assertFenced(failed);

        cleanup(RETRY_AT.minusNanos(1_000)).sweep();
        verify(storage, times(1)).deleteOrphan(objectKey(failed));
        verify(storage).deleteOrphan(objectKey(next));
        assertThat(remainingPhotos()).containsExactly(failed);

        // 延长保留期不能让已领取的附件重新进入业务，也不能阻止已到期的重试。
        new AttachmentCleanup(mapper, storage, manager, Clock.fixed(RETRY_AT, ZoneOffset.UTC), true, RETENTION_HOURS + 1).sweep();
        verify(storage, times(2)).deleteOrphan(objectKey(failed));
        assertThat(remainingPhotos()).isEmpty();
    }

    @Test
    void keepsTheFenceIfMetadataDeletionFailsAfterStorageSuccess() {
        String id = photo("metadata-failure", EXPIRED);
        AttachmentMapper unavailableMapper = mock(AttachmentMapper.class, delegatesTo(mapper));
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("附件元数据写入中断");
        doThrow(failure).when(unavailableMapper).deleteCleaned(id);
        AttachmentCleanup worker = new AttachmentCleanup(unavailableMapper, storage, manager,
                Clock.fixed(NOW, ZoneOffset.UTC), true, RETENTION_HOURS);

        assertThatThrownBy(worker::sweep).isSameAs(failure);
        verify(storage).deleteOrphan(objectKey(id));
        assertThat(retryAt(id)).isEqualTo(offset(RETRY_AT));
        assertFenced(id);

        cleanup(RETRY_AT).sweep();
        verify(storage, times(2)).deleteOrphan(objectKey(id));
        assertThat(remainingPhotos()).isEmpty();
    }

    private AttachmentCleanup cleanup(Instant now) {
        return new AttachmentCleanup(mapper, storage, manager, Clock.fixed(now, ZoneOffset.UTC), true, RETENTION_HOURS);
    }

    private void claim(String id) {
        new TransactionTemplate(manager).executeWithoutResult(status -> attachments.claim(id, OWNER, STORE_ID));
    }

    private void holdClaim(String id, boolean rollback, CountDownLatch locked, CountDownLatch release) {
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            attachments.claim(id, OWNER, STORE_ID);
            locked.countDown();
            await(release);
            if (rollback) {
                status.setRollbackOnly();
            }
        });
    }

    private void assertFenced(String id) {
        assertThatThrownBy(() -> attachments.requireReadable(OWNER, id))
                .isInstanceOf(ApiException.class).extracting("status").isEqualTo(HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> claim(id))
                .isInstanceOf(ApiException.class).extracting("status").isEqualTo(HttpStatus.NOT_FOUND);
    }

    private String photo(String name, Instant createdAt) {
        String id = "cleanup-" + name;
        insertPhoto(id, objectKey(id), createdAt);
        return id;
    }

    private void insertPhoto(String id, String key, Instant createdAt) {
        jdbc.update("""
                INSERT INTO attachments (id, store_id, uploader_id, object_key, file_name, content_type, byte_size, created_at)
                VALUES (?, ?, ?, ?, 'test.png', 'image/png', 1, ?)
                """, id, STORE_ID, OWNER.id(), key, offset(createdAt));
    }

    private void referenceInBusinessRecords(String inspectionPhoto, String attemptPhoto, String reportPhoto) {
        // 模拟历史导入保留业务引用、却未写入 claimed_at 的记录。
        jdbc.update("""
                INSERT INTO inspections (id, plan_id, store_id, shift_id, business_date, title, shift_name,
                                         template_version, due_at, submitted_by, submitted_at)
                SELECT 'cleanup-inspection', id, store_id, shift_id, DATE '2000-01-01', '门垫检查', '夜班', 1, ?, ?, ?
                FROM closing_plans WHERE store_id = ?
                """, offset(NOW), OWNER.id(), offset(NOW), STORE_ID);
        jdbc.update("""
                INSERT INTO inspection_items (id, inspection_id, store_id, position, title, area, creates_issue,
                                              requires_photo_on_failure, result, attachment_id)
                VALUES ('cleanup-inspection-item', 'cleanup-inspection', ?, 1, '门垫', '前厅', true, true, 'FAIL', ?)
                """, STORE_ID, inspectionPhoto);
        jdbc.update("""
                INSERT INTO issues (id, code, item_id, store_id, status, assignee_id, assignee_shift_id, due_at)
                VALUES ('cleanup-issue', 'CLEANUP-ISSUE', 'cleanup-inspection-item', ?, 'AWAITING_REVIEW', ?, ?, ?)
                """, STORE_ID, OWNER.id(), NIGHT_SHIFT_ID, offset(NOW));
        jdbc.update("""
                INSERT INTO issue_attempts (id, issue_id, store_id, sequence, note, attachment_id, submitted_by, submitted_at)
                VALUES ('cleanup-attempt', 'cleanup-issue', ?, 1, '固定门垫', ?, ?, ?)
                """, STORE_ID, attemptPhoto, OWNER.id(), offset(NOW));
        jdbc.update("""
                INSERT INTO issue_reports (id, store_id, reported_by, request_id, business_date, reported_at,
                    title, area, note, attachment_id, initial_account_id, initial_shift_id)
                VALUES ('cleanup-report', ?, ?, ?, DATE '2000-01-01', ?, '渗水', '前厅', '地面积水', ?, ?, ?)
                """, STORE_ID, OWNER.id(), UUID.randomUUID(), offset(NOW), reportPhoto, OWNER.id(), NIGHT_SHIFT_ID);
    }

    private List<String> remainingPhotos() {
        return jdbc.queryForList("SELECT id FROM attachments WHERE id LIKE 'cleanup-%' ORDER BY id", String.class);
    }

    private OffsetDateTime retryAt(String id) {
        return jdbc.queryForObject("SELECT cleanup_retry_at FROM attachments WHERE id = ?", OffsetDateTime.class, id);
    }

    private static OffsetDateTime offset(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }

    private static String objectKey(String id) {
        return "photos/" + id;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(CONCURRENCY_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
