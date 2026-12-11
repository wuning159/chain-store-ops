package cn.chainstore.ops.notification;

import cn.chainstore.ops.notification.NotificationApi.Notice;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface NotificationMapper {
    @Select("""
        <script>
        SELECT n.id::text AS id, n.kind, u.id AS issue_id, u.code AS issue_code, x.title AS issue_title,
               s.name AS store_name, s.zone_id AS store_zone_id, n.created_at, n.read_at
        FROM issue_notifications n
        JOIN issues u ON u.id = n.issue_id AND u.store_id = n.store_id
        JOIN stores s ON s.id = n.store_id
        JOIN inspection_items x ON x.id = u.item_id AND x.store_id = n.store_id
        WHERE n.recipient_id = #{recipientId} AND n.store_id = #{storeId}
        <if test="unreadOnly">AND n.read_at IS NULL</if>
        ORDER BY n.created_at DESC, n.id DESC
        </script>
        """)
    IPage<Notice> inbox(Page<Notice> page, @Param("recipientId") String recipientId, @Param("storeId") String storeId,
                        @Param("unreadOnly") boolean unreadOnly);

    @Select("""
        SELECT count(*) FROM issue_notifications
        WHERE recipient_id = #{recipientId} AND store_id = #{storeId} AND read_at IS NULL
        """)
    long unreadCount(@Param("recipientId") String recipientId, @Param("storeId") String storeId);

    @Update("""
        UPDATE issue_notifications SET read_at = COALESCE(read_at, #{at})
        WHERE id = #{id} AND recipient_id = #{recipientId} AND store_id = #{storeId}
        """)
    int read(@Param("id") long id, @Param("recipientId") String recipientId, @Param("storeId") String storeId,
             @Param("at") OffsetDateTime at);

    @Update("""
        UPDATE issue_notifications SET read_at = #{at}
        WHERE recipient_id = #{recipientId} AND store_id = #{storeId} AND read_at IS NULL
        """)
    int readAll(@Param("recipientId") String recipientId, @Param("storeId") String storeId,
                @Param("at") OffsetDateTime at);
}
