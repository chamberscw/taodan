package com.loomai.control.appspec;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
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
public class AppSpecRepository {
    private static final String COLS = "id, project_id, requirement_id, version_no, status, content, digest, "
            + "confirmed_by, confirmed_at, superseded_by_version_no, created_by, created_at";
    private final DSLContext db;
    private final ObjectMapper json;

    public AppSpecRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<AppSpec> findByRequirement(UUID tenantId, UUID requirementId) {
        return db.fetch("select " + COLS + " from control.app_spec where tenant_id = ? and requirement_id = ? "
                        + "order by version_no desc",
                Ids.binary(tenantId), Ids.binary(requirementId)).map(this::map);
    }

    public Optional<AppSpec> findById(UUID tenantId, UUID appSpecId) {
        Record row = db.fetchOne("select " + COLS + " from control.app_spec where tenant_id = ? and id = ?",
                Ids.binary(tenantId), Ids.binary(appSpecId));
        return Optional.ofNullable(row).map(this::map);
    }

    public int nextVersion(UUID tenantId, UUID projectId) {
        Long max = db.fetchOne("select coalesce(max(version_no), 0) as n from control.app_spec "
                        + "where tenant_id = ? and project_id = ?",
                Ids.binary(tenantId), Ids.binary(projectId)).get("n", Long.class);
        return (max == null ? 0 : max.intValue()) + 1;
    }

    public void insert(UUID id, UUID tenantId, UUID projectId, UUID requirementId, int versionNo,
                       String content, String digest, UUID createdBy) {
        db.execute("insert into control.app_spec "
                        + "(id, tenant_id, project_id, requirement_id, version_no, status, content, digest, "
                        + "created_by, created_at) values (?, ?, ?, ?, ?, 'draft', ?, ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(requirementId),
                versionNo, content, digest, Ids.binary(createdBy));
    }

    public boolean updateDraft(UUID tenantId, UUID id, String content, String digest) {
        return db.execute("update control.app_spec set content = ?, digest = ? "
                        + "where tenant_id = ? and id = ? and status = 'draft'",
                content, digest, Ids.binary(tenantId), Ids.binary(id)) == 1;
    }

    public boolean confirm(UUID tenantId, UUID id, UUID confirmedBy) {
        return db.execute("update control.app_spec set status = 'confirmed', confirmed_by = ?, "
                        + "confirmed_at = current_timestamp(6) where tenant_id = ? and id = ? and status = 'draft'",
                Ids.binary(confirmedBy), Ids.binary(tenantId), Ids.binary(id)) == 1;
    }

    public void supersedePrevious(UUID tenantId, UUID requirementId, UUID excludingId, int newVersionNo) {
        db.execute("update control.app_spec set status = 'superseded', superseded_by_version_no = ? "
                        + "where tenant_id = ? and requirement_id = ? and status = 'confirmed' and id <> ?",
                newVersionNo, Ids.binary(tenantId), Ids.binary(requirementId), Ids.binary(excludingId));
    }

    private AppSpec map(Record row) {
        String content = row.get("content", String.class);
        JsonNode node;
        try {
            node = json.readTree(content);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("app_spec.content is invalid JSON", e);
        }
        byte[] confirmedBy = row.get("confirmed_by", byte[].class);
        return new AppSpec(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("project_id", byte[].class)),
                Ids.fromBytes(row.get("requirement_id", byte[].class)),
                row.get("version_no", Integer.class),
                row.get("status", String.class),
                node,
                row.get("digest", String.class),
                confirmedBy == null ? null : Ids.fromBytes(confirmedBy),
                instant(row.get("confirmed_at", LocalDateTime.class)),
                row.get("superseded_by_version_no", Integer.class),
                Ids.fromBytes(row.get("created_by", byte[].class)),
                instant(row.get("created_at", LocalDateTime.class)));
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
