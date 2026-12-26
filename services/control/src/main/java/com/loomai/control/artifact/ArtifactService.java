package com.loomai.control.artifact;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.PageResponse;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class ArtifactService {
    private final ArtifactRepository repository;
    private final ProjectService projects;
    private final WorkspaceContext workspace;

    public ArtifactService(ArtifactRepository repository, ProjectService projects, WorkspaceContext workspace) {
        this.repository = repository;
        this.projects = projects;
        this.workspace = workspace;
    }

    public PageResponse<ArtifactSummary> list(UUID projectId) {
        projects.get(projectId);
        return PageResponse.of(repository.findAll(workspace.tenantId(), projectId));
    }

    public ArtifactDetail get(UUID artifactId) {
        return repository.findDetail(workspace.tenantId(), artifactId)
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found"));
    }

    public ArtifactDetail getRevision(UUID artifactId, int revisionNo) {
        return repository.findRevision(workspace.tenantId(), artifactId, revisionNo)
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_REVISION_NOT_FOUND", "Artifact revision not found"));
    }
}
