package com.loomai.control.lowcode;

import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Service
public class LowcodeProjectionService {
    public record ProjectionView(UUID revisionId, UUID artifactId, String artifactKey, int revisionNo, String kind,
                                 String digest, String status, Instant builtAt) {}
    public record RebuildResult(int inspected, int projected) {}

    private final DSLContext db;
    private final LowcodeProjector projector;
    private final WorkspaceContext workspace;
    public LowcodeProjectionService(DSLContext db, LowcodeProjector projector, WorkspaceContext workspace) {
        this.db = db; this.projector = projector; this.workspace = workspace;
    }

    public List<ProjectionView> list(UUID projectId) {
        return db.fetch("select revision_id, artifact_id, artifact_key, artifact_revision_no, kind, digest, status, built_at "
                + "from lowcode.lc_projection where tenant_id = ? and project_id = ? order by kind, artifact_key", Ids.binary(workspace.tenantId()), Ids.binary(projectId))
                .map(r -> new ProjectionView(Ids.fromBytes(r.get("revision_id", byte[].class)), Ids.fromBytes(r.get("artifact_id", byte[].class)),
                        r.get("artifact_key", String.class), r.get("artifact_revision_no", Integer.class), r.get("kind", String.class),
                        r.get("digest", String.class), r.get("status", String.class),
                        r.get("built_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
    }

    /** Rebuild only current artifact revisions; useful for existing data and after projector upgrades. */
    public RebuildResult rebuild(UUID projectId) {
        List<UUID> revisions = db.fetch("select a.current_revision_id from control.artifact a where a.tenant_id = ? and a.project_id = ? "
                        + "and a.current_revision_id is not null order by a.kind, a.artifact_key",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId))
                .map(r -> Ids.fromBytes(r.get("current_revision_id", byte[].class)));
        int projected = 0;
        for (UUID revision : revisions) if (projector.projectRevision(workspace.tenantId(), revision)) projected++;
        return new RebuildResult(revisions.size(), projected);
    }
}
