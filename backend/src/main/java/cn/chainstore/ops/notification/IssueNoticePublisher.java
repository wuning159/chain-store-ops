package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NoticeKind.*;

import cn.chainstore.ops.notification.WebhookSettings.Target;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class IssueNoticePublisher {
    private static final String OVERDUE_SWEEP_INTERVAL = "PT1M";

    private final IssueNoticeWriteMapper mapper;
    private final WebhookDeliveryMapper webhooks;
    private final WebhookSettings settings;
    private final Clock clock;

    IssueNoticePublisher(IssueNoticeWriteMapper mapper, WebhookDeliveryMapper webhooks, WebhookSettings settings,
                         Clock clock) {
        this.mapper = mapper;
        this.webhooks = webhooks;
        this.settings = settings;
        this.clock = clock;
    }

    public void handoverRequested(String issueId, String storeId, String targetShiftId, String actorId,
                                  String handoverId, OffsetDateTime at) {
        mapper.notifyShift(issueId, storeId, targetShiftId, actorId, HANDOVER_REQUESTED, handoverId, at);
        enqueue(HANDOVER_REQUESTED, handoverId, issueId, at);
    }

    public void reviewRequested(String issueId, String storeId, String attemptId, OffsetDateTime at) {
        mapper.notifyManagers(issueId, storeId, REVIEW_REQUESTED, attemptId, at);
        enqueue(REVIEW_REQUESTED, attemptId, issueId, at);
    }

    public void reviewed(String issueId, String storeId, String submitter, String attemptId, boolean returned,
                         OffsetDateTime at) {
        mapper.notifyStaff(issueId, storeId, submitter, returned ? FIX_RETURNED : ISSUE_CLOSED, attemptId, at);
        if (returned) {
            enqueue(FIX_RETURNED, attemptId, issueId, at);
        }
    }

    public void reassigned(String issueId, String storeId, String assigneeId, OffsetDateTime at) {
        mapper.notifyStaff(issueId, storeId, assigneeId, REASSIGNED, UUID.randomUUID().toString(), at);
    }

    public void reportAssigned(String issueId, String storeId, String assigneeId, OffsetDateTime at) {
        mapper.notifyStaff(issueId, storeId, assigneeId, REPORT_ASSIGNED, issueId, at);
    }

    @Scheduled(initialDelayString = OVERDUE_SWEEP_INTERVAL, fixedDelayString = OVERDUE_SWEEP_INTERVAL)
    @Transactional
    public int sweepOverdue() {
        OffsetDateTime at = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        int overdueCount = mapper.notifyOverdueManagers(ISSUE_OVERDUE, at, at);
        enqueueOverdue(ISSUE_OVERDUE, at, at);
        if (settings.escalationHours() > 0) {
            OffsetDateTime dueBefore = at.minusHours(settings.escalationHours());
            mapper.notifyOverdueManagers(ISSUE_ESCALATED, dueBefore, at);
            enqueueOverdue(ISSUE_ESCALATED, dueBefore, at);
        }
        return overdueCount;
    }

    private void enqueue(NoticeKind kind, String sourceId, String issueId, OffsetDateTime at) {
        for (Target target : settings.forEvent(kind)) {
            webhooks.enqueue(target, target.fingerprint(), kind, sourceId, issueId, at);
        }
    }

    private void enqueueOverdue(NoticeKind kind, OffsetDateTime dueBefore, OffsetDateTime at) {
        for (Target target : settings.forEvent(kind)) {
            webhooks.enqueueOverdue(target, target.fingerprint(), kind, dueBefore, at);
        }
    }
}
