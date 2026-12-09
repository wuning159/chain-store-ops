package cn.chainstore.ops.attachment;

import java.time.OffsetDateTime;

record Attachment(String id, String storeId, String uploaderId, String objectKey, String fileName,
                  String contentType, long byteSize, OffsetDateTime claimedAt) {
}
