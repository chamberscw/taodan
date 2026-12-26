package com.loomai.control.requirement;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
public class RequirementAttachmentController {
    private final RequirementAttachmentService service;

    public RequirementAttachmentController(RequirementAttachmentService service) {
        this.service = service;
    }

    @GetMapping("/v1/requirements/{requirementId}/attachments")
    public List<RequirementAttachment> list(@PathVariable UUID requirementId) {
        return service.list(requirementId);
    }

    @PostMapping(value = "/v1/requirements/{requirementId}/attachments",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<RequirementAttachment> upload(@PathVariable UUID requirementId,
                                                         @RequestParam("file") MultipartFile file) {
        RequirementAttachment attachment = service.upload(requirementId, file);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/v1/attachments/" + attachment.id())).body(attachment);
    }

    @GetMapping("/v1/attachments/{attachmentId}")
    public RequirementAttachment get(@PathVariable UUID attachmentId) {
        return service.get(attachmentId);
    }

    @PostMapping("/v1/attachments/{attachmentId}/reparse")
    public RequirementAttachment reparse(@PathVariable UUID attachmentId) {
        return service.reparse(attachmentId);
    }

    @GetMapping("/v1/attachments/{attachmentId}/content")
    public ResponseEntity<byte[]> content(@PathVariable UUID attachmentId) {
        var download = service.download(attachmentId);
        RequirementAttachment attachment = download.attachment();
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(attachment.fileName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(attachment.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(download.bytes());
    }
}
