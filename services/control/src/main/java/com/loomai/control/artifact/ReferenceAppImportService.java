package com.loomai.control.artifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.engine.EngineAdapterService;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Manual-only entry point for the hand-written IR reference apps; it never calls a model. */
@Service
public class ReferenceAppImportService {
    public record DocumentInput(String kind, String artifactKey, JsonNode content) {}
    public record ImportRequest(String appName, List<DocumentInput> documents) {}
    public record ImportResult(UUID projectId, String appName, List<ArtifactSummary> artifacts) {}
    private static final Set<String> KINDS = Set.of("form", "rule", "process", "view", "permission", "testcase");

    private final ArtifactRepository artifacts;
    private final ProjectService projects;
    private final EngineAdapterService engine;
    private final WorkspaceContext workspace;
    private final AuditTrailService audit;

    public ReferenceAppImportService(ArtifactRepository artifacts, ProjectService projects,
                                     EngineAdapterService engine, WorkspaceContext workspace,
                                     AuditTrailService audit) {
        this.artifacts = artifacts; this.projects = projects; this.engine = engine;
        this.workspace = workspace; this.audit = audit;
    }

    @Transactional
    public ImportResult importApp(UUID projectId, ImportRequest request) {
        projects.get(projectId);
        if (request == null || request.documents() == null || request.documents().isEmpty()) {
            throw ApiException.badRequest("IMPORT_DOCUMENTS_REQUIRED", "documents is required");
        }
        List<EngineAdapterService.ValidationResult> failures = new ArrayList<>();
        for (DocumentInput doc : request.documents()) {
            if (doc == null || doc.kind() == null || !KINDS.contains(doc.kind())) {
                throw ApiException.unprocessable("IMPORT_KIND_INVALID", "kind must be form/rule/process/view/permission/testcase", null);
            }
            if (doc.artifactKey() == null || doc.artifactKey().isBlank()) {
                throw ApiException.unprocessable("IMPORT_ARTIFACT_KEY_REQUIRED", "artifactKey is required", null);
            }
            var validation = engine.validate(doc.kind(), doc.content());
            if (!validation.valid()) failures.add(validation);
        }
        if (!failures.isEmpty()) throw ApiException.unprocessable("IMPORT_IR_INVALID", "one or more IR documents failed validation", Map.of("validations", failures));
        List<ArtifactSummary> created = new ArrayList<>();
        for (DocumentInput doc : request.documents()) {
            if (artifacts.findByKey(workspace.tenantId(), projectId, doc.kind(), doc.artifactKey()).isPresent()) {
                throw ApiException.conflict("ARTIFACT_KEY_EXISTS", "Artifact already exists: " + doc.artifactKey(), null);
            }
            String digest = CanonicalJson.sha256(doc.content());
            ArtifactDetail detail = artifacts.createManualArtifact(workspace.tenantId(), projectId,
                    workspace.actorId(), doc.kind(), doc.artifactKey(), doc.content(), digest);
            created.add(new ArtifactSummary(detail.id(), detail.kind(), detail.artifactKey(), detail.revisionNo(),
                    detail.digest(), detail.createdAt()));
            audit.record(projectId, "user", workspace.actorId().toString(), null, "artifact.manual_imported",
                    "artifact", detail.id().toString(), "1", Map.of("kind", detail.kind(), "artifactKey", detail.artifactKey()));
        }
        return new ImportResult(projectId, request.appName(), created);
    }
}
