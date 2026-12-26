package com.loomai.control.artifact;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.change.SemanticDiffEngine;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** FR-03-07: immutable revision history, origin/actor/time, semantic summary per revision. */
@Service
public class ArtifactHistoryService {
    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final SemanticDiffEngine diff;

    public ArtifactHistoryService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, SemanticDiffEngine diff) {
        this.db = db; this.json = json; this.workspace = workspace; this.diff = diff;
    }

    public ArtifactHistoryView history(UUID artifactId) {
        Record artifact = db.fetchOne("select id, artifact_key, kind, current_revision_id from control.artifact "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(artifactId));
        if (artifact == null) throw com.loomai.control.common.ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found");
        List<Record> rows = db.fetch("""
                select ar.id as revision_id, ar.revision_no, ar.digest, ar.origin, ar.source_change_set_id,
                       ar.created_by, ar.created_at, ar.content
                from control.artifact_revision ar where ar.tenant_id = ? and ar.artifact_id = ?
                order by ar.revision_no desc
                """, Ids.binary(workspace.tenantId()), Ids.binary(artifactId));
        byte[] current = artifact.get("current_revision_id", byte[].class);
        String kind = artifact.get("kind", String.class);
        // iterate oldest -> newest to calculate a semantic summary from the previous revision
        List<Record> oldestFirst = new ArrayList<>(rows);
        java.util.Collections.reverse(oldestFirst);
        List<ArtifactHistoryView.RevisionView> revisions = new ArrayList<>();
        JsonNode previous = null;
        for (Record row : oldestFirst) {
            JsonNode content = parse(row.get("content", String.class));
            SemanticDiffEngine.Summary summary = previous == null
                    ? new SemanticDiffEngine.Summary(List.of(), "initial revision")
                    : diff.diff(kind, previous, content);
            previous = content;
            byte[] revisionId = row.get("revision_id", byte[].class);
            byte[] source = row.get("source_change_set_id", byte[].class);
            revisions.add(new ArtifactHistoryView.RevisionView(row.get("revision_no", Integer.class),
                    Ids.fromBytes(revisionId), row.get("digest", String.class), row.get("origin", String.class),
                    source == null ? null : Ids.fromBytes(source), Ids.fromBytes(row.get("created_by", byte[].class)),
                    instant(row.get("created_at", LocalDateTime.class)), summary.text(), summary.changes().size(),
                    current != null && java.util.Arrays.equals(current, revisionId)));
        }
        java.util.Collections.reverse(revisions);
        return new ArtifactHistoryView(artifactId, artifact.get("artifact_key", String.class), kind,
                revisions.isEmpty() ? 0 : revisions.get(0).revisionNo(), revisions);
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
