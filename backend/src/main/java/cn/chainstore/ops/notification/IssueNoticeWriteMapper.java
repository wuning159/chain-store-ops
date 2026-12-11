package cn.chainstore.ops.notification;

import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface IssueNoticeWriteMapper {
    @Insert("""
        INSERT INTO issue_notifications (issue_id, store_id, recipient_id, kind, source_id, created_at)
        SELECT #{issueId}, a.store_id, a.id, #{kind}, #{sourceId}, #{at}
        FROM staff_shifts m
        JOIN accounts a ON a.id = m.account_id AND a.store_id = m.store_id
        WHERE m.store_id = #{storeId} AND m.shift_id = #{targetShiftId} AND a.id != #{actorId}
          AND a.role = 'STAFF' AND a.enabled AND NOT a.must_change_password
        ON CONFLICT (recipient_id, kind, source_id) DO NOTHING
        """)
    int notifyShift(@Param("issueId") String issueId, @Param("storeId") String storeId,
                    @Param("targetShiftId") String targetShiftId, @Param("actorId") String actorId,
                    @Param("kind") NoticeKind kind, @Param("sourceId") String sourceId, @Param("at") OffsetDateTime at);

    @Insert("""
        INSERT INTO issue_notifications (issue_id, store_id, recipient_id, kind, source_id, created_at)
        SELECT #{issueId}, a.store_id, a.id, #{kind}, #{sourceId}, #{at}
        FROM accounts a WHERE a.store_id = #{storeId} AND a.role = 'MANAGER' AND a.enabled
        ON CONFLICT (recipient_id, kind, source_id) DO NOTHING
        """)
    int notifyManagers(@Param("issueId") String issueId, @Param("storeId") String storeId,
                       @Param("kind") NoticeKind kind, @Param("sourceId") String sourceId, @Param("at") OffsetDateTime at);

    @Insert("""
        INSERT INTO issue_notifications (issue_id, store_id, recipient_id, kind, source_id, created_at)
        SELECT #{issueId}, a.store_id, a.id, #{kind}, #{sourceId}, #{at}
        FROM accounts a WHERE a.id = #{recipientId} AND a.store_id = #{storeId} AND a.role = 'STAFF' AND a.enabled
        ON CONFLICT (recipient_id, kind, source_id) DO NOTHING
        """)
    int notifyStaff(@Param("issueId") String issueId, @Param("storeId") String storeId,
                    @Param("recipientId") String recipientId, @Param("kind") NoticeKind kind,
                    @Param("sourceId") String sourceId, @Param("at") OffsetDateTime at);

    // 锁定仍未关闭的异常，避免扫描与关单并发时按旧状态生成提醒。
    @Insert("""
        INSERT INTO issue_notifications (issue_id, store_id, recipient_id, kind, source_id, created_at)
        SELECT u.id, u.store_id, a.id, #{kind}, u.id, #{at}
        FROM issues u
        JOIN accounts a ON a.store_id = u.store_id AND a.role = 'MANAGER' AND a.enabled
        WHERE u.status != 'CLOSED' AND u.due_at < #{dueBefore}
          AND NOT EXISTS (
              SELECT 1 FROM issue_notifications n
              WHERE n.recipient_id = a.id AND n.kind = #{kind} AND n.source_id = u.id
          )
        ORDER BY u.id, a.id
        FOR SHARE OF u
        ON CONFLICT (recipient_id, kind, source_id) DO NOTHING
        """)
    int notifyOverdueManagers(@Param("kind") NoticeKind kind, @Param("dueBefore") OffsetDateTime dueBefore,
                              @Param("at") OffsetDateTime at);
}
