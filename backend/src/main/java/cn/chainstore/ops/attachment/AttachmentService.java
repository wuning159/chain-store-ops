package cn.chainstore.ops.attachment;

import cn.chainstore.ops.common.ApiException;
import cn.chainstore.ops.identity.Account;
import cn.chainstore.ops.identity.IdentityService;
import cn.chainstore.ops.identity.Role;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.ContentStreamProvider;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

@Service
public class AttachmentService {

    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final int MAX_NAME_LENGTH = 255;
    private static final int HEADER_BYTES = 12;
    private static final int WEBP_TYPE_OFFSET = 8;
    private static final String WEBP_CONTENT_TYPE = "image/webp";
    private static final byte[] JPEG_HEADER = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_HEADER = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] RIFF_HEADER = "RIFF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP_HEADER = "WEBP".getBytes(StandardCharsets.US_ASCII);

    private final IdentityService identities;
    private final AttachmentMapper mapper;
    private final AttachmentStorage storage;

    AttachmentService(IdentityService identities, AttachmentMapper mapper, AttachmentStorage storage) {
        this.identities = identities;
        this.mapper = mapper;
        this.storage = storage;
    }

    @Transactional
    public Attachment upload(Account actor, String storeId, MultipartFile file) {
        identities.requireCurrentBusinessActor(actor);
        identities.requireStoreForEvidence(actor, storeId);
        if (actor.role() != Role.STAFF && actor.role() != Role.MANAGER && actor.role() != Role.SUPERVISOR) {
            throw ApiException.forbidden("只有店员、店长和区域督导可以上传现场照片");
        }
        if (file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw ApiException.badRequest("请选择一张不超过 10 MiB 的照片");
        }

        String fileName = fileName(file.getOriginalFilename());
        String contentType = detectContentType(file);
        String id = UUID.randomUUID().toString();
        Attachment attachment = new Attachment(id, storeId, actor.id(), "photos/" + id, fileName, contentType,
                file.getSize(), null);
        ContentStreamProvider streams = ContentStreamProvider.fromInputStreamSupplier(() -> openUpload(file));
        storage.put(attachment, RequestBody.fromContentProvider(streams, attachment.byteSize(), contentType));
        try {
            mapper.insert(attachment);
        } catch (RuntimeException failure) {
            storage.deleteUnregistered(attachment);
            throw failure;
        }
        return attachment;
    }

    // 附件绑定与检查、随手报或整改轮次一起提交，业务事务回滚时允许重新绑定。
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(String attachmentId, Account actor, String storeId) {
        if (!StringUtils.hasText(attachmentId)) {
            throw ApiException.badRequest("请选择要提交的照片");
        }
        identities.requireStore(actor, storeId);
        if (mapper.claim(attachmentId, storeId, actor.id()) == 0) {
            Attachment attachment = mapper.find(attachmentId);
            if (attachment == null || !attachment.storeId().equals(storeId) || !attachment.uploaderId().equals(actor.id())) {
                throw ApiException.notFound("照片不存在");
            }
            throw ApiException.conflict("该照片已关联业务记录，请上传本轮照片");
        }
    }

    Attachment requireReadable(Account actor, String id) {
        Attachment attachment = mapper.find(id);
        if (attachment == null || (attachment.claimedAt() == null && !attachment.uploaderId().equals(actor.id()))) {
            throw ApiException.notFound("照片不存在");
        }
        identities.requireStore(actor, attachment.storeId());
        return attachment;
    }

    private String fileName(String original) {
        if (!StringUtils.hasText(original)) {
            return "photo";
        }
        String cleaned = StringUtils.getFilename(original.replace('\\', '/')).replaceAll("\\p{Cntrl}", "").strip();
        if (cleaned.length() > MAX_NAME_LENGTH) {
            throw ApiException.badRequest("文件名过长");
        }
        return cleaned.isEmpty() ? "photo" : cleaned;
    }

    private String detectContentType(MultipartFile file) {
        byte[] header;
        try (InputStream input = file.getInputStream()) {
            header = input.readNBytes(HEADER_BYTES);
        } catch (IOException failure) {
            throw ApiException.badRequest("无法读取上传的照片");
        }
        // 文件名与请求头可由客户端任意指定，响应类型只取自文件内容。
        if (startsWith(header, 0, JPEG_HEADER)) {
            return MediaType.IMAGE_JPEG_VALUE;
        }
        if (startsWith(header, 0, PNG_HEADER)) {
            return MediaType.IMAGE_PNG_VALUE;
        }
        if (startsWith(header, 0, RIFF_HEADER) && startsWith(header, WEBP_TYPE_OFFSET, WEBP_HEADER)) {
            return WEBP_CONTENT_TYPE;
        }
        throw ApiException.badRequest("照片格式须为 JPEG、PNG 或 WebP");
    }

    private boolean startsWith(byte[] header, int offset, byte[] signature) {
        int end = offset + signature.length;
        return header.length >= end && Arrays.equals(header, offset, end, signature, 0, signature.length);
    }

    private InputStream openUpload(MultipartFile file) {
        try {
            return file.getInputStream();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
