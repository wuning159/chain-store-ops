package cn.chainstore.ops.notification;

import java.time.OffsetDateTime;
import java.util.List;

final class NotificationApi {
    private NotificationApi() {}

    record Notice(String id, String kind, String issueId, String issueCode, String issueTitle, String storeName,
                  String storeZoneId, OffsetDateTime createdAt, OffsetDateTime readAt) {}

    record Inbox(List<Notice> items, long unreadCount, long total, long page, int pageSize) {}

    record UnreadCount(long unreadCount) {}
}
