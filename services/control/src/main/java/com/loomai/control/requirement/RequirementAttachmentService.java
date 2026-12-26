package com.loomai.control.requirement;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class RequirementAttachmentService {
    private static final Set<String> ALLOWED = Set.of("pdf", "docx", "txt");

    private final RequirementAttachmentRepository repository;
    private final RequirementService requirements;
    private final RequirementAnalyzer analyzer;
    private final AttachmentParser parser;
    private final WorkspaceContext workspace;
    private final Path storageRoot;
    private final long maxBytes;

    public RequirementAttachmentService(RequirementAttachmentRepository repository, RequirementService requirements,
                                        RequirementAnalyzer analyzer, AttachmentParser parser,
                                        WorkspaceContext workspace,
                                        @Value("${loom.storage.root:./data/uploads}") String storageRoot,
                                        @Value("${loom.upload.max-bytes:20971520}") long maxBytes) {
        this.repository = repository;
        this.requirements = requirements;
        this.analyzer = analyzer;
        this.parser = parser;
        this.workspace = workspace;
        this.storageRoot = Paths.get(storageRoot).toAbsolutePath().normalize();
        this.maxBytes = maxBytes;
    }

    public List<RequirementAttachment> list(UUID requirementId) {
        requirements.get(requirementId);
        return repository.findByRequirement(workspace.tenantId(), requirementId);
    }

    public RequirementAttachment upload(UUID requirementId, MultipartFile file) {
        Requirement requirement = requirements.get(requirementId);
        if (file == null || file.isEmpty()) {
            throw ApiException.unprocessable("ATTACHMENT_EMPTY", "Attachment is empty", null);
        }
        if (file.getSize() > maxBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "ATTACHMENT_TOO_LARGE",
                    "Attachment exceeds " + maxBytes + " bytes", false, null);
        }
        String fileName = safeFileName(file.getOriginalFilename());
        String extension = extension(fileName);
        if (!ALLOWED.contains(extension)) {
            throw ApiException.unprocessable("ATTACHMENT_TYPE_UNSUPPORTED",
                    "Only PDF, DOCX and TXT attachments are accepted", null);
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ATTACHMENT_READ_FAILED",
                    "Could not read the uploaded file", true, null);
        }
        UUID id = Ids.uuidv7();
        String storageKey = workspace.tenantId() + "/" + id + "." + extension;
        Path target = storageRoot.resolve(storageKey).normalize();
        if (!target.startsWith(storageRoot)) throw new IllegalStateException("Unsafe attachment path");
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "ATTACHMENT_STORAGE_FAILED",
                    "Could not persist the attachment", true, null);
        }

        String parseStatus = "parsed";
        String parseError = null;
        List<RequirementAttachment.Segment> segments = List.of();
        try {
            segments = parser.parse(extension, bytes);
        } catch (Exception e) {
            parseStatus = "failed";
            parseError = (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            if (parseError.length() > 1000) parseError = parseError.substring(0, 1000);
        }
        repository.insert(id, workspace.tenantId(), requirement.projectId(), requirementId, fileName,
                contentType(extension), bytes.length, sha256(bytes), storageKey, parseStatus, parseError,
                segments, workspace.actorId());
        return get(id);
    }

    public RequirementAttachment get(UUID attachmentId) {
        return repository.findById(workspace.tenantId(), attachmentId)
                .orElseThrow(() -> ApiException.notFound("ATTACHMENT_NOT_FOUND", "Attachment not found"));
    }

    public RequirementAttachment reparse(UUID attachmentId) {
        RequirementAttachment attachment = get(attachmentId);
        byte[] bytes = readStored(attachment);
        String extension = extension(attachment.fileName());
        String parseStatus = "parsed";
        String parseError = null;
        List<RequirementAttachment.Segment> segments = List.of();
        try {
            segments = parser.parse(extension, bytes);
        } catch (Exception e) {
            parseStatus = "failed";
            parseError = (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            if (parseError.length() > 1000) parseError = parseError.substring(0, 1000);
        }
        repository.updateParseResult(workspace.tenantId(), attachmentId, parseStatus, parseError, segments);
        return get(attachmentId);
    }

    public Downloaded download(UUID attachmentId) {
        RequirementAttachment attachment = get(attachmentId);
        return new Downloaded(attachment, readStored(attachment));
    }

    private byte[] readStored(RequirementAttachment attachment) {
        Path file = storageRoot.resolve(attachment.storageKey()).normalize();
        if (!file.startsWith(storageRoot)) throw new IllegalStateException("Unsafe attachment path");
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ATTACHMENT_FILE_MISSING",
                    "Original attachment file is unavailable", false, null);
        }
    }

    private String safeFileName(String raw) {
        String name = raw == null ? "attachment" : Paths.get(raw.replace('\\', '/')).getFileName().toString();
        name = name.replace("\u0000", "").strip();
        if (name.isBlank()) return "attachment";
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String contentType(String extension) {
        return switch (extension) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            default -> "text/plain";
        };
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record Downloaded(RequirementAttachment attachment, byte[] bytes) {}
}
