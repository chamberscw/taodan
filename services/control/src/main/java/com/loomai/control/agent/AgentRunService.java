package com.loomai.control.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.aigovernance.AiCostService;
import com.loomai.control.change.ChangeSetDetail;
import com.loomai.control.change.ChangeSetService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AgentScopeService;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.validation.TestCaseGenerationService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Phase-3 agent orchestration baseline: an explicit scope, a bounded tool loop,
 * durable checkpoints, tool-call digests and a reviewable result. The default
 * 'verification' agent does not mutate business artifacts except deterministic
 * TestCase generation for missing P0 coverage.
 */
@Service
public class AgentRunService {
    public record CreateRequest(String kind, UUID scopeId, UUID changeSetId, String instruction, Integer maxToolCalls) {}
    public record AgentRunView(UUID id, UUID projectId, String kind, String state, UUID scopeId, JsonNode budget,
                               JsonNode input, JsonNode result, UUID createdBy, String traceId, Instant startedAt,
                               Instant finishedAt, String errorCode, JsonNode errorDetail, Instant createdAt, Instant updatedAt) {}
    public record CheckpointView(UUID id, int seq, String digest, JsonNode state, Instant createdAt) {}
    public record ToolCallView(UUID id, int seq, String toolKey, String effect, String requestDigest,
                               String responseDigest, String status, Integer durationMs, Instant createdAt) {}
    public record RunDetail(AgentRunView run, List<CheckpointView> checkpoints, List<ToolCallView> toolCalls) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ChangeSetService changeSets;
    private final TestCaseGenerationService testCases;
    private final AgentScopeService scopes;
    private final AuditTrailService audit;
    private final AiCostService aiCost;

    public AgentRunService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, ChangeSetService changeSets,
                           TestCaseGenerationService testCases, AgentScopeService scopes, AuditTrailService audit, AiCostService aiCost) {
        this.db = db; this.json = json; this.workspace = workspace; this.changeSets = changeSets;
        this.testCases = testCases; this.scopes = scopes; this.audit = audit; this.aiCost = aiCost;
    }

    public List<AgentRunView> list(UUID projectId) {
        return db.fetch("select * from agent.agent_run where tenant_id = ? and project_id = ? order by created_at desc, id desc limit 100",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId)).map(this::mapRun);
    }

    public RunDetail detail(UUID runId) {
        AgentRunView run = getRun(runId);
        List<CheckpointView> cps = db.fetch("select id, seq, state, digest, created_at from agent.agent_checkpoint where tenant_id = ? and run_id = ? order by seq",
                Ids.binary(workspace.tenantId()), Ids.binary(runId)).map(r -> new CheckpointView(Ids.fromBytes(r.get("id", byte[].class)),
                r.get("seq", Integer.class), r.get("digest", String.class), parse(r.get("state", String.class)),
                instant(r.get("created_at", LocalDateTime.class))));
        List<ToolCallView> tools = db.fetch("select id, seq, tool_key, effect, request_digest, response_digest, status, duration_ms, created_at "
                        + "from agent.tool_call_log where tenant_id = ? and agent_run_id = ? order by seq", Ids.binary(workspace.tenantId()), Ids.binary(runId))
                .map(r -> new ToolCallView(Ids.fromBytes(r.get("id", byte[].class)), r.get("seq", Integer.class),
                        r.get("tool_key", String.class), r.get("effect", String.class), r.get("request_digest", String.class),
                        r.get("response_digest", String.class), r.get("status", String.class), r.get("duration_ms", Integer.class),
                        instant(r.get("created_at", LocalDateTime.class))));
        return new RunDetail(run, cps, tools);
    }

    public AgentRunView create(UUID projectId, CreateRequest request) {
        if (request == null || request.scopeId() == null) throw ApiException.badRequest("AGENT_SCOPE_REQUIRED", "scopeId is required");
        if (request.changeSetId() == null) throw ApiException.badRequest("CHANGE_SET_REQUIRED", "changeSetId is required for the verification agent");
        String kind = request.kind() == null || request.kind().isBlank() ? "verification" : request.kind();
        if (!"verification".equals(kind)) throw ApiException.badRequest("AGENT_KIND_INVALID", "Only the verification agent is available in this slice");
        AgentScopeService.ScopeView scope = scopes.get(request.scopeId());
        if (!projectId.equals(scope.projectId())) throw ApiException.unprocessable("AGENT_SCOPE_PROJECT_MISMATCH", "scope does not belong to project", null);
        if (!"active".equals(scope.status())) throw ApiException.conflict("AGENT_SCOPE_NOT_ACTIVE", "Agent scope is not active", null);
        if (!workspace.actorId().equals(scope.userId())) throw ApiException.forbidden("AGENT_SCOPE_USER_MISMATCH", "Agent scope is not granted to the current actor");
        ChangeSetDetail cs = changeSets.get(request.changeSetId());
        if (!projectId.equals(cs.projectId())) throw ApiException.unprocessable("CHANGE_SET_PROJECT_MISMATCH", "changeSet does not belong to project", null);
        aiCost.assertAgentConcurrency(projectId);
        int maxTools = request.maxToolCalls() == null ? 10 : Math.max(1, Math.min(request.maxToolCalls(), 50));
        UUID id = Ids.uuidv7();
        ObjectNode budget = json.createObjectNode(); budget.put("maxToolCalls", maxTools);
        ObjectNode input = json.createObjectNode(); input.put("changeSetId", request.changeSetId().toString());
        input.put("instruction", request.instruction() == null ? "" : request.instruction());
        db.execute("insert into agent.agent_run (id, tenant_id, project_id, kind, state, budget, scope_id, input_json, created_by, trace_id, created_at, updated_at) "
                        + "values (?, ?, ?, ?, 'queued', ?, ?, ?, ?, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), kind, jsonString(budget), Ids.binary(request.scopeId()),
                jsonString(input), Ids.binary(workspace.actorId()), trace());
        audit.record(projectId, "user", workspace.actorId().toString(), null, "agent_run.created", "agentRun", id.toString(), null,
                Map.of("kind", kind, "scopeId", request.scopeId().toString(), "changeSetId", request.changeSetId().toString()));
        return getRun(id);
    }

    public RunDetail execute(UUID runId) {
        AgentRunView run = getRun(runId);
        if (Set.of("review_ready", "applied").contains(run.state())) return detail(runId);
        if (!Set.of("queued", "failed").contains(run.state())) throw ApiException.conflict("AGENT_RUN_NOT_EXECUTABLE", "Agent run is not queued", Map.of("state", run.state()));
        AgentScopeService.ScopeView scope = scopes.get(run.scopeId());
        if (!"active".equals(scope.status())) throw ApiException.conflict("AGENT_SCOPE_NOT_ACTIVE", "Agent scope is not active", null);
        db.execute("update agent.agent_run set state = 'planning', started_at = current_timestamp(6), finished_at = null, error_code = null, "
                + "error_detail = null, updated_at = current_timestamp(6) where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(runId));
        try {
            checkpoint(runId, json.createObjectNode().put("stage", "planning").put("changeSetId", run.input().path("changeSetId").asText()),
                    "planning");
            AgentScopeService.Decision auth = scopes.authorize(scope.id(), new AgentScopeService.AuthorizeRequest("test.run"));
            if (!auth.allowed()) throw ApiException.forbidden("AGENT_SCOPE_DENIED", "Agent scope cannot run verification: " + auth.reason());
            UUID changeSetId = UUID.fromString(run.input().path("changeSetId").asText());
            db.execute("update agent.agent_run set state = 'verifying', updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(runId));
            ChangeSetDetail first = callTool(run, "change_set.validate", "none", Map.of("changeSetId", changeSetId.toString()),
                    () -> changeSets.validate(changeSetId), ChangeSetDetail.class);
            boolean coverageGap = first.latestValidation() != null && first.latestValidation().findings().stream()
                    .anyMatch(f -> "TEST_P0_COVERAGE_MISSING".equals(f.code()) || "TEST_CASES_MISSING".equals(f.code()));
            int generated = 0;
            ChangeSetDetail last = first;
            if (coverageGap) {
                db.execute("update agent.agent_run set state = 'generating', updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                        Ids.binary(workspace.tenantId()), Ids.binary(runId));
                TestCaseGenerationService.GenerationResult gen = callRawTool(run, "testcase.generate", "candidate", Map.of("changeSetId", changeSetId.toString()),
                        () -> testCases.generate(run.projectId(), null));
                generated = gen.cases().size();
                checkpoint(runId, json.valueToTree(Map.of("stage", "generated", "changeSetId", changeSetId.toString(), "cases", generated)), "generated");
                db.execute("update agent.agent_run set state = 'verifying', updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                        Ids.binary(workspace.tenantId()), Ids.binary(runId));
                last = callTool(run, "change_set.validate", "none", Map.of("changeSetId", changeSetId.toString()),
                        () -> changeSets.validate(changeSetId), ChangeSetDetail.class);
            }
            boolean valid = last.latestValidation() != null && Set.of("passed", "warned").contains(last.latestValidation().status());
            ObjectNode result = json.createObjectNode();
            result.put("changeSetId", changeSetId.toString());
            result.put("generatedTestCases", generated);
            result.put("validationStatus", last.latestValidation() == null ? "unknown" : last.latestValidation().status());
            result.set("gates", last.latestValidation() == null ? json.createObjectNode() : last.latestValidation().gates());
            List<String> codes = last.latestValidation() == null ? List.of() : last.latestValidation().findings().stream().map(ChangeSetDetail.Finding::code).distinct().toList();
            result.set("findingCodes", json.valueToTree(codes));
            checkpoint(runId, stateJson("review_ready", changeSetId, generated, last), "complete");
            db.execute("update agent.agent_run set state = ?, result_json = ?, finished_at = current_timestamp(6), updated_at = current_timestamp(6) "
                            + "where tenant_id = ? and id = ?", valid ? "review_ready" : "failed", jsonString(result), Ids.binary(workspace.tenantId()), Ids.binary(runId));
            audit.record(run.projectId(), "agent", run.createdBy().toString(), runId, "agent_run.executed", "agentRun", runId.toString(), null,
                    Map.of("state", valid ? "review_ready" : "failed", "generatedTestCases", generated));
        } catch (RuntimeException e) {
            String code = e instanceof ApiException a ? a.code() : "AGENT_RUN_FAILED";
            db.execute("update agent.agent_run set state = 'failed', error_code = ?, error_detail = ?, finished_at = current_timestamp(6), updated_at = current_timestamp(6) "
                            + "where tenant_id = ? and id = ?", code, jsonString(Map.of("message", e.getMessage() == null ? code : e.getMessage())),
                    Ids.binary(workspace.tenantId()), Ids.binary(runId));
            audit.record(run.projectId(), "agent", run.createdBy().toString(), runId, "agent_run.failed", "agentRun", runId.toString(), null,
                    Map.of("code", code));
        }
        return detail(runId);
    }

    public RunDetail cancel(UUID runId) {
        AgentRunView run = getRun(runId);
        if (!Set.of("review_ready", "applied", "failed").contains(run.state())) {
            db.execute("update agent.agent_run set state = 'cancelled', finished_at = current_timestamp(6), updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(runId));
            audit.record(run.projectId(), "user", workspace.actorId().toString(), null, "agent_run.cancelled", "agentRun", runId.toString(), null, Map.of());
        }
        return detail(runId);
    }

    private void checkpoint(UUID runId, Object state, String label) {
        int seq = db.fetchOne("select coalesce(max(seq), 0) + 1 as n from agent.agent_checkpoint where tenant_id = ? and run_id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(runId)).get("n", Integer.class);
        try {
            String body = json.writeValueAsString(state);
            db.execute("insert into agent.agent_checkpoint (id, tenant_id, run_id, seq, state, digest, created_at) values (?, ?, ?, ?, ?, ?, current_timestamp(6))",
                    Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()), Ids.binary(runId), seq, body, CanonicalJson.sha256(json.readTree(body)));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    private ObjectNode stateJson(String stage, UUID changeSetId, int generated, ChangeSetDetail detail) {
        ObjectNode state = json.createObjectNode(); state.put("stage", stage); state.put("changeSetId", changeSetId.toString());
        state.put("generatedTestCases", generated);
        state.put("validationStatus", detail.latestValidation() == null ? "unknown" : detail.latestValidation().status());
        return state;
    }

    private <T> T callRawTool(AgentRunView run, String toolKey, String effect, Object request, java.util.function.Supplier<T> call) {
        ensureToolBudget(run);
        long start = System.currentTimeMillis();
        String requestJson = jsonString(request);
        String requestDigest = CanonicalJson.sha256(json.valueToTree(request));
        try {
            T result = call.get();
            String responseDigest = CanonicalJson.sha256(json.valueToTree(result));
            tool(run, toolKey, effect, requestDigest, responseDigest, "ok", (int) (System.currentTimeMillis() - start));
            return result;
        } catch (RuntimeException e) {
            tool(run, toolKey, effect, requestDigest, null, "error", (int) (System.currentTimeMillis() - start));
            throw e;
        }
    }

    private <T> T callTool(AgentRunView run, String toolKey, String effect, Object request, java.util.function.Supplier<T> call, Class<T> type) {
        return callRawTool(run, toolKey, effect, request, call);
    }

    private void tool(AgentRunView run, String key, String effect, String reqDigest, String respDigest, String status, int duration) {
        int seq = db.fetchOne("select coalesce(max(seq), 0) + 1 as n from agent.tool_call_log where tenant_id = ? and agent_run_id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(run.id())).get("n", Integer.class);
        db.execute("insert into agent.tool_call_log (id, tenant_id, agent_run_id, seq, tool_key, effect, request_digest, response_digest, status, duration_ms, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))", Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()),
                Ids.binary(run.id()), seq, key, effect, reqDigest, respDigest, status, duration);
    }

    private void ensureToolBudget(AgentRunView run) {
        int used = db.fetchOne("select count(*) as n from agent.tool_call_log where tenant_id = ? and agent_run_id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(run.id())).get("n", Integer.class);
        int max = run.budget() == null ? 10 : run.budget().path("maxToolCalls").asInt(10);
        if (used >= max) throw ApiException.conflict("AGENT_BUDGET_EXCEEDED", "Agent tool-call budget exhausted", Map.of("maxToolCalls", max));
    }

    private AgentRunView getRun(UUID id) {
        Record r = db.fetchOne("select * from agent.agent_run where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("AGENT_RUN_NOT_FOUND", "Agent run not found");
        return mapRun(r);
    }

    private AgentRunView mapRun(Record r) {
        byte[] scope = r.get("scope_id", byte[].class);
        return new AgentRunView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                r.get("kind", String.class), r.get("state", String.class), scope == null ? null : Ids.fromBytes(scope),
                parseNullable(r.get("budget", String.class)), parseNullable(r.get("input_json", String.class)),
                parseNullable(r.get("result_json", String.class)), Ids.fromBytes(r.get("created_by", byte[].class)),
                r.get("trace_id", String.class), instant(r.get("started_at", LocalDateTime.class)), instant(r.get("finished_at", LocalDateTime.class)),
                r.get("error_code", String.class), parseNullable(r.get("error_detail", String.class)),
                instant(r.get("created_at", LocalDateTime.class)), instant(r.get("updated_at", LocalDateTime.class)));
    }
    private JsonNode parse(String value) { try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }
    private JsonNode parseNullable(String value) { return value == null ? null : parse(value); }
    private String jsonString(Object value) { try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
    private static String trace() { String id = org.slf4j.MDC.get("traceId"); return id == null ? "" : id; }
}
