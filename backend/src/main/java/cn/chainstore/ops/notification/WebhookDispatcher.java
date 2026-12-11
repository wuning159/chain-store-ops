package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NoticeKind.ISSUE_ESCALATED;
import static cn.chainstore.ops.notification.NoticeKind.ISSUE_OVERDUE;
import static cn.chainstore.ops.notification.WebhookDeliveryMapper.State.*;

import cn.chainstore.ops.notification.WebhookDeliveryMapper.Delivery;
import cn.chainstore.ops.notification.WebhookDeliveryMapper.State;
import cn.chainstore.ops.notification.WebhookSender.Message;
import cn.chainstore.ops.notification.WebhookSender.Result;
import cn.chainstore.ops.notification.WebhookSettings.Target;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class WebhookDispatcher {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookDispatcher.class);
    private static final String SCHEDULER = "webhookScheduler";
    private static final String SWEEP_INTERVAL = "PT10S";
    private static final int BATCH_SIZE = 20;
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(1);
    private static final List<Duration> RETRY_DELAYS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
        Duration.ofMinutes(15), Duration.ofHours(1));

    private final WebhookDeliveryMapper mapper;
    private final WebhookSettings settings;
    private final WebhookSender sender;
    private final Clock clock;
    private final TransactionTemplate transactions;

    WebhookDispatcher(WebhookDeliveryMapper mapper, WebhookSettings settings, WebhookSender sender, Clock clock,
                      PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.settings = settings;
        this.sender = sender;
        this.clock = clock;
        this.transactions = new TransactionTemplate(manager);
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // 外部接口超时时，派单和站内消息的定时任务仍可按时执行。
    @Bean(name = SCHEDULER, defaultCandidate = false)
    static ThreadPoolTaskScheduler webhookScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("webhook-delivery-");
        return scheduler;
    }

    @Scheduled(initialDelayString = SWEEP_INTERVAL, fixedDelayString = SWEEP_INTERVAL, scheduler = SCHEDULER)
    void dispatch() {
        if (settings.subscriptions().isEmpty()) {
            return;
        }
        for (int processed = 0; processed < BATCH_SIZE && !Thread.currentThread().isInterrupted(); processed++) {
            OffsetDateTime now = now();
            String token = UUID.randomUUID().toString();
            // 仅领取本实例订阅的记录，配置更新期间不影响其他实例正在服务的目标。
            Delivery delivery = transactions.execute(status ->
                mapper.claim(now, now.plus(CLAIM_LEASE), token, settings.subscriptions()));
            if (delivery == null) {
                return;
            }
            send(delivery, token);
        }
    }

    private void send(Delivery delivery, String token) {
        if (delivery.issueClosed() && (delivery.kind() == ISSUE_OVERDUE || delivery.kind() == ISSUE_ESCALATED)) {
            finish(delivery, token, CANCELLED, delivery.attempts(), now(), "ISSUE_CLOSED");
            return;
        }
        Target target = settings.target(delivery.targetId());
        Message message = new Message(delivery.id(), delivery.kind(), delivery.issueId(), delivery.issueCode(),
            delivery.storeName(), delivery.occurredAt(), delivery.dueAt());
        Result result = sender.send(target, message, clock.instant());
        int attempts = delivery.attempts() + 1;
        OffsetDateTime completedAt = now();
        if (result.delivered()) {
            finish(delivery, token, DELIVERED, attempts, completedAt, null);
        } else if (result.retryable() && delivery.attempts() < RETRY_DELAYS.size()) {
            finish(delivery, token, PENDING, attempts, completedAt.plus(RETRY_DELAYS.get(delivery.attempts())), result.error());
        } else {
            finish(delivery, token, FAILED, attempts, completedAt, result.error());
        }
    }

    private void finish(Delivery delivery, String token, State state, int attempts, OffsetDateTime next, String error) {
        // 租约被其他实例接管后，旧请求结果不能覆盖新状态。
        Integer updated = transactions.execute(status -> mapper.finish(delivery.id(), token, state, attempts, next, error));
        if (updated != null && updated == 1 && state == FAILED) {
            LOG.warn("外部通知投递失败，目标 {}，投递 {}，原因 {}", delivery.targetId(), delivery.id(), error);
        }
    }

    private OffsetDateTime now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
