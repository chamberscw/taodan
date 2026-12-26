package com.loomai.control.requirement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RequirementRepository {
    private static final String COLS = "id, project_id, source_text, source_attachments, status, "
            + "current_spec_version, created_at";
    private final DSLContext db;
    private final ObjectMapper json;

    public RequirementRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<Requirement> findAll(UUID tenantId, UUID projectId) {
        return db.fetch("select " + COLS + " from control.requirement where tenant_id = ? and project_id = ? "
                        + "order by created_at desc, id desc limit 100",
                Ids.binary(tenantId), Ids.binary(projectId)).map(this::map);
    }

    public Optional<Requirement> findById(UUID tenantId, UUID requirementId) {
        Record row = db.fetchOne("select " + COLS + " from control.requirement where tenant_id = ? and id = ?",
                Ids.binary(tenantId), Ids.binary(requirementId));
        return Optional.ofNullable(row).map(this::map);
    }

    public void insert(UUID id, UUID tenantId, UUID projectId, UUID actorId, String sourceText,
                       List<String> attachments) {
        String attachmentJson = null;
        if (attachments != null) {
            try {
                attachmentJson = json.writeValueAsString(attachments);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("sourceAttachments is not serializable", e);
            }
        }
        db.execute("insert into control.requirement "
                        + "(id, tenant_id, project_id, source_text, source_attachments, status, created_by, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, 'draft', ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), sourceText, attachmentJson,
                Ids.binary(actorId));
    }

    public void updateStatus(UUID tenantId, UUID requirementId, String status) {
        db.execute("update control.requirement set status = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ?",
                status, Ids.binary(tenantId), Ids.binary(requirementId));
    }

    public void markConfirmed(UUID tenantId, UUID requirementId, int specVersion) {
        db.execute("update control.requirement set status = 'confirmed', current_spec_version = ?, "
                        + "updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                specVersion, Ids.binary(tenantId), Ids.binary(requirementId));
    }

    private Requirement map(Record row) {
        String attachments = row.get("source_attachments", String.class);
        List<String> parsed = List.of();
        if (attachments != null) {
            try {
                parsed = json.readValue(attachments, new TypeReference<List<String>>() {});
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Invalid source_attachments JSON", e);
            }
        }
        Integer version = row.get("current_spec_version", Integer.class);
        LocalDateTime created = row.get("created_at", LocalDateTime.class);
        return new Requirement(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("project_id", byte[].class)),
                row.get("source_text", String.class),
                parsed,
                row.get("status", String.class),
                version,
                created == null ? null : created.toInstant(ZoneOffset.UTC)
        );
    }
}
