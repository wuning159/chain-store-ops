package cn.chainstore.ops.attachment;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

@Component
class AttachmentCleanup {
    private static final Logger LOG = LoggerFactory.getLogger(AttachmentCleanup.class);
    private static final String SWEEP_INTERVAL = "PT1M";
    private static final String SCHEDULER_NAME = "attachmentCleanupScheduler";
    private static final Duration RETRY_DELAY = Duration.ofMinutes(10);
    private static final int BATCH_SIZE = 50;
    private static final int MAX_RETENTION_HOURS = 8760;

    private final AttachmentMapper mapper;
    private final AttachmentStorage storage;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final boolean enabled;
    private final Duration retention;

    AttachmentCleanup(AttachmentMapper mapper, AttachmentStorage storage, PlatformTransactionManager manager,
                      Clock clock, @Value("${chainstore.attachment.cleanup.enabled:true}") boolean enabled,
                      @Value("${chainstore.attachment.cleanup.retention-hours:24}") long retentionHours) {
        if (retentionHours < 1 || retentionHours > MAX_RETENTION_HOURS) {
            throw new IllegalArgumentException("附件保留时长必须在 1 至 " + MAX_RETENTION_HOURS + " 小时之间");
        }
        this.mapper = mapper;
        this.storage = storage;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
        this.enabled = enabled;
        this.retention = Duration.ofHours(retentionHours);
    }

    // 存储超时时仍应按时派发检查和发送站内超时提醒。
    @Bean(name = SCHEDULER_NAME, defaultCandidate = false)
    static ThreadPoolTaskScheduler cleanupScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("attachment-cleanup-");
        return scheduler;
    }

    @Scheduled(initialDelayString = SWEEP_INTERVAL, fixedDelayString = SWEEP_INTERVAL, scheduler = SCHEDULER_NAME)
    void sweep() {
        if (!enabled || !storage.isConfigured()) {
            return;
        }
        for (int processed = 0; processed < BATCH_SIZE; processed++) {
            OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
            // 先提交清理标记，再访问存储。删除超时后也不能重新绑定可能已被删除的照片。
            Attachment orphan = transactions.execute(status -> mapper.reserveCleanup(now, now.minus(retention),
                    now.plus(RETRY_DELAY)));
            if (orphan == null) {
                return;
            }
            try {
                storage.deleteOrphan(orphan.objectKey());
            } catch (SdkException failure) {
                LOG.warn("未能删除未绑定附件 {}（{}），将重试", orphan.id(), failure.getClass().getSimpleName());
                return;
            }
            transactions.executeWithoutResult(status -> mapper.deleteCleaned(orphan.id()));
        }
    }
}
