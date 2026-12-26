package com.loomai.control.collaboration;

import com.loomai.control.access.AccessDecision;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** FR-03-06: locking is enforced as a G3 validation finding and also at ChangeSet create/apply. */
@Service
public class ElementLockService {
    public record LockView(UUID id, UUID projectId, UUID artifactId, String elementPath, String reason,
                           String status, UUID lockedBy, Instant lockedAt, UUID releasedBy, Instant releasedAt) {}
    public record CreateRequest(UUID artifactId, String path, String reason) {}
    public record OperationTarget(UUID artifactId, String path) {}

    private final DSLContext db;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final AccessService access;
    private final AuditTrailService audit;

    public ElementLockService(DSLContext db, ArtifactRepository artifacts, WorkspaceContext workspace,
                              AccessService access, AuditTrailService audit) {
        this.db = db; this.artifacts = artifacts; this.workspace = workspace; this.access = access; this.audit = audit;
    }

    public List<LockView> list(UUID projectId) {
        return db.fetch("""
                select id, project_id, artifact_id, element_path, reason, status, locked_by, locked_at, released_by, released_at
                from control.element_lock where tenant_id = ? and project_id = ? and status = 'active'
                order by locked_at desc, id desc
                """, Ids.binary(workspace.tenantId()), Ids.binary(projectId)).map(this::map);
    }

    @Transactional
    public LockView create(UUID projectId, CreateRequest request) {
        requireEdit(projectId);
        if (request == null || request.artifactId() == null) throw ApiException.badRequest("ARTIFACT_ID_REQUIRED", "artifactId is required");
        ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), request.artifactId())
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found"));
        if (!artifact.projectId().equals(projectId)) throw ApiException.unprocessable("ARTIFACT_PROJECT_MISMATCH", "artifact is outside project", null);
        String path = normalize(request.path());
        Record existing = db.fetchOne("select id from control.element_lock where tenant_id = ? and artifact_id = ? and element_path = ? and status = 'active' limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(request.artifactId()), path);
        if (existing != null) throw ApiException.conflict("LOCK_EXISTS", "element is already locked", Map.of("lockId", Ids.fromBytes(existing.get("id", byte[].class))));
        UUID id = Ids.uuidv7();
        db.execute("insert into control.element_lock (id, tenant_id, project_id, artifact_id, element_path, reason, status, locked_by, locked_at) "
                        + "values (?, ?, ?, ?, ?, ?, 'active', ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(request.artifactId()),
                path, request.reason(), Ids.binary(workspace.actorId()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "element_lock.created", "elementLock",
                id.toString(), null, Map.of("artifactId", request.artifactId().toString(), "path", path, "reason", request.reason() == null ? "" : request.reason()));
        return get(id);
    }

    @Transactional
    public LockView release(UUID lockId) {
        LockView lock = get(lockId);
        requireEdit(lock.projectId());
        if (!"active".equals(lock.status())) return lock;
        db.execute("update control.element_lock set status = 'released', released_by = ?, released_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(lockId));
        audit.record(lock.projectId(), "user", workspace.actorId().toString(), null, "element_lock.released", "elementLock",
                lockId.toString(), null, Map.of("artifactId", lock.artifactId().toString(), "path", lock.elementPath()));
        return get(lockId);
    }

    public List<LockView> conflicts(UUID projectId, List<OperationTarget> operations) {
        List<LockView> result = new ArrayList<>();
        for (LockView lock : list(projectId)) {
            for (OperationTarget op : operations) {
                if (lock.artifactId().equals(op.artifactId()) && overlap(lock.elementPath(), normalize(op.path()))) {
                    if (!result.contains(lock)) result.add(lock);
                }
            }
        }
        return result;
    }

    private boolean overlap(String lock, String op) {
        if ("/".equals(lock) || "/".equals(op)) return true;
        return lock.equals(op) || lock.startsWith(op + "/") || op.startsWith(lock + "/");
    }

    private LockView get(UUID lockId) {
        Record r = db.fetchOne("select id, project_id, artifact_id, element_path, reason, status, locked_by, locked_at, released_by, released_at "
                + "from control.element_lock where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(lockId));
        if (r == null) throw ApiException.notFound("LOCK_NOT_FOUND", "Element lock not found");
        return map(r);
    }

    private void requireEdit(UUID projectId) {
        AccessDecision decision = access.decide(workspace.tenantId(), workspace.actorId(), projectId, "artifact.edit", null);
        if (!decision.allowed()) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }

    private String normalize(String path) {
        if (path == null || path.isBlank()) return "/";
        if (!path.startsWith("/")) throw ApiException.unprocessable("INVALID_POINTER", "lock path must be a JSON Pointer", null);
        return path;
    }

    private LockView map(Record r) {
        byte[] released = r.get("released_by", byte[].class);
        return new LockView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                Ids.fromBytes(r.get("artifact_id", byte[].class)), r.get("element_path", String.class), r.get("reason", String.class),
                r.get("status", String.class), Ids.fromBytes(r.get("locked_by", byte[].class)), instant(r.get("locked_at", LocalDateTime.class)),
                released == null ? null : Ids.fromBytes(released), instant(r.get("released_at", LocalDateTime.class)));
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
