package com.loomai.control.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.engine.EngineAdapterService;
import com.loomai.control.lowcode.ProcessDesignValidator;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FR-04-01 layered deterministic validation for a candidate ChangeSet.
 * G0 structure, G1 references, G2 business semantics, G3 permissions/security,
 * G4 execution tests (through ProcessSimulationService). No model is called.
 */
@Service
public class LayeredValidationService {
    public record GateFinding(String gate, String code, String severity, String path, String message,
                              JsonNode details) {}
    public record Report(boolean valid, String status, Map<String, String> gates, List<GateFinding> findings) {}

    private final EngineAdapterService engine;
    private final ProcessDesignValidator processDesignValidator;
    private final ProcessSimulationService simulator;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;
    private final DSLContext db;

    public LayeredValidationService(EngineAdapterService engine, ProcessDesignValidator processDesignValidator,
                                    ProcessSimulationService simulator, ArtifactRepository artifacts,
                                    WorkspaceContext workspace, ObjectMapper json, DSLContext db) {
        this.engine = engine; this.processDesignValidator = processDesignValidator; this.simulator = simulator;
        this.artifacts = artifacts; this.workspace = workspace; this.json = json; this.db = db;
    }

    public Report evaluate(UUID projectId, Map<UUID, JsonNode> overrides) {
        List<ArtifactDetail> details = artifacts.findAll(workspace.tenantId(), projectId).stream()
                .map(s -> artifacts.findDetail(workspace.tenantId(), s.id()).orElseThrow()).toList();
        List<ArtifactDetail> docs = new ArrayList<>();
        for (ArtifactDetail d : details) {
            JsonNode content = overrides.containsKey(d.id()) ? overrides.get(d.id()) : d.content();
            docs.add(new ArtifactDetail(d.id(), d.projectId(), d.kind(), d.artifactKey(), d.revisionId(),
                    d.revisionNo(), d.digest(), content, d.createdAt()));
        }
        LinkedHashSet<GateFinding> findings = new LinkedHashSet<>();
        Map<String, Set<String>> keys = new HashMap<>();
        Set<String> fieldIds = new HashSet<>(), fieldKeys = new HashSet<>(), roles = new HashSet<>();
        for (ArtifactDetail doc : docs) {
            keys.computeIfAbsent(doc.kind(), k -> new HashSet<>()).add(doc.artifactKey());
            if ("form".equals(doc.kind())) for (JsonNode f : doc.content().path("spec").path("fields")) {
                fieldIds.add(f.path("id").asText()); fieldKeys.add(f.path("key").asText());
            }
            if ("permission".equals(doc.kind())) for (JsonNode role : doc.content().path("spec").path("roles")) roles.add(role.path("id").asText());
        }

        for (ArtifactDetail doc : docs) {
            EngineAdapterService.ValidationResult validation = engine.validate(doc.kind(), doc.content());
            for (EngineAdapterService.Finding f : validation.findings()) {
                findings.add(new GateFinding(normalizeGate(f.gate()), f.code(), "blocker", f.path(), f.message(), null));
            }
            if ("process".equals(doc.kind())) {
                var semantic = processDesignValidator.validate(doc.content(), fieldKeys);
                for (var f : semantic.findings()) {
                    findings.add(new GateFinding(normalizeGate(f.gate()), f.code(), "blocker", f.path(), f.message(), null));
                }
            }
            referenceChecks(doc, keys, fieldIds, roles, findings);
            if ("rule".equals(doc.kind())) ruleTypeChecks(doc, findings);
        }
        testCoverageWarnings(projectId, docs, findings);
        List<ProcessSimulationService.Document> simDocs = docs.stream()
                .map(d -> new ProcessSimulationService.Document(d.kind(), d.artifactKey(), d.content())).toList();
        boolean hasTest = false;
        for (ArtifactDetail doc : docs) {
            if (!"testcase".equals(doc.kind())) continue;
            hasTest = true;
            ProcessSimulationService.SimulationResult sim = simulator.simulate(doc.content(), simDocs);
            if (!"passed".equals(sim.status())) {
                JsonNode simJson = json.valueToTree(sim);
                findings.add(new GateFinding("G4", "TEST_CASE_FAILED", "blocker", "/spec/steps",
                        "test case " + sim.testCaseId() + " failed: " + sim.findings().stream()
                                .map(ProcessSimulationService.SimFinding::code).reduce((a, b) -> a + "," + b).orElse("unknown"), simJson));
            }
        }
        if (!hasTest) findings.add(new GateFinding("G4", "TEST_CASES_MISSING", "warning", "/artifacts",
                "no TestCase artifact exists; execution gate is unverified", null));

        Map<String, Integer> severity = new LinkedHashMap<>();
        List<GateFinding> list = new ArrayList<>(findings);
        for (String gate : List.of("G0", "G1", "G2", "G3", "G4")) severity.put(gate, 0);
        for (GateFinding f : list) severity.merge(f.gate(), 1, Integer::sum);
        Map<String, String> gates = new LinkedHashMap<>();
        for (String gate : List.of("G0", "G1", "G2", "G3", "G4")) {
            boolean blocked = list.stream().anyMatch(f -> gate.equals(f.gate()) && blocking(f.severity()));
            boolean warned = list.stream().anyMatch(f -> gate.equals(f.gate()) && "warning".equals(f.severity()));
            gates.put(gate, blocked ? "blocked" : warned ? "warned" : "passed");
        }
        boolean blocked = list.stream().anyMatch(f -> blocking(f.severity()));
        boolean warned = list.stream().anyMatch(f -> "warning".equals(f.severity()));
        String status = blocked ? "blocked" : warned ? "warned" : "passed";
        return new Report(!blocked, status, gates, list);
    }

    public Report invalidPatch(String message) {
        GateFinding f = new GateFinding("G0", "PATCH_INVALID", "blocker", "/operations", message, null);
        return new Report(false, "blocked", Map.of("G0", "blocked", "G1", "skipped", "G2", "skipped", "G3", "skipped", "G4", "skipped"),
                List.of(f));
    }

    private void referenceChecks(ArtifactDetail doc, Map<String, Set<String>> keys, Set<String> fieldIds,
                                 Set<String> roles, Set<GateFinding> findings) {
        JsonNode spec = doc.content().path("spec");
        if ("form".equals(doc.kind())) {
            for (JsonNode ref : spec.path("permissionPolicyRefs")) if (!keys.getOrDefault("permission", Set.of()).contains(ref.asText()))
                findings.add(new GateFinding("G1", "FORM_PERMISSION_REF_UNKNOWN", "blocker", "/spec/permissionPolicyRefs", "unknown permission policy " + ref.asText(), null));
            for (JsonNode field : spec.path("fields")) for (JsonNode validator : field.path("validators"))
                if (validator.has("ruleRef") && !keys.getOrDefault("rule", Set.of()).contains(validator.get("ruleRef").asText()))
                    findings.add(new GateFinding("G1", "FORM_RULE_REF_UNKNOWN", "blocker", "/spec/fields", "unknown ruleRef " + validator.get("ruleRef").asText(), null));
        } else if ("process".equals(doc.kind())) {
            for (JsonNode node : spec.path("nodes")) {
                if (node.has("formRef") && !node.path("formRef").asText().isBlank()
                        && !keys.getOrDefault("form", Set.of()).contains(node.path("formRef").asText()))
                    findings.add(new GateFinding("G1", "PROCESS_FORM_REF_UNKNOWN", "blocker", "/spec/nodes", "unknown formRef " + node.path("formRef").asText(), null));
            }
        } else if ("rule".equals(doc.kind())) {
            for (JsonNode input : spec.path("inputs")) if (input.has("fieldRef") && !fieldIds.contains(input.path("fieldRef").asText()))
                findings.add(new GateFinding("G1", "RULE_FIELD_REF_UNKNOWN", "blocker", "/spec/inputs", "unknown fieldRef " + input.path("fieldRef").asText(), null));
        } else if ("view".equals(doc.kind())) {
            for (String field : List.of("columns", "filters", "sort")) for (JsonNode item : spec.path(field))
                if (item.has("fieldRef") && !fieldIds.contains(item.path("fieldRef").asText()))
                    findings.add(new GateFinding("G1", "VIEW_FIELD_REF_UNKNOWN", "blocker", "/spec/" + field, "unknown fieldRef " + item.path("fieldRef").asText(), null));
            for (JsonNode binding : spec.path("roleBindings")) if (!roles.contains(binding.path("roleId").asText()))
                findings.add(new GateFinding("G3", "VIEW_ROLE_UNKNOWN", "blocker", "/spec/roleBindings", "view role is not in any PermissionPolicy: " + binding.path("roleId").asText(), null));
        } else if ("permission".equals(doc.kind())) {
            for (JsonNode grant : spec.path("grants")) {
                if (!roles.contains(grant.path("roleId").asText())) findings.add(new GateFinding("G1", "GRANT_ROLE_UNKNOWN", "blocker", "/spec/grants", "grant role unknown: " + grant.path("roleId").asText(), null));
                for (JsonNode rule : grant.path("fieldRules")) if (!fieldIds.contains(rule.path("fieldRef").asText()))
                    findings.add(new GateFinding("G1", "GRANT_FIELD_REF_UNKNOWN", "blocker", "/spec/grants", "grant field unknown: " + rule.path("fieldRef").asText(), null));
            }
        } else if ("testcase".equals(doc.kind())) {
            for (JsonNode step : spec.path("steps")) if (step.has("formRef") && !keys.getOrDefault("form", Set.of()).contains(step.path("formRef").asText()))
                findings.add(new GateFinding("G1", "TEST_FORM_REF_UNKNOWN", "blocker", "/spec/steps", "test formRef unknown: " + step.path("formRef").asText(), null));
        }
    }

    private void ruleTypeChecks(ArtifactDetail doc, Set<GateFinding> findings) {
        Map<String, String> types = new HashMap<>();
        for (JsonNode input : doc.content().path("spec").path("inputs")) types.put(input.path("key").asText(), input.path("type").asText());
        for (JsonNode row : doc.content().path("spec").path("rows")) for (JsonNode condition : row.path("conditions")) {
            String type = types.get(condition.path("input").asText());
            String op = condition.path("op").asText();
            JsonNode value = condition.get("value");
            if (type == null) findings.add(new GateFinding("G2", "RULE_CONDITION_INPUT_UNKNOWN", "blocker", "/spec/rows", "condition input unknown: " + condition.path("input").asText(), null));
            if (Set.of("gt", "gte", "lt", "lte").contains(op) && (value == null || !numeric(value))) findings.add(new GateFinding("G2", "RULE_TYPE_MISMATCH", "blocker", "/spec/rows", "ordering operator needs a numeric value for " + condition.path("input").asText(), null));
            if (Set.of("number", "currency").contains(type) && value != null && !value.isNumber() && !numeric(value))
                findings.add(new GateFinding("G2", "RULE_TYPE_MISMATCH", "blocker", "/spec/rows", "numeric input compared with non-numeric value: " + condition.path("input").asText(), null));
        }
    }

    private boolean numeric(JsonNode value) {
        try { new java.math.BigDecimal(value.asText()); return true; } catch (RuntimeException e) { return false; }
    }

    private void testCoverageWarnings(UUID projectId, List<ArtifactDetail> docs, Set<GateFinding> findings) {
        Record r = db.fetchOne("select content from control.app_spec where tenant_id = ? and project_id = ? and status = 'confirmed' "
                + "order by version_no desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(projectId));
        if (r == null) return;
        Set<String> covered = new HashSet<>();
        for (ArtifactDetail d : docs) if ("testcase".equals(d.kind())) for (JsonNode ref : d.content().path("spec").path("requirementRefs")) covered.add(ref.asText());
        try {
            JsonNode appSpec = json.readTree(r.get("content", String.class));
            for (JsonNode acceptance : appSpec.path("spec").path("acceptance")) {
                if ("P0".equals(acceptance.path("priority").asText()) && !covered.contains(acceptance.path("requirementRef").asText()))
                    findings.add(new GateFinding("G2", "TEST_P0_COVERAGE_MISSING", "warning", "/spec/acceptance",
                            "P0 requirement has no TestCase reference: " + acceptance.path("requirementRef").asText(), null));
            }
        } catch (Exception ignored) { /* corrupted AppSpec is outside this gate */ }
    }

    private boolean blocking(String severity) { return "blocker".equals(severity) || "error".equals(severity); }
    private String normalizeGate(String gate) { return gate == null || gate.isBlank() ? "G0" : gate; }
}
