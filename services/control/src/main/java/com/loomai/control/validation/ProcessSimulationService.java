package com.loomai.control.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.lowcode.ConditionEvaluator;
import com.loomai.control.lowcode.RuleEvaluationResult;
import com.loomai.control.lowcode.RuleSetEvaluator;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FR-04-02 deterministic process simulation. Everything is local to this
 * instance: no real notifications, integrations, timers, database writes.
 * The only persistent red thing is nothing — callers may store the returned
 * digest-bound result separately.
 */
@Service
public class ProcessSimulationService {
    public record Document(String kind, String key, JsonNode content) {}
    public record Task(String nodeId, String assigneeRoleId, String assigneeUserId, String dueAt) {}
    public record StepResult(int index, String action, String status, String detail) {}
    public record SimFinding(String code, String path, String message) {}
    public record SimulationResult(UUID runId, String testCaseId, String testCaseDigest, String irDigest,
                                   String status, String clockStart, String clockEnd, String finalNode,
                                   boolean completed, boolean dryRun, List<StepResult> steps,
                                   List<Task> tasks, Map<String, Object> variables,
                                   List<SimFinding> findings) {}

    private final ObjectMapper json;
    private final RuleSetEvaluator rules;
    private final ConditionEvaluator conditions;

    public ProcessSimulationService(ObjectMapper json, RuleSetEvaluator rules, ConditionEvaluator conditions) {
        this.json = json; this.rules = rules; this.conditions = conditions;
    }

    public SimulationResult simulate(JsonNode testCase, List<Document> documents) {
        JsonNode spec = testCase.path("spec");
        String caseId = spec.path("id").asText("testcase");
        ImmutableDigestPair digests = digests(testCase, documents);
        String clockStartText = spec.path("clock").asText("2026-01-01T00:00:00Z");
        Instant clock = parseClock(clockStartText);
        if (clock == null) {
            return failed(caseId, digests, clockStartText, List.of(), List.of(), Map.of(),
                    List.of(new SimFinding("TEST_CLOCK_INVALID", "/spec/clock", "clock must be an ISO-8601 instant")));
        }
        Instant clockStart = clock;
        List<StepResult> stepResults = new ArrayList<>();
        List<SimFinding> findings = new ArrayList<>();
        List<Task> tasks = new ArrayList<>();
        Map<String, Object> formValues = convertMap(spec.get("input"));
        Map<String, JsonNode> forms = byKind(documents, "form");
        Map<String, JsonNode> processes = byKind(documents, "process");
        Map<String, JsonNode> rulesByKey = byKind(documents, "rule");
        Map<String, Object> variables = new LinkedHashMap<>();

        if (!"TestCase".equals(testCase.path("kind").asText())) {
            findings.add(new SimFinding("TEST_KIND_INVALID", "/kind", "document kind must be TestCase"));
        }
        if (processes.isEmpty()) {
            findings.add(new SimFinding("TEST_PROCESS_MISSING", "/spec/steps", "no ProcessDef is available for simulation"));
            return failed(caseId, digests, clock.toString(), stepResults, tasks, variables, findings);
        }
        Map.Entry<String, JsonNode> entry = processes.entrySet().iterator().next();
        JsonNode process = entry.getValue();
        JsonNode processSpec = process.path("spec");
        JsonNode nodes = processSpec.path("nodes");
        Map<String, JsonNode> nodeById = new LinkedHashMap<>();
        for (JsonNode node : nodes) nodeById.put(node.path("id").asText(), node);
        Map<String, List<JsonNode>> outgoing = new HashMap<>();
        for (JsonNode flow : processSpec.path("flows"))
            outgoing.computeIfAbsent(flow.path("from").asText(), k -> new ArrayList<>()).add(flow);
        Map<String, String> timers = new HashMap<>();
        for (JsonNode timer : processSpec.path("timers"))
            timers.put(timer.path("attachedTo").asText(), timer.path("duration").asText());
        for (JsonNode variable : processSpec.path("variables")) {
            String key = variable.path("key").asText();
            if (!key.isBlank()) variables.put(key, variable.has("initial")
                    ? json.convertValue(variable.get("initial"), Object.class) : null);
        }

        String formRef = firstSubmitFormRef(spec, nodes);
        JsonNode form = formRef == null ? forms.values().stream().findFirst().orElse(null) : forms.get(formRef);
        if (form == null && formRef != null) {
            findings.add(new SimFinding("TEST_FORM_NOT_FOUND", "/spec/steps", "formRef not found: " + formRef));
        }
        addFormFieldDefaults(formValues, form);
        Map<String, String> fieldIdToKey = fieldIdToKey(form);
        evaluateRules(rulesByKey.values(), formValues, fieldIdToKey, variables, findings);

        SimState state = new SimState(clock, form, formValues, variables, process, nodeById, outgoing, timers, tasks, findings);
        boolean submitted = false;
        int index = 0;
        for (JsonNode step : spec.path("steps")) {
            String action = step.path("action").asText("");
            String path = "/spec/steps/" + index;
            int before = findings.size();
            boolean ok;
            switch (action) {
                case "submitForm" -> {
                    if (submitted) { findings.add(new SimFinding("TEST_DOUBLE_SUBMIT", path, "submitForm was already called")); ok = false; }
                    else {
                        submitted = true;
                        String ref = step.path("formRef").asText(formRef == null ? "" : formRef);
                        if (!ref.isBlank() && !forms.containsKey(ref)) findings.add(new SimFinding("TEST_FORM_NOT_FOUND", path + "/formRef", "form not found: " + ref));
                        String start = nodeByType(nodeById, "startEvent");
                        if (start == null) findings.add(new SimFinding("TEST_START_MISSING", path, "no startEvent"));
                        else enter(state, start, 0);
                        ok = findings.size() == before;
                    }
                }
                case "approveTask" -> {
                    String nodeId = step.path("nodeId").asText("");
                    String taskId = step.path("taskId").asText("");
                    Task task = tasks.stream().filter(t -> (!nodeId.isBlank() && nodeId.equals(t.nodeId()))
                            || (!taskId.isBlank() && taskId.equals(t.nodeId()))).findFirst().orElse(null);
                    if (task == null) { findings.add(new SimFinding("TEST_TASK_NOT_FOUND", path, "no pending task for " + (nodeId.isBlank() ? taskId : nodeId))); ok = false; }
                    else {
                        JsonNode node = nodeById.get(task.nodeId());
                        if (!actorCanApprove(node, spec.path("identity"))) {
                            findings.add(new SimFinding("TEST_ACTOR_UNAUTHORIZED", path, "test identity cannot approve task " + task.nodeId())); ok = false;
                        } else {
                            tasks.remove(task);
                            String next = nextFrom(state, task.nodeId(), path, 0);
                            if (next != null) enter(state, next, 0);
                            ok = findings.size() == before;
                        }
                    }
                }
                case "advanceTime" -> {
                    String duration = step.path("advanceTime").asText("");
                    Instant next = addDuration(clock, duration);
                    if (next == null) { findings.add(new SimFinding("TEST_DURATION_INVALID", path + "/advanceTime", "advanceTime must be ISO-8601 duration")); ok = false; }
                    else { clock = next; state.clock = next; ok = true; }
                }
                case "expectTask" -> {
                    String nodeId = step.path("nodeId").asText("");
                    List<Task> matched = tasks.stream().filter(t -> nodeId.isBlank() || nodeId.equals(t.nodeId())).toList();
                    int expected = step.path("count").asInt(1);
                    String role = step.path("assigneeRoleId").asText("");
                    boolean roleOk = role.isBlank() || matched.stream().anyMatch(t -> role.equals(t.assigneeRoleId()));
                    ok = matched.size() == expected && roleOk;
                    if (!ok) findings.add(new SimFinding("TEST_EXPECTED_TASK_MISMATCH", path,
                            "expectTask " + nodeId + " expected count=" + expected + " role=" + role + " actual=" + matched.size()));
                }
                default -> { findings.add(new SimFinding("TEST_STEP_ACTION_UNKNOWN", path + "/action", "unsupported step action: " + action)); ok = false; }
            }
            stepResults.add(new StepResult(index, action, ok ? "passed" : "failed", ok ? "ok" : "see findings"));
            index++;
        }
        checkExpectations(spec.path("expect"), variables, tasks, findings);
        List<SimFinding> uniqueFindings = new ArrayList<>(new LinkedHashSet<>(findings));
        String status = uniqueFindings.isEmpty() ? "passed" : "failed";
        return new SimulationResult(deterministicId(digests, clockStart.toString()), caseId, digests.testCaseDigest(),
                digests.irDigest(), status, clockStart.toString(), clock.toString(), state.finalNode,
                state.completed, true, stepResults, tasks, variables, uniqueFindings);
    }

    private void checkExpectations(JsonNode expect, Map<String, Object> variables, List<Task> tasks,
                                   List<SimFinding> findings) {
        if (expect == null || expect.isMissingNode()) return;
        JsonNode outcomes = expect.get("outcomes");
        if (outcomes != null && outcomes.isObject()) {
            outcomes.fields().forEachRemaining(e -> {
                Object actual = variables.get(e.getKey());
                if (!sameValue(actual, e.getValue()))
                    findings.add(new SimFinding("TEST_OUTCOME_MISMATCH", "/spec/expect/outcomes/" + e.getKey(),
                            "expected " + e.getValue() + " but got " + actual));
            });
        }
        JsonNode expectedFindings = expect.get("findings");
        if (expectedFindings != null && expectedFindings.isArray()) {
            List<String> expectedCodes = new ArrayList<>();
            for (JsonNode f : expectedFindings) expectedCodes.add(f.path("code").asText(f.asText("")));
            if (!expectedCodes.isEmpty()) {
                List<String> actualCodes = findings.stream().map(SimFinding::code).toList();
                for (String code : expectedCodes) if (!actualCodes.contains(code))
                    findings.add(new SimFinding("TEST_EXPECTED_FINDING_MISSING", "/spec/expect/findings", "missing finding " + code));
            }
        }
        JsonNode expectedTasks = expect.get("tasks");
        if (expectedTasks != null && expectedTasks.isArray()) {
            for (JsonNode item : expectedTasks) {
                String nodeId = item.path("nodeId").asText("");
                String role = item.path("assigneeRoleId").asText("");
                int count = item.path("count").asInt(1);
                long actual = tasks.stream().filter(t -> (nodeId.isBlank() || nodeId.equals(t.nodeId()))
                        && (role.isBlank() || role.equals(t.assigneeRoleId()))).count();
                if (actual != count) findings.add(new SimFinding("TEST_EXPECTED_TASK_MISMATCH", "/spec/expect/tasks",
                        "expected " + count + " task(s) for " + nodeId + ", got " + actual));
            }
        }
    }

    private void enter(SimState state, String nodeId, int depth) {
        if (depth > 100) { state.findings.add(new SimFinding("TEST_LOOP_LIMIT", "/spec/flows", "simulation exceeded 100 transitions")); return; }
        JsonNode node = state.nodeById.get(nodeId);
        if (node == null) { state.findings.add(new SimFinding("TEST_NODE_MISSING", "/spec/flows", "unknown node " + nodeId)); return; }
        state.finalNode = nodeId;
        String type = node.path("type").asText();
        if ("endEvent".equals(type)) { state.completed = true; return; }
        if ("userTask".equals(type)) {
            String roleId = node.path("assignment").path("roleId").asText(null);
            String userId = node.path("assignment").path("userId").asText(null);
            String dueAt = state.timers.containsKey(nodeId) ? dueAt(state.clock, state.timers.get(nodeId)) : null;
            state.tasks.add(new Task(nodeId, roleId, userId, dueAt));
            return;
        }
        String next = nextFrom(state, nodeId, "/spec/flows", depth);
        if (next != null) enter(state, next, depth + 1);
    }

    private String nextFrom(SimState state, String nodeId, String path, int depth) {
        JsonNode node = state.nodeById.get(nodeId);
        List<JsonNode> outs = state.outgoing.getOrDefault(nodeId, List.of());
        if (outs.isEmpty()) { state.findings.add(new SimFinding("TEST_FLOW_NO_OUTGOING", path, "node has no outgoing flow: " + nodeId)); return null; }
        JsonNode defaultFlow = null;
        String defaultId = node.path("defaultFlow").asText("");
        for (JsonNode flow : outs) {
            if (!defaultId.isBlank() && defaultId.equals(flow.path("id").asText())) defaultFlow = flow;
            if (!flow.hasNonNull("condition") || defaultId.equals(flow.path("id").asText())) continue;
            if (eval(flow.get("condition"), state)) return flow.path("to").asText();
        }
        if (defaultFlow != null) return defaultFlow.path("to").asText();
        for (JsonNode flow : outs) if (!flow.hasNonNull("condition")) return flow.path("to").asText();
        state.findings.add(new SimFinding("TEST_FLOW_NO_MATCH", path, "no branch matched from node " + nodeId));
        return null;
    }

    private boolean eval(JsonNode condition, SimState state) {
        ObjectNode context = json.createObjectNode();
        context.set("form", json.valueToTree(state.formValues));
        context.set("process", json.valueToTree(state.variables));
        try { return conditions.test(condition, context); }
        catch (RuntimeException e) { state.findings.add(new SimFinding("TEST_FLOW_CONDITION_ERROR", "/spec/flows", e.getMessage())); return false; }
    }

    private void evaluateRules(Iterable<JsonNode> ruleDocs, Map<String, Object> formValues,
                               Map<String, String> fieldIdToKey, Map<String, Object> variables,
                               List<SimFinding> findings) {
        for (JsonNode rule : ruleDocs) {
            Map<String, Object> inputs = new LinkedHashMap<>();
            for (JsonNode input : rule.path("spec").path("inputs")) {
                String key = input.path("key").asText();
                String fieldRef = input.path("fieldRef").asText("");
                String formKey = fieldIdToKey.getOrDefault(fieldRef, key);
                inputs.put(key, formValues.get(formKey));
            }
            try {
                RuleEvaluationResult result = rules.evaluate(rule, inputs);
                if (result.conflict()) findings.add(new SimFinding("TEST_RULE_CONFLICT", "/spec/inputs", "rule unique hitPolicy matched multiple rows"));
                for (Map<String, Object> outcome : result.outcomes()) {
                    for (Map.Entry<String, Object> e : outcome.entrySet()) if (variables.containsKey(e.getKey())) variables.put(e.getKey(), e.getValue());
                }
            } catch (RuntimeException e) {
                findings.add(new SimFinding("TEST_RULE_EVALUATION_ERROR", "/spec/inputs", e.getMessage()));
            }
        }
    }

    private Map<String, String> fieldIdToKey(JsonNode form) {
        Map<String, String> map = new HashMap<>();
        if (form == null) return map;
        for (JsonNode field : form.path("spec").path("fields")) map.put(field.path("id").asText(), field.path("key").asText());
        return map;
    }

    private void addFormFieldDefaults(Map<String, Object> formValues, JsonNode form) {
        if (form == null) return;
        for (JsonNode field : form.path("spec").path("fields")) {
            String key = field.path("key").asText();
            if (!formValues.containsKey(key)) formValues.put(key, null);
        }
    }

    private String firstSubmitFormRef(JsonNode spec, JsonNode nodes) {
        for (JsonNode step : spec.path("steps")) if ("submitForm".equals(step.path("action").asText()) && step.has("formRef")) return step.path("formRef").asText();
        for (JsonNode node : nodes) if (node.has("formRef")) return node.path("formRef").asText();
        return null;
    }

    private String nodeByType(Map<String, JsonNode> nodes, String type) {
        for (Map.Entry<String, JsonNode> e : nodes.entrySet()) if (type.equals(e.getValue().path("type").asText())) return e.getKey();
        return null;
    }

    private boolean actorCanApprove(JsonNode node, JsonNode identity) {
        String kind = node.path("assignment").path("kind").asText();
        if ("role".equals(kind)) {
            String role = node.path("assignment").path("roleId").asText();
            for (JsonNode r : identity.path("roleIds")) if (role.equals(r.asText())) return true;
            return false;
        }
        if ("user".equals(kind)) return node.path("assignment").path("userId").asText().equals(identity.path("userId").asText());
        return "initiator".equals(kind);
    }

    private Map<String, JsonNode> byKind(List<Document> docs, String kind) {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        for (Document doc : docs) if (kind.equals(doc.kind())) map.put(doc.key(), doc.content());
        return map;
    }

    private Map<String, Object> convertMap(JsonNode node) {
        if (node == null || !node.isObject()) return new LinkedHashMap<>();
        return new LinkedHashMap<>(json.convertValue(node, new TypeReference<Map<String, Object>>() {}));
    }

    private boolean sameValue(Object actual, JsonNode expected) {
        if (actual == null) return expected == null || expected.isNull();
        if (expected == null || expected.isNull()) return actual == null;
        if (expected.isBoolean() && actual instanceof Boolean b) return b == expected.asBoolean();
        if (expected.isNumber() && actual instanceof Number n) return new java.math.BigDecimal(String.valueOf(n)).compareTo(expected.decimalValue()) == 0;
        return String.valueOf(actual).equals(expected.asText());
    }

    private Instant parseClock(String value) {
        try { return OffsetDateTime.parse(value).toInstant(); }
        catch (DateTimeParseException e) { try { return Instant.parse(value); } catch (DateTimeParseException e2) { return null; } }
    }

    private Instant addDuration(Instant base, String value) {
        try {
            if (value.startsWith("P") && !value.startsWith("PT")) {
                return base.atOffset(ZoneOffset.UTC).plus(Period.parse(value)).toInstant();
            }
            return base.plus(Duration.parse(value));
        } catch (RuntimeException e) { return null; }
    }

    private String dueAt(Instant base, String value) {
        Instant due = addDuration(base, value);
        return due == null ? null : due.toString();
    }

    private SimulationResult failed(String caseId, ImmutableDigestPair digests, String clock,
                                    List<StepResult> steps, List<Task> tasks, Map<String, Object> vars,
                                    List<SimFinding> findings) {
        return new SimulationResult(deterministicId(digests, clock), caseId, digests.testCaseDigest(),
                digests.irDigest(), "failed", clock, clock, null, false, true, steps, tasks, vars, findings);
    }

    private ImmutableDigestPair digests(JsonNode testCase, List<Document> docs) {
        var signature = docs.stream().sorted(java.util.Comparator.comparing(Document::kind).thenComparing(Document::key))
                .map(d -> Map.of("kind", d.kind(), "key", d.key(), "digest", CanonicalJson.sha256(d.content()))).toList();
        return new ImmutableDigestPair(CanonicalJson.sha256(testCase),
                CanonicalJson.sha256(json.valueToTree(signature)));
    }

    private UUID deterministicId(ImmutableDigestPair digests, String seedClock) {
        return UUID.nameUUIDFromBytes((digests.testCaseDigest() + ":" + digests.irDigest() + ":" + seedClock)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private record ImmutableDigestPair(String testCaseDigest, String irDigest) {}
    private static final class SimState {
        Instant clock; final JsonNode form; final Map<String, Object> formValues; final Map<String, Object> variables;
        final JsonNode process; final Map<String, JsonNode> nodeById; final Map<String, List<JsonNode>> outgoing;
        final Map<String, String> timers; final List<Task> tasks; final List<SimFinding> findings;
        String finalNode; boolean completed;
        SimState(Instant clock, JsonNode form, Map<String, Object> formValues, Map<String, Object> variables,
                 JsonNode process, Map<String, JsonNode> nodeById, Map<String, List<JsonNode>> outgoing,
                 Map<String, String> timers, List<Task> tasks, List<SimFinding> findings) {
            this.clock = clock; this.form = form; this.formValues = formValues; this.variables = variables;
            this.process = process; this.nodeById = nodeById; this.outgoing = outgoing; this.timers = timers;
            this.tasks = tasks; this.findings = findings;
        }
    }
}
