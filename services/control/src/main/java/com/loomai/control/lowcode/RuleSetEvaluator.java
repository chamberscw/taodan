package com.loomai.control.lowcode;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Decision-table runtime for the v1 RuleSet IR (LMA-LC-010 §6). */
@Component
public class RuleSetEvaluator {
    private final ObjectMapper json;
    private final ConditionEvaluator conditionEvaluator;

    public RuleSetEvaluator(ObjectMapper json, ConditionEvaluator conditionEvaluator) {
        this.json = json;
        this.conditionEvaluator = conditionEvaluator;
    }

    public RuleEvaluationResult evaluate(JsonNode documentBody, Map<String, Object> inputs) {
        JsonNode spec = documentBody.get("spec");
        if (spec == null || !spec.isObject()) throw new IllegalArgumentException("RuleSet.spec is missing");
        String hitPolicy = spec.path("hitPolicy").asText("");
        if (!List.of("unique", "first", "collect").contains(hitPolicy)) {
            throw new IllegalArgumentException("Unsupported hitPolicy: " + hitPolicy);
        }
        ObjectNode context = json.createObjectNode();
        ObjectNode inputNode = json.createObjectNode();
        if (inputs != null) {
            // Explicitly place NullNode for null values: global NON_NULL inclusion would drop map null entries in valueToTree.
            for (Map.Entry<String, Object> entry : inputs.entrySet()) {
                inputNode.set(entry.getKey(), entry.getValue() == null ? json.nullNode() : json.valueToTree(entry.getValue()));
            }
        }
        context.set("inputs", inputNode);

        List<JsonNode> matched = new ArrayList<>();
        JsonNode rows = spec.get("rows");
        if (rows != null && rows.isArray()) {
            for (JsonNode row : rows) {
                if (matches(row.get("conditions"), context)) matched.add(row);
            }
        } else if (spec.has("expression")) {
            if (conditionEvaluator.test(spec.get("expression"), context)) {
                matched.add(json.createObjectNode().set("id", json.getNodeFactory().textNode("expression")));
            }
        }

        List<String> ids = matched.stream().map(r -> r.path("id").asText()).toList();
        List<JsonNode> selected = switch (hitPolicy) {
            case "first" -> matched.isEmpty() ? List.of() : List.of(matched.get(0));
            case "unique", "collect" -> matched;
            default -> List.of();
        };
        ArrayNode outcomeArray = json.createArrayNode();
        for (JsonNode row : selected) {
            outcomeArray.add(row.get("outcomes") == null ? json.createObjectNode() : row.get("outcomes"));
        }
        List<Map<String, Object>> outcomes = json.convertValue(
                outcomeArray, new TypeReference<List<Map<String, Object>>>() {});
        boolean conflict = "unique".equals(hitPolicy) && matched.size() > 1;
        return new RuleEvaluationResult(hitPolicy, ids, outcomes, conflict);
    }

    private boolean matches(JsonNode rowConditions, JsonNode context) {
        if (rowConditions == null || !rowConditions.isArray()) return true;
        for (JsonNode condition : rowConditions) {
            if (!conditionEvaluator.test(buildExpression(condition), context)) return false;
        }
        return true;
    }

    /** Convert a decision-table cell into the common ConditionExpr AST for one evaluator. */
    private JsonNode buildExpression(JsonNode condition) {
        String op = conditionsText(condition, "op");
        String input = conditionsText(condition, "input");
        ObjectNode expr = json.createObjectNode();
        expr.put("op", op);
        ObjectNode left = json.createObjectNode();
        left.put("var", "inputs." + input);
        JsonNode value = condition.get("value");
        switch (op) {
            case "isNull", "notNull" -> expr.set("value", left);
            case "in" -> {
                expr.set("left", left);
                ArrayNode values = json.createArrayNode();
                if (value != null && value.isArray()) {
                    for (JsonNode item : value) values.add(item);
                } else if (value != null && value.isTextual()) {
                    for (String part : value.asText().split(",")) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) values.add(trimmed);
                    }
                } else if (value != null && !value.isNull()) {
                    values.add(value);
                }
                expr.set("values", values);
            }
            case "eq", "ne", "gt", "gte", "lt", "lte" -> {
                expr.set("left", left);
                ObjectNode literal = json.createObjectNode();
                literal.set("lit", value == null ? json.nullNode() : value);
                expr.set("right", literal);
            }
            default -> throw new IllegalArgumentException("Unsupported rule condition op: " + op);
        }
        return expr;
    }

    private String conditionsText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException("Rule condition." + field + " must be a string");
        }
        return value.asText();
    }
}
