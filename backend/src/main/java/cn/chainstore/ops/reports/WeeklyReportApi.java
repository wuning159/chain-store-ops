package cn.chainstore.ops.reports;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

final class WeeklyReportApi {
    private WeeklyReportApi() {}

    record WeeklyReport(LocalDate weekStart, LocalDate weekEnd, OffsetDateTime asOf, List<StoreChoice> stores,
                        Stats summary, List<StoreStats> byStore, List<DayStats> daily, List<RecurringIssue> recurring) {}

    record StoreChoice(String id, String name) {}

    record StoreStats(String storeId, String storeName, Stats stats) {}

    record DayStats(LocalDate date, Stats stats) {}

    record RecurringIssue(String title, String area, long occurrences, long affectedStores, long openCount,
                          String latestIssueId) {}

    record Stats(long onTimeCount, long lateCount, long missedCount, long pendingCount, long issueCount,
                 long openIssueCount, long adHocIssueCount, long openAdHocIssueCount) {
        static final Stats ZERO = new Stats(0, 0, 0, 0, 0, 0, 0, 0);

        Stats plus(Stats other) {
            return new Stats(onTimeCount + other.onTimeCount, lateCount + other.lateCount,
                missedCount + other.missedCount, pendingCount + other.pendingCount, issueCount + other.issueCount,
                openIssueCount + other.openIssueCount, adHocIssueCount + other.adHocIssueCount,
                openAdHocIssueCount + other.openAdHocIssueCount);
        }
    }
}
