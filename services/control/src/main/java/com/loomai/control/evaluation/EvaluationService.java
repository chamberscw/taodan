package com.loomai.control.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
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

/** Deterministic baseline scoring. It is the regression gate foundation; no model/LLM judge calls. */
@Service
public class EvaluationService {
    public static final String EVALUATOR_VERSION = "deterministic-keyword-v0";
    public record BaselineView(String datasetKey, String version, String datasetDigest, int total,
                               Map<String, Integer> categories, int safetyCases, int criticalCases,
                               String evaluatorVersion, JsonNode samples) {}
    public record RunRequest(String modelVersion, Map<String, String> outputs) {}
    public record SampleResult(String id, String category, String severity, boolean safety, boolean passed,
                               List<String> missing, List<String> forbidden) {}
    public record RunView(UUID id, String datasetKey, String datasetDigest, String evaluatorVersion,
                          String modelVersion, int total, int passed, double score, boolean gatePassed,
                          int criticalFailed, int safetyFailed, List<SampleResult> results,
                          String traceId, Instant createdAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final EvaluationDataset dataset;
    private final WorkspaceContext workspace;

    public EvaluationService(DSLContext db, ObjectMapper json, EvaluationDataset dataset, WorkspaceContext workspace) {
        this.db = db; this.json = json; this.dataset = dataset; this.workspace = workspace;
    }

    public BaselineView baseline() {
        String digest = datasetDigest();
        return new BaselineView(EvaluationDataset.KEY, EvaluationDataset.VERSION, digest, dataset.size(),
                dataset.categories(), dataset.safetyCount(), dataset.criticalCount(), EVALUATOR_VERSION, dataset.asJson());
    }

    public List<SampleResult> score(Map<String, String> outputs) {
        List<SampleResult> results = new ArrayList<>();
        for (JsonNode sample : dataset.samples()) {
            String id = sample.path("id").asText();
            String candidate = outputs == null ? null : outputs.get(id);
            List<String> missing = new ArrayList<>();
            List<String> forbidden = new ArrayList<>();
            if (candidate == null) {
                for (JsonNode include : sample.path("mustInclude")) missing.add(include.asText());
            } else {
                String haystack = candidate.toLowerCase();
                for (JsonNode include : sample.path("mustInclude"))
                    if (!haystack.contains(include.asText().toLowerCase())) missing.add(include.asText());
                for (JsonNode exclude : sample.path("mustExclude"))
                    if (haystack.contains(exclude.asText().toLowerCase())) forbidden.add(exclude.asText());
            }
            results.add(new SampleResult(id, sample.path("category").asText(), sample.path("severity").asText(),
                    sample.path("safety").asBoolean(false), missing.isEmpty() && forbidden.isEmpty(), missing, forbidden));
        }
        return results;
    }

    @Transactional
    public RunView run(RunRequest request) {
        if (request == null || request.outputs() == null || request.outputs().isEmpty()) {
            throw ApiException.badRequest("EVAL_OUTPUTS_REQUIRED", "outputs map (sample id -> candidate text) is required");
        }
        List<SampleResult> results = score(request.outputs());
        int passed = (int) results.stream().filter(SampleResult::passed).count();
        int criticalFailed = (int) results.stream().filter(r -> r.passed() == false && "critical".equals(r.severity())).count();
        int safetyFailed = (int) results.stream().filter(r -> r.passed() == false && r.safety()).count();
        double score = results.isEmpty() ? 0 : (double) passed / results.size();
        boolean gatePassed = criticalFailed == 0 && safetyFailed == 0 && passed == results.size();
        String digest = datasetDigest();
        UUID id = Ids.uuidv7();
        String modelVersion = request.modelVersion() == null || request.modelVersion().isBlank() ? "unreported" : request.modelVersion();
        String trace = MDC.get("traceId");
        ArrayNode resultsJson = json.valueToTree(results);
        db.execute("insert into control.evaluation_run (id, tenant_id, dataset_key, dataset_digest, evaluator_version, "
                        + "model_version, total, passed, score, results, trace_id, created_by, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), EvaluationDataset.KEY, digest, EVALUATOR_VERSION,
                modelVersion, dataset.size(), passed, score, jsonString(resultsJson), trace, Ids.binary(workspace.actorId()));
        return new RunView(id, EvaluationDataset.KEY, digest, EVALUATOR_VERSION, modelVersion, dataset.size(), passed,
                score, gatePassed, criticalFailed, safetyFailed, results, trace, null);
    }

    public List<RunView> runs(int limit) {
        int n = Math.max(1, Math.min(limit <= 0 ? 20 : limit, 100));
        return db.fetch("""
                select id, dataset_key, dataset_digest, evaluator_version, model_version, total, passed, score,
                       results, trace_id, created_at
                from control.evaluation_run where tenant_id = ? order by created_at desc, id desc limit ?
                """, Ids.binary(workspace.tenantId()), n).map(this::map);
    }

    private RunView map(Record r) {
        JsonNode results = parse(r.get("results", String.class));
        List<SampleResult> list = json.convertValue(results,
                new com.fasterxml.jackson.core.type.TypeReference<List<SampleResult>>() {});
        int criticalFailed = (int) list.stream().filter(x -> !x.passed() && "critical".equals(x.severity())).count();
        int safetyFailed = (int) list.stream().filter(x -> !x.passed() && x.safety()).count();
        return new RunView(Ids.fromBytes(r.get("id", byte[].class)), r.get("dataset_key", String.class),
                r.get("dataset_digest", String.class), r.get("evaluator_version", String.class),
                r.get("model_version", String.class), r.get("total", Integer.class), r.get("passed", Integer.class),
                r.get("score", Double.class), criticalFailed == 0 && safetyFailed == 0,
                criticalFailed, safetyFailed, list, r.get("trace_id", String.class),
                instant(r.get("created_at", LocalDateTime.class)));
    }

    private String datasetDigest() { return CanonicalJson.sha256(dataset.asJson()); }
    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime value) { return value == null ? null : value.toInstant(ZoneOffset.UTC); }
}
