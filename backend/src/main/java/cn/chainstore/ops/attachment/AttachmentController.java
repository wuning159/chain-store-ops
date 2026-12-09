package cn.chainstore.ops.attachment;

import cn.chainstore.ops.identity.Account;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/attachments")
class AttachmentController {

    private final AttachmentService service;
    private final AttachmentStorage storage;

    AttachmentController(AttachmentService service, AttachmentStorage storage) {
        this.service = service;
        this.storage = storage;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    AttachmentSummary upload(@AuthenticationPrincipal(expression = "account") Account account,
                             @RequestParam("storeId") String storeId, @RequestParam("file") MultipartFile file) {
        Attachment attachment = service.upload(account, storeId, file);
        return new AttachmentSummary(attachment.id(), attachment.fileName(), attachment.contentType(), attachment.byteSize());
    }

    @GetMapping("/{id}/content")
    ResponseEntity<InputStreamResource> content(@AuthenticationPrincipal(expression = "account") Account account,
                                                @PathVariable("id") String id) {
        Attachment attachment = service.requireReadable(account, id);
        ContentDisposition disposition = ContentDisposition.inline().filename(attachment.fileName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(attachment.contentType()))
                .contentLength(attachment.byteSize())
                .body(new InputStreamResource(storage.open(attachment)));
    }

    record AttachmentSummary(String id, String fileName, String contentType, long size) {
    }
}
