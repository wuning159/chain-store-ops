package cn.chainstore.ops.notification;

import static cn.chainstore.ops.notification.NoticeKind.*;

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
    private final Clock clock;

    IssueNoticePublisher(IssueNoticeWriteMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public void handoverRequested(String issueId, String storeId, String targetShiftId, String actorId,
                                  String handoverId, OffsetDateTime at) {
        mapper.notifyShift(issueId, storeId, targetShiftId, actorId, HANDOVER_REQUESTED, handoverId, at);
    }

    public void reviewRequested(String issueId, String storeId, String attemptId, OffsetDateTime at) {
        mapper.notifyManagers(issueId, storeId, REVIEW_REQUESTED, attemptId, at);
    }

    public void reviewed(String issueId, String storeId, String submitter, String attemptId, boolean returned,
                         OffsetDateTime at) {
        mapper.notifyStaff(issueId, storeId, submitter, returned ? FIX_RETURNED : ISSUE_CLOSED, attemptId, at);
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
        var at = clock.instant().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
        return mapper.notifyOverdueManagers(ISSUE_OVERDUE, at);
    }
}
