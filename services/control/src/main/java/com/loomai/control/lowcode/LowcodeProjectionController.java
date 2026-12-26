package com.loomai.control.lowcode;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class LowcodeProjectionController {
    private final LowcodeProjectionService service;
    public LowcodeProjectionController(LowcodeProjectionService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/projections")
    public List<LowcodeProjectionService.ProjectionView> list(@PathVariable UUID projectId) { return service.list(projectId); }

    @PostMapping("/v1/projects/{projectId}/projections/rebuild")
    public LowcodeProjectionService.RebuildResult rebuild(@PathVariable UUID projectId) { return service.rebuild(projectId); }
}
