package com.loomai.control.requirement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RequirementAttachmentRepository {
    private static final String COLS = "id, requirement_id, file_name, content_type, size_bytes, sha256, "
            + "storage_key, parse_status, parse_error, parsed_segments, created_at";
    private final DSLContext db;
    private final ObjectMapper json;

    public RequirementAttachmentRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<RequirementAttachment> findByRequirement(UUID tenantId, UUID requirementId) {
        return db.fetch("select " + COLS + " from control.requirement_attachment "
                        + "where tenant_id = ? and requirement_id = ? order by created_at, id",
                Ids.binary(tenantId), Ids.binary(requirementId)).map(this::map);
    }

    public Optional<RequirementAttachment> findById(UUID tenantId, UUID attachmentId) {
        Record row = db.fetchOne("select " + COLS + " from control.requirement_attachment "
                + "where tenant_id = ? and id = ?", Ids.binary(tenantId), Ids.binary(attachmentId));
        return Optional.ofNullable(row).map(this::map);
    }

    public void insert(UUID id, UUID tenantId, UUID projectId, UUID requirementId, String fileName,
                       String contentType, long sizeBytes, String sha256, String storageKey,
                       String parseStatus, String parseError, List<RequirementAttachment.Segment> segments,
                       UUID createdBy) {
        db.execute("insert into control.requirement_attachment "
                        + "(id, tenant_id, project_id, requirement_id, file_name, content_type, size_bytes, "
                        + "sha256, storage_key, parse_status, parse_error, parsed_segments, created_by, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(requirementId),
                fileName, contentType, sizeBytes, sha256, storageKey, parseStatus, parseError,
                jsonString(segments), Ids.binary(createdBy));
    }

    public void updateParseResult(UUID tenantId, UUID attachmentId, String parseStatus, String parseError,
                                  List<RequirementAttachment.Segment> segments) {
        db.execute("update control.requirement_attachment set parse_status = ?, parse_error = ?, "
                        + "parsed_segments = ? where tenant_id = ? and id = ?",
                parseStatus, parseError, jsonString(segments), Ids.binary(tenantId), Ids.binary(attachmentId));
    }

    public long countByRequirement(UUID tenantId, UUID requirementId) {
        Long count = db.fetchOne("select count(*) as n from control.requirement_attachment "
                        + "where tenant_id = ? and requirement_id = ?",
                Ids.binary(tenantId), Ids.binary(requirementId)).get("n", Long.class);
        return count == null ? 0 : count;
    }

    /** Storage keys of every attachment in a project; read before a project cascade delete removes the rows. */
    public List<String> storageKeysForProject(UUID tenantId, UUID projectId) {
        return db.fetch("select storage_key from control.requirement_attachment "
                        + "where tenant_id = ? and project_id = ?",
                Ids.binary(tenantId), Ids.binary(projectId)).map(row -> row.get("storage_key", String.class));
    }

    private RequirementAttachment map(Record row) {
        List<RequirementAttachment.Segment> segments = List.of();
        String raw = row.get("parsed_segments", String.class);
        if (raw != null) {
            try {
                segments = json.readValue(raw, new TypeReference<List<RequirementAttachment.Segment>>() {});
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("parsed_segments JSON is invalid", e);
            }
        }
        return new RequirementAttachment(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("requirement_id", byte[].class)),
                row.get("file_name", String.class),
                row.get("content_type", String.class),
                row.get("size_bytes", Long.class),
                row.get("sha256", String.class),
                row.get("parse_status", String.class),
                row.get("parse_error", String.class),
                segments,
                row.get("storage_key", String.class),
                instant(row.get("created_at", LocalDateTime.class)));
    }

    private String jsonString(List<RequirementAttachment.Segment> segments) {
        if (segments == null) return null;
        try {
            return json.writeValueAsString(segments);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("attachment segments are not serializable", e);
        }
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
