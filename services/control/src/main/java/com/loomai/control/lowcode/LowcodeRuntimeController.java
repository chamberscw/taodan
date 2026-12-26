package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Design-time low-code runtime previews. These endpoints read the accepted
 * current artifact revision and never mutate it.
 */
@RestController
public class LowcodeRuntimeController {
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final FormRuntimeService forms;
    private final RuleSetEvaluator rules;
    private final ProcessGraphValidator processes;
    private final PermissionEvaluator permissions;
    private final FormDesignValidator formDesignValidator;
    private final ProcessDesignValidator processDesignValidator;

    public LowcodeRuntimeController(ArtifactRepository artifacts, WorkspaceContext workspace,
                                    FormRuntimeService forms, RuleSetEvaluator rules,
                                    ProcessGraphValidator processes, PermissionEvaluator permissions,
                                    FormDesignValidator formDesignValidator,
                                    ProcessDesignValidator processDesignValidator) {
        this.artifacts = artifacts;
        this.workspace = workspace;
        this.forms = forms;
        this.rules = rules;
        this.processes = processes;
        this.permissions = permissions;
        this.formDesignValidator = formDesignValidator;
        this.processDesignValidator = processDesignValidator;
    }

    @PostMapping("/v1/lowcode/forms/{artifactId}/evaluate")
    public FormEvaluationResult evaluateForm(@PathVariable UUID artifactId,
                                             @RequestBody(required = false) FormEvaluationRequest request) {
        return guard(() -> forms.evaluate(artifactId,
                request == null ? new FormEvaluationRequest(null, null, null) : request));
    }

    @PostMapping("/v1/lowcode/rules/{artifactId}/evaluate")
    public RuleEvaluationResult evaluateRule(@PathVariable UUID artifactId,
                                             @RequestBody(required = false) RuleEvaluationRequest request) {
        ArtifactDetail artifact = load(artifactId, "rule");
        Map<String, Object> inputs = new LinkedHashMap<>();
        for (var input : artifact.content().path("spec").path("inputs")) {
            String key = input.path("key").asText("");
            if (!key.isBlank()) inputs.put(key, null);
        }
        if (request != null && request.inputs() != null) inputs.putAll(request.inputs());
        return guard(() -> rules.evaluate(artifact.content(), inputs));
    }

    @PostMapping("/v1/lowcode/processes/{artifactId}/validate")
    public ProcessGraphValidator.Result validateProcess(@PathVariable UUID artifactId) {
        ArtifactDetail artifact = load(artifactId, "process");
        ProcessGraphValidator.Result result = processes.validate(artifact.content());
        List<ProcessGraphValidator.Finding> findings = new ArrayList<>(result.findings());

        Set<String> checked = new HashSet<>();
        JsonNode nodes = artifact.content().path("spec").get("nodes");
        if (nodes != null && nodes.isArray()) {
            for (JsonNode node : nodes) {
                String formRef = node.path("formRef").asText("");
                if (formRef.isBlank() || !checked.add(formRef)) continue;
                if (artifacts.findByKey(workspace.tenantId(), artifact.projectId(), "form", formRef).isEmpty()) {
                    findings.add(new ProcessGraphValidator.Finding("G1", "FORM_REF_NOT_FOUND",
                            "/spec/nodes", "userTask.formRef does not resolve to a FormDef: " + formRef));
                }
            }
        }
        return new ProcessGraphValidator.Result(findings.isEmpty(), findings);
    }

    @PostMapping("/v1/lowcode/permissions/{artifactId}/check")
    public PermissionEvaluationResult checkPermission(@PathVariable UUID artifactId,
                                                      @RequestBody PermissionCheckRequest request) {
        ArtifactDetail artifact = load(artifactId, "permission");
        return guard(() -> permissions.evaluate(artifact.content(), request));
    }

    private <T> T guard(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("LOWCODE_EVALUATION_ERROR", e.getMessage(), null);
        }
    }

    private ArtifactDetail load(UUID artifactId, String expectedKind) {
        ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), artifactId)
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found"));
        if (!expectedKind.equals(artifact.kind())) {
            throw ApiException.unprocessable("ARTIFACT_KIND_MISMATCH",
                    "Expected an artifact of kind " + expectedKind, Map.of("kind", artifact.kind()));
        }
        return artifact;
    }

    @PostMapping("/v1/lowcode/forms/validate")
    public FormDesignValidator.Result validateForm(@RequestBody com.fasterxml.jackson.databind.JsonNode content) {
        return formDesignValidator.validate(content);
    }

    @PostMapping("/v1/lowcode/processes/validate")
    public ProcessDesignValidator.Result validateProcessContent(@RequestParam(required = false) UUID projectId,
                                                                @RequestBody JsonNode content) {
        java.util.Set<String> fieldKeys = new java.util.HashSet<>();
        if (projectId != null) {
            // Runtime conditionContext exposes every project FormDef field under form.*, not only fields of
            // nodes that explicitly bind formRef; keep design-time G2 validation aligned with runtime.
            for (ArtifactDetail form : artifacts.findAllDetails(workspace.tenantId(), projectId)) {
                if (!"form".equals(form.kind())) continue;
                for (JsonNode field : form.content().path("spec").path("fields")) {
                    String key = field.path("key").asText("");
                    if (!key.isBlank()) fieldKeys.add(key);
                }
            }
        }
        return processDesignValidator.validate(content, fieldKeys);
    }
}
