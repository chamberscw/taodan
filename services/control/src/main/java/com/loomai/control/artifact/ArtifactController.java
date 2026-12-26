package com.loomai.control.artifact;

import com.loomai.control.common.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ArtifactController {
    private final ArtifactService service;

    public ArtifactController(ArtifactService service) {
        this.service = service;
    }

    @GetMapping("/v1/projects/{projectId}/artifacts")
    public PageResponse<ArtifactSummary> list(@PathVariable UUID projectId) {
        return service.list(projectId);
    }

    @GetMapping("/v1/artifacts/{artifactId}")
    public ArtifactDetail get(@PathVariable UUID artifactId) {
        return service.get(artifactId);
    }

    @GetMapping("/v1/artifacts/{artifactId}/revisions/{revisionNo}")
    public ArtifactDetail revision(@PathVariable UUID artifactId, @PathVariable int revisionNo) {
        return service.getRevision(artifactId, revisionNo);
    }
}
