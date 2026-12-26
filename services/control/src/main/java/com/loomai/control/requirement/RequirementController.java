package com.loomai.control.requirement;

import com.loomai.control.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
public class RequirementController {
    private final RequirementService service;
    private final RequirementAnalysisService analysis;

    public RequirementController(RequirementService service, RequirementAnalysisService analysis) {
        this.service = service;
        this.analysis = analysis;
    }

    @GetMapping("/v1/projects/{projectId}/requirements")
    public PageResponse<Requirement> list(@PathVariable UUID projectId) {
        return service.list(projectId);
    }

    @PostMapping("/v1/projects/{projectId}/requirements")
    public ResponseEntity<Requirement> create(@PathVariable UUID projectId,
                                              @Valid @RequestBody CreateRequirementRequest request) {
        Requirement requirement = service.create(projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/v1/requirements/" + requirement.id()))
                .body(requirement);
    }

    @GetMapping("/v1/requirements/{requirementId}")
    public Requirement get(@PathVariable UUID requirementId) {
        return service.get(requirementId);
    }

    @GetMapping("/v1/requirements/{requirementId}/analysis")
    public RequirementAnalysisView analysis(@PathVariable UUID requirementId) {
        return analysis.view(requirementId);
    }

    @PostMapping("/v1/requirements/{requirementId}/analysis")
    public RequirementAnalysisView analyze(@PathVariable UUID requirementId) {
        return analysis.analyze(requirementId);
    }

    @GetMapping("/v1/requirements/{requirementId}/clarifications")
    public List<Clarification> clarifications(@PathVariable UUID requirementId) {
        return analysis.clarifications(requirementId);
    }

    @PostMapping("/v1/clarifications/{clarificationId}/respond")
    public Clarification respond(@PathVariable UUID clarificationId,
                                 @RequestBody ClarificationResponseRequest request) {
        return analysis.respond(clarificationId, request);
    }
}
