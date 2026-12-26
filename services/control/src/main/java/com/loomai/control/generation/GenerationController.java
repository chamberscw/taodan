package com.loomai.control.generation;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
public class GenerationController {
    private final GenerationPlanService service;

    public GenerationController(GenerationPlanService service) {
        this.service = service;
    }

    @PostMapping("/v1/app-specs/{appSpecId}/generation-plans")
    public ResponseEntity<GenerationPlan> create(@PathVariable UUID appSpecId) {
        GenerationPlan plan = service.create(appSpecId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/v1/generation-plans/" + plan.id())).body(plan);
    }

    @GetMapping("/v1/app-specs/{appSpecId}/generation-plans")
    public List<GenerationPlan> bySpec(@PathVariable UUID appSpecId) {
        return service.listByAppSpec(appSpecId);
    }

    @GetMapping("/v1/projects/{projectId}/generation-plans")
    public List<GenerationPlan> byProject(@PathVariable UUID projectId) {
        return service.listByProject(projectId);
    }

    @GetMapping("/v1/generation-plans/{planId}")
    public GenerationPlan get(@PathVariable UUID planId) {
        return service.get(planId);
    }

    @PostMapping("/v1/generation-plans/{planId}/run")
    public GenerationPlan run(@PathVariable UUID planId) {
        return service.run(planId);
    }

    @PostMapping("/v1/generation-plans/{planId}/cancel")
    public GenerationPlan cancel(@PathVariable UUID planId) {
        return service.cancel(planId);
    }

    @GetMapping("/v1/generation-plans/{planId}/coverage")
    public CoverageView coverage(@PathVariable UUID planId) {
        return service.coverage(planId);
    }
}
