package com.loomai.control.artifact;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ArtifactHistoryController {
    private final ArtifactHistoryService service;
    public ArtifactHistoryController(ArtifactHistoryService service) { this.service = service; }

    @GetMapping("/v1/artifacts/{artifactId}/revisions")
    public ArtifactHistoryView history(@PathVariable UUID artifactId) { return service.history(artifactId); }
}
