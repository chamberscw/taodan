package com.loomai.control.memory;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Curated, sourced project memory. Only confirmed, unexpired entries are retrieval context; never cross tenant. */
@Service
public class ProjectMemoryService {
    public record CreateRequest(String kind, String title, String content, String sourceRef, Instant expiresAt) {}
    public record UpdateRequest(String kind, String title, String content, String sourceRef, Instant expiresAt) {}
    public record MemoryView(UUID id, UUID projectId, String kind, String title, String content, String sourceRef,
                             String status, UUID createdBy, Instant createdAt, UUID updatedBy, Instant updatedAt,
                             UUID confirmedBy, Instant confirmedAt, Instant expiresAt) {}
    private static final Set<String> KINDS = Set.of("decision", "term", "constraint");
    private final DSLContext db; private final WorkspaceContext workspace; private final ProjectService projects; private final AuditTrailService audit;
    public ProjectMemoryService(DSLContext db, WorkspaceContext workspace, ProjectService projects, AuditTrailService audit) {
        this.db = db; this.workspace = workspace; this.projects = projects; this.audit = audit;
    }

    public List<MemoryView> list(UUID projectId, String query, String status, String kind) {
        projects.get(projectId); expireDue(projectId);
        StringBuilder sql = new StringBuilder("select * from control.project_memory where tenant_id = ? and project_id = ?");
        List<Object> args = new ArrayList<>(); args.add(Ids.binary(workspace.tenantId())); args.add(Ids.binary(projectId));
        if (status != null && !status.isBlank()) { sql.append(" and status = ?"); args.add(status); }
        if (kind != null && !kind.isBlank()) { sql.append(" and kind = ?"); args.add(kind); }
        if (query != null && !query.isBlank()) { sql.append(" and (lower(title) like ? or lower(content) like ? or lower(source_ref) like ?)");
            String q = "%" + query.toLowerCase() + "%"; args.add(q); args.add(q); args.add(q); }
        sql.append(" order by updated_at desc, id desc limit 200");
        return db.fetch(sql.toString(), args.toArray()).map(this::map);
    }
    public MemoryView get(UUID id) {
        Record r = db.fetchOne("select * from control.project_memory where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("PROJECT_MEMORY_NOT_FOUND", "Project memory not found");
        expireDue(Ids.fromBytes(r.get("project_id", byte[].class)));
        r = db.fetchOne("select * from control.project_memory where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("PROJECT_MEMORY_NOT_FOUND", "Project memory not found");
        return map(r);
    }
    @Transactional
    public MemoryView create(UUID projectId, CreateRequest request) {
        projects.get(projectId); validate(request.kind(), request.title(), request.content(), request.sourceRef(), request.expiresAt());
        UUID id = Ids.uuidv7();
        db.execute("insert into control.project_memory (id, tenant_id, project_id, kind, title, content, source_ref, status, created_by, created_at, updated_by, updated_at, expires_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 'proposed', ?, current_timestamp(6), ?, current_timestamp(6), ?)",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), request.kind(), request.title().trim(), request.content().trim(),
                request.sourceRef().trim(), Ids.binary(workspace.actorId()), Ids.binary(workspace.actorId()), local(request.expiresAt()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "memory.created", "projectMemory", id.toString(), null,
                Map.of("kind", request.kind(), "title", request.title().trim()));
        return get(id);
    }
    @Transactional
    public MemoryView update(UUID id, UpdateRequest request) {
        MemoryView old = get(id);
        validate(request.kind(), request.title(), request.content(), request.sourceRef(), request.expiresAt());
        db.execute("update control.project_memory set kind = ?, title = ?, content = ?, source_ref = ?, expires_at = ?, status = 'proposed', "
                        + "confirmed_by = null, confirmed_at = null, updated_by = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                request.kind(), request.title().trim(), request.content().trim(), request.sourceRef().trim(), local(request.expiresAt()),
                Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(id));
        audit.record(old.projectId(), "user", workspace.actorId().toString(), null, "memory.updated", "projectMemory", id.toString(), null,
                Map.of("kind", request.kind(), "requiresConfirmation", true));
        return get(id);
    }
    @Transactional
    public MemoryView confirm(UUID id) {
        MemoryView m = get(id);
        if ("expired".equals(m.status())) throw ApiException.conflict("MEMORY_ALREADY_EXPIRED", "Expired memory must be edited before confirmation", null);
        if (m.expiresAt() != null && !m.expiresAt().isAfter(Instant.now())) throw ApiException.conflict("MEMORY_ALREADY_EXPIRED", "Memory expiry is in the past", null);
        if (!"confirmed".equals(m.status())) {
            db.execute("update control.project_memory set status = 'confirmed', confirmed_by = ?, confirmed_at = current_timestamp(6), "
                            + "updated_by = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                    Ids.binary(workspace.actorId()), Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(id));
            audit.record(m.projectId(), "user", workspace.actorId().toString(), null, "memory.confirmed", "projectMemory", id.toString(), null,
                    Map.of("kind", m.kind()));
        }
        return get(id);
    }
    @Transactional
    public MemoryView expire(UUID id) {
        MemoryView m = get(id);
        db.execute("update control.project_memory set status = 'expired', updated_by = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(id));
        audit.record(m.projectId(), "user", workspace.actorId().toString(), null, "memory.expired", "projectMemory", id.toString(), null, Map.of("kind", m.kind()));
        return get(id);
    }
    @Transactional
    public void forget(UUID id) {
        MemoryView m = get(id);
        db.execute("delete from control.project_memory where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
        audit.record(m.projectId(), "user", workspace.actorId().toString(), null, "memory.forgotten", "projectMemory", id.toString(), null,
                Map.of("kind", m.kind(), "reason", "data subject/project memory forget request"));
    }
    public List<MemoryView> context(UUID projectId, String query) { return list(projectId, query, "confirmed", null); }
    private void expireDue(UUID projectId) {
        db.execute("update control.project_memory set status = 'expired', updated_at = current_timestamp(6) where tenant_id = ? and project_id = ? "
                + "and status = 'confirmed' and expires_at is not null and expires_at <= current_timestamp(6)", Ids.binary(workspace.tenantId()), Ids.binary(projectId));
    }
    private void validate(String kind, String title, String content, String sourceRef, Instant expiresAt) {
        if (kind == null || !KINDS.contains(kind)) throw ApiException.badRequest("MEMORY_KIND_INVALID", "kind must be decision, term or constraint");
        if (title == null || title.isBlank() || title.length() > 200) throw ApiException.badRequest("MEMORY_TITLE_INVALID", "title is required and must be <= 200 chars");
        if (content == null || content.isBlank()) throw ApiException.badRequest("MEMORY_CONTENT_REQUIRED", "content is required");
        if (sourceRef == null || sourceRef.isBlank()) throw ApiException.badRequest("MEMORY_SOURCE_REQUIRED", "sourceRef is required");
    }
    private MemoryView map(Record r) {
        byte[] cb = r.get("confirmed_by", byte[].class);
        return new MemoryView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)), r.get("kind", String.class),
                r.get("title", String.class), r.get("content", String.class), r.get("source_ref", String.class), r.get("status", String.class),
                Ids.fromBytes(r.get("created_by", byte[].class)), instant(r.get("created_at", LocalDateTime.class)), Ids.fromBytes(r.get("updated_by", byte[].class)),
                instant(r.get("updated_at", LocalDateTime.class)), cb == null ? null : Ids.fromBytes(cb), instant(r.get("confirmed_at", LocalDateTime.class)),
                instant(r.get("expires_at", LocalDateTime.class)));
    }
    private static LocalDateTime local(Instant v) { return v == null ? null : LocalDateTime.ofInstant(v, ZoneId.systemDefault()); }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.atZone(ZoneId.systemDefault()).toInstant(); }
}
