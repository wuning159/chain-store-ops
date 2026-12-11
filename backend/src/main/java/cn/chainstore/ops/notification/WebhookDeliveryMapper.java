package cn.chainstore.ops.notification;

import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface WebhookDeliveryMapper {
    String INSERT_DELIVERY = """
        INSERT INTO issue_webhook_deliveries (target_id, target_fingerprint, kind, source_id, issue_id, issue_code,
                                            store_id, store_name, occurred_at, due_at, next_attempt_at)
        """;
    String TARGET_SCOPE = """
        AND s.organization_id = #{target.organizationId}
        AND (CAST(#{target.storeId,jdbcType=VARCHAR} AS varchar) IS NULL OR s.id = #{target.storeId,jdbcType=VARCHAR})
        """;
    String NOTHING_IF_EXISTS = "ON CONFLICT (target_id, kind, source_id) DO NOTHING";

    @Insert(INSERT_DELIVERY + """
        SELECT #{target.id}, #{fingerprint}, #{kind}, #{sourceId}, u.id, u.code, s.id, s.name,
               #{at}, u.due_at, #{at}
        FROM issues u JOIN stores s ON s.id = u.store_id
        WHERE u.id = #{issueId}
        """ + TARGET_SCOPE + NOTHING_IF_EXISTS)
    void enqueue(@Param("target") WebhookSettings.Target target, @Param("fingerprint") String fingerprint,
                 @Param("kind") NoticeKind kind, @Param("sourceId") String sourceId, @Param("issueId") String issueId,
                 @Param("at") OffsetDateTime at);

    // 出站提醒和关单以异常行锁串行，唯一键封住重复扫描。
    @Insert(INSERT_DELIVERY + """
        SELECT #{target.id}, #{fingerprint}, #{kind}, u.id, u.id, u.code, s.id, s.name, #{at}, u.due_at, #{at}
        FROM issues u JOIN stores s ON s.id = u.store_id
        WHERE u.status != 'CLOSED' AND u.due_at < #{dueBefore}
        """ + TARGET_SCOPE + """
        AND NOT EXISTS (SELECT 1 FROM issue_webhook_deliveries d
            WHERE d.target_id = #{target.id} AND d.kind = #{kind} AND d.source_id = u.id)
        ORDER BY u.id FOR SHARE OF u
        """ + NOTHING_IF_EXISTS)
    void enqueueOverdue(@Param("target") WebhookSettings.Target target, @Param("fingerprint") String fingerprint,
                        @Param("kind") NoticeKind kind, @Param("dueBefore") OffsetDateTime dueBefore,
                        @Param("at") OffsetDateTime at);

    @Select(value = """
        <script>
        WITH ready AS (
            SELECT id FROM issue_webhook_deliveries
            WHERE state = 'PENDING' AND next_attempt_at &lt;= #{now}
              AND (target_id, target_fingerprint, kind) IN
              <foreach collection="subscriptions" item="entry" open="(" separator="," close=")">
                (#{entry.targetId}, #{entry.fingerprint}, #{entry.kind})
              </foreach>
            ORDER BY next_attempt_at, occurred_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
        ), reserved AS (
            UPDATE issue_webhook_deliveries d
            SET claim_token = CAST(#{token} AS uuid), next_attempt_at = #{leaseUntil}
            FROM ready WHERE d.id = ready.id
            RETURNING d.*
        )
        SELECT d.id::text AS id, d.target_id, d.kind, d.issue_id, d.issue_code, d.store_name,
               d.occurred_at, d.due_at, d.attempts, u.status = 'CLOSED' AS issue_closed
        FROM reserved d JOIN issues u ON u.id = d.issue_id
        </script>
        """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Delivery claim(@Param("now") OffsetDateTime now, @Param("leaseUntil") OffsetDateTime leaseUntil,
                   @Param("token") String token, @Param("subscriptions") List<WebhookSettings.Subscription> subscriptions);

    @Update("""
        UPDATE issue_webhook_deliveries
        SET state = #{state}, attempts = #{attempts}, next_attempt_at = #{nextAttempt}, claim_token = NULL,
            last_error = #{error,jdbcType=VARCHAR}
        WHERE id = CAST(#{id} AS uuid) AND state = 'PENDING' AND claim_token = CAST(#{token} AS uuid)
        """)
    int finish(@Param("id") String id, @Param("token") String token, @Param("state") State state,
               @Param("attempts") int attempts, @Param("nextAttempt") OffsetDateTime nextAttempt,
               @Param("error") String error);

    enum State { PENDING, DELIVERED, FAILED, CANCELLED }

    record Delivery(String id, String targetId, NoticeKind kind, String issueId, String issueCode, String storeName,
                    OffsetDateTime occurredAt, OffsetDateTime dueAt, int attempts, boolean issueClosed) {}
}
