package cn.chainstore.ops.closing;

import static cn.chainstore.ops.closing.ClosingApi.*;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

final class FollowUpApi {
    private FollowUpApi() {}

    record Board(OffsetDateTime asOf, List<StoreBacklog> stores, List<OpenIssue> issues,
                 long total, long page, int pageSize) {}

    record StoreBacklog(String storeId, String storeName, String storeZoneId, long openCount, long overdueCount,
                        long awaitingAcceptance, long inProgress, long awaitingReview, long maxOverdueMinutes) {}

    record OpenIssue(String id, String code, IssueSource source, String title, String storeId, String storeName, String storeZoneId,
                     LocalDate businessDate, IssueStatus status, IssueSeverity severity, Actor assignee, OffsetDateTime dueAt,
                     boolean overdue, long overdueMinutes) {}
}
