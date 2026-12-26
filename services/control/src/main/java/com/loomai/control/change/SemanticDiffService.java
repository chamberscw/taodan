package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.JsonPatch;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read-only semantic diff of a ChangeSet against its base; does not mutate or validate it. */
@Service
public class SemanticDiffService {
    private final ChangeSetRepository repository;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final SemanticDiffEngine engine;

    public SemanticDiffService(ChangeSetRepository repository, ArtifactRepository artifacts,
                               WorkspaceContext workspace, SemanticDiffEngine engine) {
        this.repository = repository;
        this.artifacts = artifacts;
        this.workspace = workspace;
        this.engine = engine;
    }

    public SemanticDiffView diff(UUID changeSetId) {
        ChangeSetDetail cs = repository.findDetail(workspace.tenantId(), changeSetId)
                .orElseThrow(() -> ApiException.notFound("CHANGE_SET_NOT_FOUND", "ChangeSet not found"));
        Map<UUID, JsonNode> docs = new LinkedHashMap<>();
        try {
            for (ChangeSetDetail.Operation op : cs.operations()) {
                JsonNode current = docs.computeIfAbsent(op.artifactId(), id -> artifact(id).content());
                docs.put(op.artifactId(), JsonPatch.apply(current, op.op(), op.path(), op.value()));
            }
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("DIFF_UNAPPLICABLE", e.getMessage(), null);
        }
        List<SemanticDiffView.ArtifactDiff> diffs = new ArrayList<>();
        for (Map.Entry<UUID, JsonNode> entry : docs.entrySet()) {
            ArtifactDetail before = artifact(entry.getKey());
            JsonNode after = entry.getValue();
            SemanticDiffEngine.Summary summary = engine.diff(before.kind(), before.content(), after);
            diffs.add(new SemanticDiffView.ArtifactDiff(before.id(), before.artifactKey(), before.kind(),
                    CanonicalJson.sha256(before.content()), CanonicalJson.sha256(after),
                    summary.text(), summary.changes()));
        }
        return new SemanticDiffView(cs.id(), cs.projectId(), cs.baseRevision(), List.copyOf(diffs));
    }

    private ArtifactDetail artifact(UUID id) {
        return artifacts.findDetail(workspace.tenantId(), id)
                .orElseThrow(() -> ApiException.unprocessable("ARTIFACT_NOT_FOUND", "Artifact not found", null));
    }
}
