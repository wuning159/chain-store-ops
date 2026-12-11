package cn.chainstore.ops.reports;

import cn.chainstore.ops.reports.WeeklyReportApi.RecurringIssue;
import cn.chainstore.ops.reports.WeeklyReportApi.Stats;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface WeeklyReportMapper {
    // 两种来源分别按门店营业日归集，只有随手报的日期也能进入周报。
    @Select("""
        <script>
        WITH visible_stores AS (
            SELECT id FROM stores WHERE organization_id = #{organizationId}
            <if test="storeId != null">AND id = #{storeId}</if>
        )
        SELECT i.store_id, i.business_date,
               count(*) FILTER (WHERE i.submitted_at &lt;= i.due_at) AS on_time_count,
               count(*) FILTER (WHERE i.submitted_at > i.due_at) AS late_count,
               count(*) FILTER (WHERE i.submitted_at IS NULL AND i.due_at &lt; #{at}) AS missed_count,
               count(*) FILTER (WHERE i.submitted_at IS NULL AND i.due_at >= #{at}) AS pending_count,
               sum(issues.issue_count)::bigint AS issue_count,
               sum(issues.open_issue_count)::bigint AS open_issue_count,
               0::bigint AS ad_hoc_issue_count, 0::bigint AS open_ad_hoc_issue_count
        FROM inspections i
        JOIN visible_stores s ON s.id = i.store_id
        LEFT JOIN LATERAL (
            SELECT count(*) AS issue_count, count(*) FILTER (WHERE u.status != 'CLOSED') AS open_issue_count
            FROM inspection_items x
            JOIN issues u ON u.item_id = x.id AND u.store_id = x.store_id
            WHERE x.inspection_id = i.id AND x.store_id = i.store_id
        ) issues ON true
        WHERE i.plan_id IS NOT NULL AND i.business_date BETWEEN #{weekStart} AND #{weekEnd}
        GROUP BY i.store_id, i.business_date
        UNION ALL
        SELECT r.store_id, r.business_date, 0, 0, 0, 0, 0, 0,
               count(*), count(*) FILTER (WHERE u.status != 'CLOSED')
        FROM issue_reports r
        JOIN visible_stores s ON s.id = r.store_id
        JOIN issues u ON u.report_id = r.id
        WHERE r.business_date BETWEEN #{weekStart} AND #{weekEnd}
        GROUP BY r.store_id, r.business_date
        </script>
        """)
    List<DailyStoreRow> dailyStores(@Param("organizationId") String organizationId, @Param("storeId") String storeId,
                                   @Param("weekStart") LocalDate weekStart, @Param("weekEnd") LocalDate weekEnd,
                                   @Param("at") OffsetDateTime at);

    @Select("""
        <script>
        SELECT btrim(x.title) AS title, btrim(x.area) AS area, count(*) AS occurrences,
               count(DISTINCT u.store_id) AS affected_stores,
               count(*) FILTER (WHERE u.status != 'CLOSED') AS open_count,
               (array_agg(u.id ORDER BY i.submitted_at DESC NULLS LAST, u.id DESC))[1] AS latest_issue_id
        FROM inspections i
        JOIN stores s ON s.id = i.store_id
        JOIN inspection_items x ON x.inspection_id = i.id AND x.store_id = i.store_id
        JOIN issues u ON u.item_id = x.id AND u.store_id = x.store_id
        WHERE s.organization_id = #{organizationId} AND i.plan_id IS NOT NULL
          AND i.business_date BETWEEN #{weekStart} AND #{weekEnd}
        <if test="storeId != null">AND i.store_id = #{storeId}</if>
        GROUP BY btrim(x.title), btrim(x.area)
        HAVING count(*) >= 2
        ORDER BY occurrences DESC, title, area
        LIMIT #{limit}
        </script>
        """)
    List<RecurringIssue> recurring(@Param("organizationId") String organizationId, @Param("storeId") String storeId,
                                   @Param("weekStart") LocalDate weekStart, @Param("weekEnd") LocalDate weekEnd,
                                   @Param("limit") int limit);

    record DailyStoreRow(String storeId, LocalDate businessDate, long onTimeCount, long lateCount, long missedCount,
                         long pendingCount, long issueCount, long openIssueCount, long adHocIssueCount,
                         long openAdHocIssueCount) {
        Stats stats() {
            return new Stats(onTimeCount, lateCount, missedCount, pendingCount, issueCount, openIssueCount,
                adHocIssueCount, openAdHocIssueCount);
        }
    }
}
