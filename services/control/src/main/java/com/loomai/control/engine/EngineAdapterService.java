package com.loomai.control.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.lowcode.FormDesignValidator;
import com.loomai.control.lowcode.FormEvaluationRequest;
import com.loomai.control.lowcode.FormEvaluationResult;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.lowcode.PermissionCheckRequest;
import com.loomai.control.lowcode.PermissionEvaluationResult;
import com.loomai.control.lowcode.PermissionEvaluator;
import com.loomai.control.lowcode.ProcessGraphValidator;
import com.loomai.control.lowcode.RuleEvaluationRequest;
import com.loomai.control.lowcode.RuleEvaluationResult;
import com.loomai.control.lowcode.RuleSetEvaluator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Engine Adapter v0. Deterministic: no model calls, no clock-dependent output.
 * Validation and compile accept candidate DocumentBody JSON; simulation reads a
 * current artifact revision and delegates to the same runtime evaluators.
 */
@Service
public class EngineAdapterService {
    public record Finding(String gate, String code, String path, String message) {}
    public record ValidationResult(String engine, String engineVersion, boolean valid, String sourceDigest,
                                   List<Finding> findings, String traceId) {}
    public record CompileResult(String engine, String engineVersion, String sourceDigest, String bundleDigest,
                                JsonNode bundle, String traceId) {}
    public record SimulationRequest(UUID artifactId, JsonNode input) {}
    public record SimulationResult(String engine, UUID artifactId, String artifactDigest, boolean dryRun,
                                   JsonNode result, String traceId) {}

    private final EngineCapabilityRegistry registry;
    private final ObjectMapper json;
    private final FormDesignValidator formDesignValidator;
    private final ProcessGraphValidator processGraphValidator;
    private final FormRuntimeService forms;
    private final RuleSetEvaluator rules;
    private final PermissionEvaluator permissions;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;

    public EngineAdapterService(EngineCapabilityRegistry registry, ObjectMapper json,
                                FormDesignValidator formDesignValidator, ProcessGraphValidator processGraphValidator,
                                FormRuntimeService forms, RuleSetEvaluator rules, PermissionEvaluator permissions,
                                ArtifactRepository artifacts, WorkspaceContext workspace) {
        this.registry = registry;
        this.json = json;
        this.formDesignValidator = formDesignValidator;
        this.processGraphValidator = processGraphValidator;
        this.forms = forms;
        this.rules = rules;
        this.permissions = permissions;
        this.artifacts = artifacts;
        this.workspace = workspace;
    }

    public ValidationResult validate(String engineName, JsonNode content) {
        EngineCapabilityRegistry.Capability capability = registry.require(engineName);
        registry.requireOperation(capability, "validate");
        List<Finding> findings = switch (capability.engine()) {
            case "form" -> mapForms(formDesignValidator.validate(content));
            case "process" -> mapProcess(processGraphValidator.validate(content));
            case "rule" -> validateRule(content);
            case "view" -> validateView(content);
            case "permission" -> validatePermission(content);
            case "testcase" -> validateTestCase(content);
            default -> List.of();
        };
        return new ValidationResult(capability.engine(), capability.engineVersion(), findings.isEmpty(),
                CanonicalJson.sha256(content), findings, traceId());
    }

    public CompileResult compile(String engineName, JsonNode content) {
        EngineCapabilityRegistry.Capability capability = registry.require(engineName);
        registry.requireOperation(capability, "compile");
        ValidationResult validation = validate(capability.engine(), content);
        if (!validation.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ENGINE_VALIDATION_FAILED",
                    "Engine compile requires a valid IR document", false,
                    Map.of("engine", capability.engine(), "findings", validation.findings(), "traceId", traceId()));
        }
        JsonNode spec = content.path("spec");
        ObjectNode bundle = json.createObjectNode();
        bundle.put("format", "loom-engine-bundle/v0");
        bundle.put("engine", capability.engine());
        bundle.put("engineVersion", capability.engineVersion());
        bundle.put("sourceDigest", validation.sourceDigest());
        ObjectNode compiled = bundle.putObject("compiled");
        switch (capability.engine()) {
            case "form" -> compileForm(spec, compiled);
            case "rule" -> compileRule(spec, compiled);
            case "process" -> compileProcess(spec, compiled);
            case "view" -> compileView(spec, compiled);
            case "permission" -> compilePermission(spec, compiled);
            case "testcase" -> compileTestCase(spec, compiled);
            default -> { }
        }
        String digest = CanonicalJson.sha256(bundle);
        return new CompileResult(capability.engine(), capability.engineVersion(), validation.sourceDigest(), digest,
                bundle, traceId());
    }

    public SimulationResult simulate(String engineName, SimulationRequest request) {
        EngineCapabilityRegistry.Capability capability = registry.require(engineName);
        registry.requireOperation(capability, "simulate");
        if (request == null || request.artifactId() == null) {
            throw ApiException.badRequest("ARTIFACT_ID_REQUIRED", "simulate needs artifactId");
        }
        ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), request.artifactId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ARTIFACT_NOT_FOUND", "Artifact not found",
                        false, Map.of("artifactId", request.artifactId(), "traceId", traceId())));
        if (!capability.artifactKind().equals(artifact.kind())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ENGINE_KIND_MISMATCH",
                    "Artifact kind does not match adapter", false,
                    Map.of("engine", capability.engine(), "artifactKind", artifact.kind(), "traceId", traceId()));
        }
        ValidationResult validation = validate(capability.engine(), artifact.content());
        if (!validation.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ENGINE_VALIDATION_FAILED",
                    "Simulation requires a valid IR document", false,
                    Map.of("engine", capability.engine(), "findings", validation.findings(), "traceId", traceId()));
        }
        JsonNode input = request.input() == null ? json.createObjectNode() : request.input();
        JsonNode result = switch (capability.engine()) {
            case "form" -> simulateForm(artifact.id(), input);
            case "rule" -> simulateRule(artifact.content(), input);
            case "permission" -> simulatePermission(artifact.content(), input);
            default -> throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ENGINE_OPERATION_UNSUPPORTED",
                    "simulate is not declared for " + capability.engine(), false,
                    Map.of("engine", capability.engine(), "operation", "simulate", "traceId", traceId()));
        };
        return new SimulationResult(capability.engine(), artifact.id(), CanonicalJson.sha256(artifact.content()),
                true, result, traceId());
    }

    private JsonNode simulateForm(UUID artifactId, JsonNode input) {
        try {
            FormEvaluationRequest req = input.isObject()
                    ? json.treeToValue(input, FormEvaluationRequest.class)
                    : new FormEvaluationRequest(Map.of(), Map.of(), null);
            FormEvaluationResult result = forms.evaluate(artifactId, req);
            return json.valueToTree(result);
        } catch (JsonProcessingException e) {
            throw malformedSimulation(e);
        }
    }

    private JsonNode simulateRule(JsonNode content, JsonNode input) {
        try {
            Map<String, Object> inputs = input.path("inputs").isObject()
                    ? json.convertValue(input.path("inputs"), Map.class) : Map.of();
            RuleEvaluationResult result = rules.evaluate(content, inputs);
            return json.valueToTree(result);
        } catch (IllegalArgumentException e) {
            throw ApiException.unprocessable("ENGINE_SIMULATION_INVALID", e.getMessage(), Map.of("traceId", traceId()));
        }
    }

    private JsonNode simulatePermission(JsonNode content, JsonNode input) {
        try {
            PermissionCheckRequest request = json.treeToValue(input, PermissionCheckRequest.class);
            PermissionEvaluationResult result = permissions.evaluate(content, request);
            return json.valueToTree(result);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw ApiException.badRequest("ENGINE_SIMULATION_INVALID", "permission simulation input is invalid");
        }
    }

    private List<Finding> mapForms(FormDesignValidator.Result result) {
        return result.findings().stream().map(f -> new Finding(f.gate(), f.code(), f.path(), f.message())).toList();
    }

    private List<Finding> mapProcess(ProcessGraphValidator.Result result) {
        return result.findings().stream().map(f -> new Finding(f.gate(), f.code(), f.path(), f.message())).toList();
    }

    private List<Finding> validateRule(JsonNode content) {
        List<Finding> findings = kind(content, "RuleSet");
        JsonNode spec = spec(content);
        if (spec == null) return add(findings, "G0", "RULE_SPEC_MISSING", "/spec", "RuleSet.spec is required");
        if (!Set.of("unique", "first", "collect").contains(spec.path("hitPolicy").asText())) {
            findings.add(new Finding("G0", "RULE_HIT_POLICY_INVALID", "/spec/hitPolicy", "hitPolicy must be unique / first / collect"));
        }
        if (!nonEmptyArray(spec.get("inputs"))) findings.add(new Finding("G0", "RULE_INPUTS_REQUIRED", "/spec/inputs", "at least one input is required"));
        if (!nonEmptyArray(spec.get("outputs"))) findings.add(new Finding("G0", "RULE_OUTPUTS_REQUIRED", "/spec/outputs", "at least one output is required"));
        if (!nonEmptyArray(spec.get("rows"))) findings.add(new Finding("G0", "RULE_ROWS_REQUIRED", "/spec/rows", "at least one row is required"));
        Set<String> ids = new HashSet<>();
        int i = 0;
        for (JsonNode row : spec.path("rows")) {
            String id = row.path("id").asText("");
            if (id.isBlank()) findings.add(new Finding("G0", "RULE_ROW_ID_REQUIRED", "/spec/rows/" + i + "/id", "row id is required"));
            else if (!ids.add(id)) findings.add(new Finding("G0", "RULE_ROW_ID_DUPLICATE", "/spec/rows/" + i + "/id", "duplicate row id " + id));
            if (!row.path("outcomes").isObject()) findings.add(new Finding("G0", "RULE_OUTCOMES_REQUIRED", "/spec/rows/" + i + "/outcomes", "outcomes must be an object"));
            i++;
        }
        return findings;
    }

    private List<Finding> validateView(JsonNode content) {
        List<Finding> findings = kind(content, "ViewDef");
        JsonNode spec = spec(content);
        if (spec == null) return add(findings, "G0", "VIEW_SPEC_MISSING", "/spec", "ViewDef.spec is required");
        if (!nonEmptyArray(spec.get("columns"))) findings.add(new Finding("G0", "VIEW_COLUMNS_REQUIRED", "/spec/columns", "at least one column is required"));
        if (spec.path("dataSource").path("entityId").asText("").isBlank()) findings.add(new Finding("G0", "VIEW_DATASOURCE_REQUIRED", "/spec/dataSource/entityId", "dataSource.entityId is required"));
        if (spec.path("title").asText("").isBlank()) findings.add(new Finding("G0", "VIEW_TITLE_REQUIRED", "/spec/title", "view title is required"));
        return findings;
    }

    private List<Finding> validatePermission(JsonNode content) {
        List<Finding> findings = kind(content, "PermissionPolicy");
        JsonNode spec = spec(content);
        if (spec == null) return add(findings, "G0", "PERMISSION_SPEC_MISSING", "/spec", "PermissionPolicy.spec is required");
        if (!nonEmptyArray(spec.get("roles"))) findings.add(new Finding("G0", "PERMISSION_ROLES_REQUIRED", "/spec/roles", "at least one application role is required"));
        if (!nonEmptyArray(spec.get("grants"))) findings.add(new Finding("G0", "PERMISSION_GRANTS_REQUIRED", "/spec/grants", "at least one grant is required"));
        int i = 0;
        for (JsonNode grant : spec.path("grants")) {
            if (!nonEmptyArray(grant.get("actions"))) findings.add(new Finding("G0", "PERMISSION_ACTIONS_REQUIRED", "/spec/grants/" + i + "/actions", "grant actions are required"));
            i++;
        }
        return findings;
    }

    private List<Finding> validateTestCase(JsonNode content) {
        List<Finding> findings = kind(content, "TestCase");
        JsonNode spec = spec(content);
        if (spec == null) return add(findings, "G0", "TEST_SPEC_MISSING", "/spec", "TestCase.spec is required");
        for (String field : List.of("id", "name", "kind", "requirementRefs", "identity", "input", "steps", "expect")) {
            if (spec.get(field) == null) findings.add(new Finding("G0", "TEST_FIELD_REQUIRED", "/spec/" + field, field + " is required"));
        }
        if (!nonEmptyArray(spec.get("steps"))) findings.add(new Finding("G0", "TEST_STEPS_REQUIRED", "/spec/steps", "at least one step is required"));
        return findings;
    }

    private List<Finding> kind(JsonNode content, String expected) {
        List<Finding> findings = new ArrayList<>();
        if (content == null || content.path("kind").asText("").isBlank()) {
            findings.add(new Finding("G0", "IR_KIND_REQUIRED", "/kind", "kind is required"));
        } else if (!expected.equals(content.get("kind").asText())) {
            findings.add(new Finding("G0", "IR_KIND_MISMATCH", "/kind", "expected kind " + expected));
        }
        if (!"loom.dev/v1".equals(content == null ? null : content.path("apiVersion").asText(null))) {
            findings.add(new Finding("G0", "IR_APIVERSION_INVALID", "/apiVersion", "apiVersion must be loom.dev/v1"));
        }
        return findings;
    }

    private JsonNode spec(JsonNode content) {
        return content == null ? null : content.get("spec");
    }

    private boolean nonEmptyArray(JsonNode node) { return node != null && node.isArray() && !node.isEmpty(); }

    private List<Finding> add(List<Finding> findings, String gate, String code, String path, String message) {
        findings.add(new Finding(gate, code, path, message));
        return findings;
    }

    private void compileForm(JsonNode spec, ObjectNode compiled) {
        ArrayNode fields = compiled.putArray("fields");
        for (JsonNode field : spec.path("fields")) {
            ObjectNode f = fields.addObject();
            f.put("id", field.path("id").asText());
            f.put("key", field.path("key").asText());
            f.put("type", field.path("type").asText());
            f.put("required", field.path("required").asBoolean(false));
        }
        compiled.set("actions", spec.path("actions").deepCopy());
        compiled.set("layout", spec.path("layout").deepCopy());
    }

    private void compileRule(JsonNode spec, ObjectNode compiled) {
        compiled.put("hitPolicy", spec.path("hitPolicy").asText());
        compiled.set("inputs", spec.path("inputs").deepCopy());
        compiled.set("outputs", spec.path("outputs").deepCopy());
        compiled.set("rows", spec.path("rows").deepCopy());
    }

    private void compileProcess(JsonNode spec, ObjectNode compiled) {
        ArrayNode nodes = compiled.putArray("nodes");
        for (JsonNode node : spec.path("nodes")) {
            ObjectNode n = nodes.addObject();
            n.put("id", node.path("id").asText());
            n.put("type", node.path("type").asText());
        }
        ArrayNode flows = compiled.putArray("flows");
        for (JsonNode flow : spec.path("flows")) {
            ObjectNode f = flows.addObject();
            f.put("id", flow.path("id").asText());
            f.put("from", flow.path("from").asText());
            f.put("to", flow.path("to").asText());
            if (flow.has("condition")) f.set("condition", flow.get("condition").deepCopy());
        }
        if (spec.has("timers")) compiled.set("timers", spec.get("timers").deepCopy());
    }

    private void compileView(JsonNode spec, ObjectNode compiled) {
        compiled.put("kind", spec.path("kind").asText());
        compiled.set("dataSource", spec.path("dataSource").deepCopy());
        compiled.set("columns", spec.path("columns").deepCopy());
        if (spec.has("filters")) compiled.set("filters", spec.get("filters").deepCopy());
        if (spec.has("sort")) compiled.set("sort", spec.get("sort").deepCopy());
    }

    private void compilePermission(JsonNode spec, ObjectNode compiled) {
        compiled.set("roles", spec.path("roles").deepCopy());
        compiled.set("grants", spec.path("grants").deepCopy());
    }

    private void compileTestCase(JsonNode spec, ObjectNode compiled) {
        compiled.put("id", spec.path("id").asText());
        compiled.set("requirementRefs", spec.path("requirementRefs").deepCopy());
        compiled.set("steps", spec.path("steps").deepCopy());
        compiled.set("expect", spec.path("expect").deepCopy());
    }

    private ApiException malformedSimulation(Exception e) {
        return ApiException.unprocessable("ENGINE_SIMULATION_INVALID", "simulation input is invalid",
                Map.of("traceId", traceId()));
    }

    private String traceId() { return EngineCapabilityRegistry.traceId(); }
}
