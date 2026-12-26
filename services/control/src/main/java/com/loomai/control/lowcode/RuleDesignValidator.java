package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.loomai.control.common.CanonicalJson;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * FR-03-03 rule-table design checks. Complements the runtime evaluator with
 * duplicate-column, empty-condition, type-mismatch and unreachable-row hints.
 */
@Component
public class RuleDesignValidator {
    private static final Set<String> OPS = Set.of("eq", "ne", "gt", "gte", "lt", "lte", "in", "isNull", "notNull");
    private static final Set<String> TYPES = Set.of("text", "textarea", "number", "currency", "date", "select", "user", "department", "attachment", "boolean");

    public record Finding(String gate, String code, String severity, String path, String message) {}
    public record Result(boolean valid, List<Finding> findings) {}

    public Result validate(JsonNode doc) {
        List<Finding> findings = new ArrayList<>();
        if (doc == null || !"RuleSet".equals(doc.path("kind").asText())) {
            findings.add(new Finding("G0", "RULE_KIND_INVALID", "error", "/kind", "kind must be RuleSet"));
            return new Result(false, findings);
        }
        if (!"loom.dev/v1".equals(doc.path("apiVersion").asText())) findings.add(new Finding("G0", "RULE_APIVERSION_INVALID", "error", "/apiVersion", "apiVersion must be loom.dev/v1"));
        JsonNode spec = doc.get("spec");
        if (spec == null || !spec.isObject()) { findings.add(new Finding("G0", "RULE_SPEC_MISSING", "error", "/spec", "RuleSet.spec is required")); return new Result(false, findings); }
        if (!Set.of("unique", "first", "collect").contains(spec.path("hitPolicy").asText()))
            findings.add(new Finding("G0", "RULE_HIT_POLICY_INVALID", "error", "/spec/hitPolicy", "hitPolicy must be unique / first / collect"));
        Map<String, String> inputTypes = new HashMap<>();
        int i = 0;
        for (JsonNode input : spec.path("inputs")) {
            String key = input.path("key").asText(""), type = input.path("type").asText("");
            if (key.isBlank()) findings.add(new Finding("G0", "RULE_INPUT_KEY_REQUIRED", "error", "/spec/inputs/" + i + "/key", "input key is required"));
            else if (inputTypes.put(key, type) != null) findings.add(new Finding("G2", "RULE_INPUT_KEY_DUPLICATE", "error", "/spec/inputs/" + i + "/key", "duplicate input column " + key));
            if (!TYPES.contains(type)) findings.add(new Finding("G0", "RULE_INPUT_TYPE_UNKNOWN", "error", "/spec/inputs/" + i + "/type", "unknown input type " + type));
            i++;
        }
        if (inputTypes.isEmpty()) findings.add(new Finding("G0", "RULE_INPUTS_REQUIRED", "error", "/spec/inputs", "at least one input is required"));
        Set<String> outputKeys = new HashSet<>();
        i = 0;
        for (JsonNode output : spec.path("outputs")) {
            String key = output.path("key").asText("");
            if (key.isBlank() || !outputKeys.add(key)) findings.add(new Finding("G2", "RULE_OUTPUT_KEY_DUPLICATE", "error", "/spec/outputs/" + i + "/key", "output key must be non-empty and unique"));
            i++;
        }
        if (outputKeys.isEmpty()) findings.add(new Finding("G0", "RULE_OUTPUTS_REQUIRED", "error", "/spec/outputs", "at least one output is required"));
        JsonNode rows = spec.get("rows");
        Set<String> rowIds = new HashSet<>();
        Set<String> conditionDigests = new HashSet<>();
        if (rows == null || !rows.isArray() || rows.isEmpty()) findings.add(new Finding("G0", "RULE_ROWS_REQUIRED", "error", "/spec/rows", "at least one row is required"));
        else {
            i = 0;
            for (JsonNode row : rows) {
                String path = "/spec/rows/" + i;
                String id = row.path("id").asText("");
                if (id.isBlank()) findings.add(new Finding("G0", "RULE_ROW_ID_REQUIRED", "error", path + "/id", "row id is required"));
                else if (!rowIds.add(id)) findings.add(new Finding("G2", "RULE_ROW_ID_DUPLICATE", "error", path + "/id", "duplicate row id " + id));
                if (!row.path("outcomes").isObject()) findings.add(new Finding("G0", "RULE_OUTCOMES_REQUIRED", "error", path + "/outcomes", "outcomes must be an object"));
                else for (String key : outputKeys) if (!row.path("outcomes").has(key)) findings.add(new Finding("G2", "RULE_OUTCOME_MISSING", "warning", path + "/outcomes/" + key, "row is missing output column " + key));
                JsonNode conditions = row.get("conditions");
                if (conditions == null || !conditions.isArray() || conditions.isEmpty()) {
                    findings.add(new Finding("G2", "RULE_ROW_CONDITION_EMPTY", "warning", path + "/conditions", "row has no condition; it matches every input"));
                } else {
                    String digest = CanonicalJson.sha256(conditions);
                    if (!conditionDigests.add(digest)) findings.add(new Finding("G2", "RULE_ROW_CONDITION_DUPLICATE", "warning", path + "/conditions", "same condition combination already exists on another row"));
                    checkConditions(conditions, inputTypes, path, findings);
                    checkContradiction(conditions, inputTypes, path, findings);
                }
                i++;
            }
        }
        boolean invalid = findings.stream().anyMatch(f -> !"warning".equals(f.severity()));
        return new Result(!invalid, findings);
    }

    private void checkConditions(JsonNode conditions, Map<String, String> inputTypes, String path, List<Finding> findings) {
        int c = 0;
        for (JsonNode condition : conditions) {
            String input = condition.path("input").asText(""), op = condition.path("op").asText("");
            String p = path + "/conditions/" + c;
            if (!inputTypes.containsKey(input)) findings.add(new Finding("G2", "RULE_CONDITION_INPUT_UNKNOWN", "error", p + "/input", "condition input is not declared: " + input));
            if (!OPS.contains(op)) findings.add(new Finding("G0", "RULE_CONDITION_OP_UNKNOWN", "error", p + "/op", "unknown condition operator " + op));
            boolean numericInput = Set.of("number", "currency").contains(inputTypes.get(input));
            if (Set.of("gt", "gte", "lt", "lte").contains(op) && (!numericInput || !numericValue(condition.get("value"))))
                findings.add(new Finding("G2", "RULE_TYPE_MISMATCH", "error", p, "ordering operator requires a numeric input and value"));
            if (numericInput && Set.of("eq", "ne", "in").contains(op) && condition.has("value") && !isNumericOrList(condition.get("value")))
                findings.add(new Finding("G2", "RULE_TYPE_MISMATCH", "error", p, "numeric input compared with a non-numeric value"));
            if (Set.of("isNull", "notNull").contains(op) && condition.has("value")) findings.add(new Finding("G2", "RULE_CONDITION_EXTRA_VALUE", "warning", p + "/value", "isNull/notNull does not use a value"));
            c++;
        }
    }

    private void checkContradiction(JsonNode conditions, Map<String, String> inputTypes, String path, List<Finding> findings) {
        Map<String, List<BigDecimal>> lows = new HashMap<>(), highs = new HashMap<>();
        for (JsonNode condition : conditions) {
            String input = condition.path("input").asText(""), op = condition.path("op").asText("");
            if (!Set.of("gt", "gte", "lt", "lte").contains(op) || !numericValue(condition.get("value"))) continue;
            BigDecimal v = new BigDecimal(condition.get("value").asText());
            if (Set.of("gt", "gte").contains(op)) lows.computeIfAbsent(input, k -> new ArrayList<>()).add(v);
            else highs.computeIfAbsent(input, k -> new ArrayList<>()).add(v);
        }
        for (String input : lows.keySet()) {
            BigDecimal maxLow = lows.get(input).stream().max(BigDecimal::compareTo).orElse(null);
            BigDecimal minHigh = highs.get(input) == null ? null : highs.get(input).stream().min(BigDecimal::compareTo).orElse(null);
            if (maxLow != null && minHigh != null && maxLow.compareTo(minHigh) >= 0) {
                boolean strict = conditionsContainStrict(conditions, input);
                if (maxLow.compareTo(minHigh) > 0 || strict)
                    findings.add(new Finding("G2", "RULE_ROW_UNREACHABLE", "warning", path + "/conditions", "numeric bounds make row unreachable for " + input));
            }
        }
    }

    private boolean conditionsContainStrict(JsonNode conditions, String input) {
        for (JsonNode condition : conditions) {
            if (input.equals(condition.path("input").asText()) && Set.of("gt", "lt").contains(condition.path("op").asText())) return true;
        }
        return false;
    }

    private boolean numericValue(JsonNode value) {
        if (value == null) return false;
        try { new BigDecimal(value.asText()); return true; } catch (RuntimeException e) { return false; }
    }

    private boolean isNumericOrList(JsonNode value) {
        if (value.isArray()) { for (JsonNode n : value) if (!numericValue(n)) return false; return true; }
        return numericValue(value);
    }
}
