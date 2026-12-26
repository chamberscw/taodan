package com.loomai.control.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** FR-06-04 versioned project/domain evaluation sets and regression comparison. */
@Service
public class EvaluationSetService {
    public record CreateSetRequest(UUID projectId, String setKey, String version, JsonNode samples) {}
    public record SetView(UUID id, UUID projectId, String setKey, String version, String digest, int sampleCount,
                          int safetyCases, int criticalCases, Instant createdAt) {}
    public record RunRequest(Map<String, String> outputs, String modelVersion, String promptVersion,
                             String irVersion, String engineVersion) {}
    public record RunView(UUID id, UUID setId, String modelVersion, String promptVersion, String irVersion,
                          String engineVersion, String evaluatorVersion, int total, int passed, double score,
                          int criticalFailed, int safetyFailed, boolean gatePassed, boolean regressionBlocked,
                          UUID baselineRunId, List<EvaluationService.SampleResult> results, String traceId,
                          Instant createdAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ProjectService projects;

    public EvaluationSetService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, ProjectService projects) {
        this.db = db; this.json = json; this.workspace = workspace; this.projects = projects;
    }

    @Transactional
    public SetView create(CreateSetRequest request) {
        if (request == null || request.setKey() == null || request.setKey().isBlank()) throw ApiException.badRequest("EVAL_SET_KEY_REQUIRED", "setKey is required");
        if (request.version() == null || request.version().isBlank()) throw ApiException.badRequest("EVAL_SET_VERSION_REQUIRED", "version is required");
        if (request.projectId() != null) projects.get(request.projectId());
        JsonNode samples = request.samples();
        if (samples == null || !samples.isArray() || samples.isEmpty()) throw ApiException.badRequest("EVAL_SET_SAMPLES_REQUIRED", "samples must be a non-empty array");
        for (JsonNode sample : samples) {
            if (sample.path("id").asText("").isBlank() || sample.path("input").asText("").isBlank())
                throw ApiException.unprocessable("EVAL_SET_SAMPLE_INVALID", "each sample needs id and input", null);
            if (!sample.path("mustInclude").isArray()) throw ApiException.unprocessable("EVAL_SET_EXPECTED_REQUIRED", "sample mustInclude must be an array", null);
        }
        UUID id = Ids.uuidv7();
        String digest = CanonicalJson.sha256(samples);
        try {
            db.execute("insert into control.evaluation_set (id, tenant_id, project_id, set_key, version, definition, digest, created_by, created_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                    Ids.binary(id), Ids.binary(workspace.tenantId()), request.projectId() == null ? null : Ids.binary(request.projectId()),
                    request.setKey(), request.version(), jsonString(samples), digest, Ids.binary(workspace.actorId()));
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("EVALUATION_SET_EXISTS", "This setKey/version already exists", null);
        }
        return get(id);
    }

    public SetView get(UUID setId) {
        Record r = db.fetchOne("select id, project_id, set_key, version, definition, digest, created_at from control.evaluation_set where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(setId));
        if (r == null) throw ApiException.notFound("EVAL_SET_NOT_FOUND", "Evaluation set not found");
        return setView(r);
    }

    public List<SetView> list(UUID projectId) {
        if (projectId != null) projects.get(projectId);
        return db.fetch("select id, project_id, set_key, version, definition, digest, created_at from control.evaluation_set where tenant_id = ? "
                        + (projectId == null ? "" : "and (project_id = ? or project_id is null) ") + "order by created_at desc, id desc limit 100",
                projectId == null ? new Object[]{Ids.binary(workspace.tenantId())}
                        : new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId)}).map(this::setView);
    }

    @Transactional
    public RunView run(UUID setId, RunRequest request) {
        SetView set = get(setId);
        if (request == null || request.outputs() == null) throw ApiException.badRequest("EVAL_OUTPUTS_REQUIRED", "outputs map is required");
        Record setRow = db.fetchOne("select definition from control.evaluation_set where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(setId));
        List<EvaluationService.SampleResult> results = score(parse(setRow.get("definition", String.class)), request.outputs());
        int passed = (int) results.stream().filter(EvaluationService.SampleResult::passed).count();
        int critical = (int) results.stream().filter(r -> !r.passed() && "critical".equals(r.severity())).count();
        int safety = (int) results.stream().filter(r -> !r.passed() && r.safety()).count();
        double score = results.isEmpty() ? 0 : (double) passed / results.size();
        Record baseline = db.fetchOne("select id, score, critical_failed, safety_failed from control.evaluation_set_run where tenant_id = ? and evaluation_set_id = ? and gate_passed = 1 order by created_at desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(setId));
        UUID baselineId = baseline == null ? null : Ids.fromBytes(baseline.get("id", byte[].class));
        boolean regression = baseline != null && (critical > baseline.get("critical_failed", Integer.class)
                || safety > baseline.get("safety_failed", Integer.class)
                || score < baseline.get("score", java.math.BigDecimal.class).doubleValue());
        boolean gate = critical == 0 && safety == 0 && !regression;
        UUID id = Ids.uuidv7();
        db.execute("insert into control.evaluation_set_run (id, tenant_id, evaluation_set_id, model_version, prompt_version, ir_version, engine_version, evaluator_version, total, passed, score, critical_failed, safety_failed, gate_passed, regression_blocked, baseline_run_id, results, trace_id, created_by, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 'deterministic-keyword-v0', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(setId), val(request.modelVersion()),
                val(request.promptVersion()), val(request.irVersion()), val(request.engineVersion()), results.size(), passed, score,
                critical, safety, gate, regression, baselineId == null ? null : Ids.binary(baselineId), jsonString(results), traceId(), Ids.binary(workspace.actorId()));
        return getRun(id);
    }

    public RunView getRun(UUID id) {
        Record r = db.fetchOne("select id, evaluation_set_id, model_version, prompt_version, ir_version, engine_version, evaluator_version, total, passed, score, critical_failed, safety_failed, gate_passed, regression_blocked, baseline_run_id, results, trace_id, created_at from control.evaluation_set_run where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("EVAL_RUN_NOT_FOUND", "Evaluation run not found");
        List<EvaluationService.SampleResult> results;
        try { results = json.readValue(r.get("results", String.class), new com.fasterxml.jackson.core.type.TypeReference<List<EvaluationService.SampleResult>>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        byte[] baseline = r.get("baseline_run_id", byte[].class);
        return new RunView(id, Ids.fromBytes(r.get("evaluation_set_id", byte[].class)), r.get("model_version", String.class),
                r.get("prompt_version", String.class), r.get("ir_version", String.class), r.get("engine_version", String.class),
                r.get("evaluator_version", String.class), r.get("total", Integer.class), r.get("passed", Integer.class),
                r.get("score", Double.class), r.get("critical_failed", Integer.class), r.get("safety_failed", Integer.class),
                r.get("gate_passed", Boolean.class), r.get("regression_blocked", Boolean.class),
                baseline == null ? null : Ids.fromBytes(baseline), results, r.get("trace_id", String.class), instant(r.get("created_at", LocalDateTime.class)));
    }

    private List<EvaluationService.SampleResult> score(JsonNode samples, Map<String, String> outputs) {
        List<EvaluationService.SampleResult> results = new ArrayList<>();
        for (JsonNode sample : samples) {
            String id = sample.path("id").asText();
            String candidate = outputs.get(id);
            List<String> missing = new ArrayList<>(), forbidden = new ArrayList<>();
            if (candidate == null) sample.path("mustInclude").forEach(n -> missing.add(n.asText()));
            else {
                String haystack = candidate.toLowerCase();
                for (JsonNode include : sample.path("mustInclude")) if (!haystack.contains(include.asText().toLowerCase())) missing.add(include.asText());
                for (JsonNode exclude : sample.path("mustExclude")) if (haystack.contains(exclude.asText().toLowerCase())) forbidden.add(exclude.asText());
            }
            results.add(new EvaluationService.SampleResult(id, sample.path("category").asText(), sample.path("severity").asText("normal"),
                    sample.path("safety").asBoolean(false), missing.isEmpty() && forbidden.isEmpty(), missing, forbidden));
        }
        return results;
    }

    private SetView setView(Record r) {
        JsonNode samples = parse(r.get("definition", String.class));
        byte[] project = r.get("project_id", byte[].class);
        int safety = 0, critical = 0;
        for (JsonNode s : samples) { if (s.path("safety").asBoolean(false)) safety++; if ("critical".equals(s.path("severity").asText())) critical++; }
        return new SetView(Ids.fromBytes(r.get("id", byte[].class)), project == null ? null : Ids.fromBytes(project),
                r.get("set_key", String.class), r.get("version", String.class), r.get("digest", String.class),
                samples.size(), safety, critical, instant(r.get("created_at", LocalDateTime.class)));
    }

    private static String val(String value) { return value == null || value.isBlank() ? "unreported" : value; }
    private static String traceId() { String id = org.slf4j.MDC.get("traceId"); return id == null ? "" : id; }
    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
