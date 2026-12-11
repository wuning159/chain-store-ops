package cn.chainstore.ops.closing;

import cn.chainstore.ops.closing.ClosingApi.IssueStatus;
import cn.chainstore.ops.closing.ClosingApi.IssueSeverity;
import cn.chainstore.ops.closing.ClosingApi.IssueSource;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface FollowUpMapper {
    @Select("""
        <script>
        SELECT s.id AS store_id, s.name AS store_name, s.zone_id AS store_zone_id, count(u.id) AS open_count,
               count(u.id) FILTER (WHERE u.due_at &lt; #{at}) AS overdue_count,
               count(u.id) FILTER (WHERE u.status = 'AWAITING_ACCEPTANCE') AS awaiting_acceptance,
               count(u.id) FILTER (WHERE u.status = 'IN_PROGRESS') AS in_progress,
               count(u.id) FILTER (WHERE u.status = 'AWAITING_REVIEW') AS awaiting_review,
               min(u.due_at) AS earliest_due_at
        FROM stores s LEFT JOIN issues u ON u.store_id = s.id AND u.status != 'CLOSED'
        WHERE s.organization_id = #{organizationId}
        <if test="storeId != null">AND s.id = #{storeId}</if>
        GROUP BY s.id, s.name, s.zone_id
        ORDER BY overdue_count DESC, open_count DESC, s.name, s.id
        </script>
        """)
    List<StoreRow> stores(@Param("organizationId") String organizationId, @Param("storeId") String storeId,
                          @Param("at") OffsetDateTime at);

    @Select("""
        <script>
        SELECT u.id, u.code, u.source, u.title, u.store_id, s.name AS store_name, s.zone_id AS store_zone_id,
               u.business_date, u.status, u.severity, a.id AS assignee_id, a.display_name AS assignee_name, u.due_at
        FROM issues_with_origin u
        JOIN stores s ON s.id = u.store_id
        JOIN accounts a ON a.id = u.assignee_id
        WHERE s.organization_id = #{organizationId} AND u.status != 'CLOSED'
        <if test="storeId != null">AND u.store_id = #{storeId}</if>
        <if test="status != null">AND u.status = #{status}</if>
        <if test="overdueOnly">AND u.due_at &lt; #{at}</if>
        ORDER BY u.due_at, u.id
        </script>
        """)
    IPage<IssueRow> openIssues(Page<IssueRow> page, @Param("organizationId") String organizationId,
                              @Param("storeId") String storeId, @Param("status") IssueStatus status,
                              @Param("overdueOnly") boolean overdueOnly, @Param("at") OffsetDateTime at);

    record StoreRow(String storeId, String storeName, String storeZoneId, long openCount, long overdueCount,
                    long awaitingAcceptance, long inProgress, long awaitingReview, OffsetDateTime earliestDueAt) {}

    record IssueRow(String id, String code, IssueSource source, String title, String storeId, String storeName, String storeZoneId,
                    LocalDate businessDate, IssueStatus status, IssueSeverity severity, String assigneeId, String assigneeName,
                    OffsetDateTime dueAt) {}
}
