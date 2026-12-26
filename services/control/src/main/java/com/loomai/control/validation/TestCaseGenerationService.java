package com.loomai.control.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.appspec.AppSpec;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FR-04-02 deterministic TestCase generation from a confirmed AppSpec,
 * current form field metadata, process gateways and rules. It explores the
 * process with the existing simulator to build a real submit/approve sequence
 * and expectations, so generated cases are immediately regression-ready.
 */
@Service
public class TestCaseGenerationService {
    public record GenerateRequest(UUID appSpecId) {}
    public record GeneratedCase(UUID artifactId, UUID revisionId, String artifactKey, String testCaseId, String name,
                                String testKind, String status, int stepCount, List<String> requirementRefs) {}
    public record GenerationResult(UUID projectId, UUID appSpecId, int generated, int reused, List<GeneratedCase> cases) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ProjectService projects;
    private final ArtifactRepository artifacts;
    private final ProcessSimulationService simulation;
    private final TestSimulationService testSimulations;
    private final AuditTrailService audit;

    public TestCaseGenerationService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, ProjectService projects,
                                     ArtifactRepository artifacts, ProcessSimulationService simulation,
                                     TestSimulationService testSimulations, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.projects = projects; this.artifacts = artifacts;
        this.simulation = simulation; this.testSimulations = testSimulations; this.audit = audit;
    }

    @Transactional
    public GenerationResult generate(UUID projectId, GenerateRequest request) {
        projects.get(projectId);
        Record specRow = request != null && request.appSpecId() != null
                ? db.fetchOne("select id, version_no, content from control.app_spec where tenant_id = ? and project_id = ? and id = ? and status = 'confirmed'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(request.appSpecId()))
                : db.fetchOne("select id, version_no, content from control.app_spec where tenant_id = ? and project_id = ? and status = 'confirmed' order by version_no desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId));
        if (specRow == null) throw ApiException.conflict("APPSPEC_NOT_CONFIRMED", "No confirmed AppSpec is available for test generation", null);
        UUID appSpecId = Ids.fromBytes(specRow.get("id", byte[].class));
        int appSpecVersion = specRow.get("version_no", Integer.class);
        JsonNode appSpec = parse(specRow.get("content", String.class));
        List<ArtifactDetail> docs = artifacts.findAll(workspace.tenantId(), projectId).stream()
                .map(s -> artifacts.findDetail(workspace.tenantId(), s.id()).orElseThrow()).toList();
        List<ProcessSimulationService.Document> simDocs = docs.stream()
                .map(d -> new ProcessSimulationService.Document(d.kind(), d.artifactKey(), d.content())).toList();
        List<ArtifactDetail> processes = docs.stream().filter(d -> "process".equals(d.kind())).toList();
        if (processes.isEmpty()) throw ApiException.conflict("PROCESS_REQUIRED", "No ProcessDef exists for test generation", null);
        List<ArtifactDetail> forms = docs.stream().filter(d -> "form".equals(d.kind())).toList();
        ArtifactDetail process = processes.get(0);
        String formRef = firstFormRef(process.content());
        ArtifactDetail form = forms.stream().filter(f -> f.artifactKey().equals(formRef)).findFirst().orElse(forms.isEmpty() ? null : forms.get(0));
        if (form == null) throw ApiException.conflict("FORM_REQUIRED", "No FormDef exists for test generation", null);

        NumberChoice threshold = findThreshold(process.content());
        String amountKey = threshold == null ? firstNumericKey(form.content()) : threshold.key();
        List<InputCase> inputCases = new ArrayList<>();
        if (threshold != null) {
            BigDecimal base = threshold.value();
            inputCases.add(new InputCase("normal", "高于阈值路径", base.add(new BigDecimal("1000.00")), amountKey));
            inputCases.add(new InputCase("boundary", "阈值边界", base, amountKey));
            inputCases.add(new InputCase("exception", "低于阈值默认分支", base.max(BigDecimal.ZERO).subtract(new BigDecimal("1000.00")), amountKey));
        } else {
            inputCases.add(new InputCase("normal", "正常提交", new BigDecimal("100.00"), amountKey));
        }
        List<String> requirementRefs = requirementRefs(appSpec);
        String appSpecRef = "appspec." + appSpecId + "@" + appSpecVersion;
        List<GeneratedCase> cases = new ArrayList<>();
        int generated = 0, reused = 0;
        for (InputCase inputCase : inputCases) {
            ObjectNode test = buildCase(projectId, process, form, inputCase, requirementRefs, appSpecRef, simDocs);
            String key = "test.auto." + process.content().path("spec").path("processKey").asText("process") + ".v" + appSpecVersion + "." + inputCase.kind();
            String digest = CanonicalJson.sha256(test);
            ArtifactDetail existing = artifacts.findByKey(workspace.tenantId(), projectId, "testcase", key).orElse(null);
            ArtifactDetail artifact;
            if (existing != null) {
                if (!existing.digest().equals(digest)) throw ApiException.conflict("AUTO_TESTCASE_KEY_CONFLICT", "Auto test key already exists with different content: " + key, null);
                artifact = existing; reused++;
            } else {
                artifact = artifacts.createGeneratedArtifact(workspace.tenantId(), projectId, workspace.actorId(), "testcase", key, test, digest);
                generated++;
            }
            TestSimulationService.SimulationResponse run = testSimulations.simulate(artifact.id());
            if (!"passed".equals(run.result().status())) throw ApiException.conflict("AUTO_TESTCASE_FAILED", "Generated test did not pass simulation: " + inputCase.kind(), null);
            cases.add(new GeneratedCase(artifact.id(), artifact.revisionId(), key, test.path("spec").path("id").asText(),
                    test.path("spec").path("name").asText(), inputCase.kind(), "passed", test.path("spec").path("steps").size(), requirementRefs));
        }
        audit.record(projectId, "user", workspace.actorId().toString(), null, "testcases.auto_generated", "project", projectId.toString(), null,
                Map.of("appSpecId", appSpecId.toString(), "generated", generated, "reused", reused, "cases", cases.stream().map(GeneratedCase::testKind).toList()));
        return new GenerationResult(projectId, appSpecId, generated, reused, cases);
    }

    private ObjectNode buildCase(UUID projectId, ArtifactDetail process, ArtifactDetail form, InputCase inputCase,
                                 List<String> requirementRefs, String appSpecRef,
                                 List<ProcessSimulationService.Document> simDocs) {
        String processKey = process.content().path("spec").path("processKey").asText("process");
        String testCaseId = "auto." + processKey + "." + inputCase.kind();
        ObjectNode root = json.createObjectNode();
        root.put("apiVersion", "loom.dev/v1"); root.put("kind", "TestCase"); root.put("appSpecRef", appSpecRef);
        ObjectNode spec = root.putObject("spec");
        spec.put("id", testCaseId); spec.put("name", inputCase.label()); spec.put("kind", inputCase.kind());
        spec.put("clock", "2026-01-01T00:00:00Z");
        ArrayNode refs = spec.putArray("requirementRefs"); requirementRefs.forEach(refs::add);
        ObjectNode identity = spec.putObject("identity");
        identity.put("userId", identityUserId(process.content()));
        ArrayNode roles = identity.putArray("roleIds"); candidateRoles(process.content(), form.content()).forEach(roles::add);
        ObjectNode input = spec.putObject("input");
        fillInput(input, form.content(), inputCase);

        ArrayNode steps = spec.putArray("steps");
        ObjectNode submit = steps.addObject(); submit.put("action", "submitForm"); submit.put("formRef", form.artifactKey());
        ProcessSimulationService.SimulationResult result = simulation.simulate(root, simDocs);
        int guard = 0;
        while (!result.completed() && !result.tasks().isEmpty() && guard++ < 20) {
            for (ProcessSimulationService.Task task : result.tasks()) {
                ObjectNode expect = steps.addObject(); expect.put("action", "expectTask"); expect.put("nodeId", task.nodeId()); expect.put("count", 1);
                if (task.assigneeRoleId() != null && !task.assigneeRoleId().isBlank()) expect.put("assigneeRoleId", task.assigneeRoleId());
                ObjectNode approve = steps.addObject(); approve.put("action", "approveTask"); approve.put("nodeId", task.nodeId());
            }
            result = simulation.simulate(root, simDocs);
        }
        if (!result.completed()) throw ApiException.unprocessable("AUTO_TESTCASE_PATH_NOT_COMPLETED", "Generated case did not reach endEvent: " + testCaseId, Map.of("findings", json.valueToTree(result.findings())));
        ObjectNode expect = spec.putObject("expect");
        expect.putArray("tasks");
        expect.set("outcomes", json.valueToTree(result.variables()));
        ProcessSimulationService.SimulationResult finalRun = simulation.simulate(root, simDocs);
        if (!"passed".equals(finalRun.status())) throw ApiException.unprocessable("AUTO_TESTCASE_INVALID", "Generated case failed simulation: " + testCaseId, Map.of("findings", json.valueToTree(finalRun.findings())));
        ObjectNode provenance = root.putObject("provenance");
        ArrayNode provRefs = provenance.putArray("requirementRefs"); requirementRefs.forEach(provRefs::add);
        provenance.put("basis", "inferred");
        provenance.put("agentRunId", "testcase-generator-v1");
        provenance.put("changeSetId", "");
        return root;
    }

    private void fillInput(ObjectNode input, JsonNode form, InputCase testCase) {
        for (JsonNode field : form.path("spec").path("fields")) {
            String key = field.path("key").asText();
            String type = field.path("type").asText();
            if (key.equals(testCase.amountKey())) {
                input.put(key, testCase.value().stripTrailingZeros().toPlainString());
            } else if ("select".equals(type)) {
                JsonNode options = field.path("options");
                input.put(key, options.isArray() && !options.isEmpty() ? options.get(0).path("value").asText() : "");
            } else if ("currency".equals(type)) input.put(key, "100.00");
            else if ("number".equals(type)) input.put(key, 10);
            else if ("date".equals(type)) input.put(key, "2026-01-01");
            else if ("user".equals(type) || "department".equals(type)) input.put(key, "user.demo");
            else if ("attachment".equals(type)) input.putArray(key);
            else if ("textarea".equals(type)) input.put(key, "自动生成测试说明");
            else input.put(key, "自动生成测试值");
        }
    }

    private NumberChoice findThreshold(JsonNode process) {
        for (JsonNode flow : process.path("spec").path("flows")) {
            JsonNode cond = flow.get("condition"); if (cond == null) continue;
            String var = cond.path("left").path("var").asText("");
            String op = cond.path("op").asText("");
            JsonNode rhs = cond.has("right") ? cond.path("right") : null;
            if (!var.startsWith("form.") || rhs == null || !Set.of("gte","gt","lte","lt").contains(op)) continue;
            String lit = rhs.path("lit").asText(rhs.asText(""));
            try { return new NumberChoice(var.substring("form.".length()), new BigDecimal(lit)); } catch (NumberFormatException ignored) { }
        }
        return null;
    }
    private String firstNumericKey(JsonNode form) {
        for (JsonNode field : form.path("spec").path("fields"))
            if (Set.of("currency", "number").contains(field.path("type").asText())) return field.path("key").asText();
        return "amount";
    }
    private List<String> requirementRefs(JsonNode appSpec) {
        Set<String> refs = new LinkedHashSet<>();
        for (JsonNode acceptance : appSpec.path("spec").path("acceptance")) {
            String ref = acceptance.path("requirementRef").asText("").trim(); if (!ref.isBlank()) refs.add(ref);
        }
        if (refs.isEmpty()) { String ref = appSpec.path("spec").path("requirementRef").asText("REQ-001"); if (!ref.isBlank()) refs.add(ref); }
        if (refs.isEmpty()) refs.add("REQ-001");
        return new ArrayList<>(refs);
    }
    private String firstFormRef(JsonNode process) {
        for (JsonNode n : process.path("spec").path("nodes")) if ("userTask".equals(n.path("type").asText()) && n.has("formRef")) return n.path("formRef").asText();
        return null;
    }
    private Set<String> candidateRoles(JsonNode process, JsonNode form) {
        Set<String> roles = new LinkedHashSet<>();
        for (JsonNode node : process.path("spec").path("nodes")) {
            if ("role".equals(node.path("assignment").path("kind").asText())) {
                String role = node.path("assignment").path("roleId").asText(); if (!role.isBlank()) roles.add(role);
            }
        }
        for (JsonNode p : form.path("spec").path("permissionPolicyRefs")) { /* role names are resolved through the policy below if present */ }
        if (roles.isEmpty()) roles.add("role.applicant");
        return roles;
    }
    private String identityUserId(JsonNode process) {
        for (JsonNode node : process.path("spec").path("nodes")) if ("user".equals(node.path("assignment").path("kind").asText())) {
            String id = node.path("assignment").path("userId").asText(); if (!id.isBlank()) return id;
        }
        return "user.demo";
    }
    private JsonNode parse(String s) { try { return json.readTree(s); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }

    private record InputCase(String kind, String label, BigDecimal value, String amountKey) {}
    private record NumberChoice(String key, BigDecimal value) {}
}
