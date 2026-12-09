package cn.chainstore.ops.attachment;

import cn.chainstore.ops.common.ApiException;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttachmentServiceTest {

    private static final String STORE_ID = "north-street";
    private static final String ATTACHMENT_ID = "photo-id";
    private static final Account UPLOADER = new Account("night", "org", STORE_ID, "night", "晚班", Role.STAFF);
    private static final Account COWORKER = new Account("morning", "org", STORE_ID, "morning", "早班", Role.STAFF);
    private static final byte[] JPEG_PREFIX = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};

    private final IdentityService identities = mock(IdentityService.class);
    private final AttachmentMapper mapper = mock(AttachmentMapper.class);
    private final AttachmentStorage storage = mock(AttachmentStorage.class);
    private final AttachmentService service = new AttachmentService(identities, mapper, storage);

    @Test
    void trustsPhotoBytesOverTheFileNameAndClientContentType() throws Exception {
        var file = new MockMultipartFile("file", "C:\\fakepath\\闭店照片.jpg", "application/octet-stream", JPEG_PREFIX);

        Attachment attachment = service.upload(UPLOADER, STORE_ID, file);

        assertThat(attachment.fileName()).isEqualTo("闭店照片.jpg");
        assertThat(attachment.contentType()).isEqualTo("image/jpeg");
        var body = ArgumentCaptor.forClass(RequestBody.class);
        verify(storage).put(eq(attachment), body.capture());
        try (var input = body.getValue().contentStreamProvider().newStream()) {
            assertThat(input.readAllBytes()).isEqualTo(JPEG_PREFIX);
        }
        verify(mapper).insert(attachment);
    }

    @Test
    void rejectsSvgDisguisedAsPngBeforeWritingStorage() {
        var file = new MockMultipartFile("file", "photo.png", "image/png", "<svg/>".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.upload(UPLOADER, STORE_ID, file))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("照片格式");
        verifyNoInteractions(mapper, storage);
    }

    @Test
    void removesTheObjectWhenTheDatabaseRejectsMetadata() {
        var file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", JPEG_PREFIX);
        var failure = new DataAccessResourceFailureException("数据库连接中断");
        doThrow(failure).when(mapper).insert(any(Attachment.class));

        assertThatThrownBy(() -> service.upload(UPLOADER, STORE_ID, file)).isSameAs(failure);

        var attachment = ArgumentCaptor.forClass(Attachment.class);
        var order = inOrder(storage, mapper);
        order.verify(storage).put(attachment.capture(), any(RequestBody.class));
        order.verify(mapper).insert(attachment.getValue());
        order.verify(storage).deleteUnregistered(attachment.getValue());
    }

    @Test
    void exposesPendingPhotoOnlyToUploaderAndClaimedPhotoWithinStoreScope() {
        Attachment pending = photo(null);
        Attachment claimed = photo(OffsetDateTime.parse("2026-12-09T23:00:00+08:00"));
        when(mapper.find(ATTACHMENT_ID)).thenReturn(pending, pending, claimed);

        assertThat(service.requireReadable(UPLOADER, ATTACHMENT_ID)).isEqualTo(pending);
        assertThatThrownBy(() -> service.requireReadable(COWORKER, ATTACHMENT_ID))
                .isInstanceOf(ApiException.class).hasMessage("照片不存在");
        assertThat(service.requireReadable(COWORKER, ATTACHMENT_ID)).isEqualTo(claimed);
        verify(identities).requireStore(COWORKER, STORE_ID);
    }

    @Test
    void rejectsReuseByOwnerAndKeepsOwnershipPrivate() {
        when(mapper.find(ATTACHMENT_ID)).thenReturn(photo(OffsetDateTime.parse("2026-12-09T23:00:00+08:00")));

        assertThatThrownBy(() -> service.claim(ATTACHMENT_ID, UPLOADER, STORE_ID))
                .isInstanceOf(ApiException.class).hasMessageContaining("已关联");
        assertThatThrownBy(() -> service.claim(ATTACHMENT_ID, COWORKER, STORE_ID))
                .isInstanceOf(ApiException.class).hasMessage("照片不存在");
    }

    private Attachment photo(OffsetDateTime claimedAt) {
        return new Attachment(ATTACHMENT_ID, STORE_ID, UPLOADER.id(), "photos/" + ATTACHMENT_ID,
                "闭店照片.jpg", "image/jpeg", JPEG_PREFIX.length, claimedAt);
    }
}
