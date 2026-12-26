package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * The v1 ConditionExpr evaluator (LMA-LC-010 §3). Strictly no scripts:
 * only the documented AST operators and variable / literal values are read.
 */
@Component
public class ConditionEvaluator {
    private final ObjectMapper json;

    public ConditionEvaluator(ObjectMapper json) {
        this.json = json;
    }

    public boolean test(JsonNode expression, JsonNode context) {
        if (expression == null || expression.isNull() || expression.isMissingNode()) {
            throw new IllegalArgumentException("ConditionExpr is missing");
        }
        String op = requiredText(expression, "op");
        return switch (op) {
            case "eq" -> equal(value(expression.get("left"), context), value(expression.get("right"), context));
            case "ne" -> !equal(value(expression.get("left"), context), value(expression.get("right"), context));
            case "gt" -> compare(value(expression.get("left"), context), value(expression.get("right"), context)) > 0;
            case "gte" -> compare(value(expression.get("left"), context), value(expression.get("right"), context)) >= 0;
            case "lt" -> compare(value(expression.get("left"), context), value(expression.get("right"), context)) < 0;
            case "lte" -> compare(value(expression.get("left"), context), value(expression.get("right"), context)) <= 0;
            case "in" -> in(value(expression.get("left"), context), expression.get("values"));
            case "isNull" -> isNullish(value(expression.get("value"), context));
            case "notNull" -> !isNullish(value(expression.get("value"), context));
            case "and" -> everyTrue(expression.get("args"), context);
            case "or" -> anyTrue(expression.get("args"), context);
            case "not" -> !test(expression.get("arg"), context);
            default -> throw new IllegalArgumentException("Unknown condition op: " + op);
        };
    }

    /** Resolve a ValueExpr without allowing method calls, scripts or implicit network access. */
    public JsonNode value(JsonNode valueExpr, JsonNode context) {
        if (valueExpr == null || !valueExpr.isObject()) {
            throw new IllegalArgumentException("ValueExpr must be an object");
        }
        if (valueExpr.has("var")) {
            String path = requiredText(valueExpr, "var");
            JsonNode current = context;
            for (String part : path.split("\\.")) {
                if (current == null || !current.isObject() || !current.has(part)) {
                    throw new IllegalArgumentException("Unknown condition variable: " + path);
                }
                current = current.get(part);
            }
            return current == null ? json.nullNode() : current;
        }
        if (valueExpr.has("lit")) return valueExpr.get("lit");
        throw new IllegalArgumentException("ValueExpr must have var or lit");
    }

    private boolean everyTrue(JsonNode args, JsonNode context) {
        if (args == null || !args.isArray() || args.size() < 2) {
            throw new IllegalArgumentException("and/or requires an array of at least 2 conditions");
        }
        for (JsonNode arg : args) if (!test(arg, context)) return false;
        return true;
    }

    private boolean anyTrue(JsonNode args, JsonNode context) {
        if (args == null || !args.isArray() || args.size() < 2) {
            throw new IllegalArgumentException("and/or requires an array of at least 2 conditions");
        }
        for (JsonNode arg : args) if (test(arg, context)) return true;
        return false;
    }

    private boolean in(JsonNode left, JsonNode values) {
        if (values == null || !values.isArray()) throw new IllegalArgumentException("in requires values[]");
        for (JsonNode candidate : values) if (equal(left, candidate)) return true;
        return false;
    }

    private boolean equal(JsonNode left, JsonNode right) {
        if (isNullish(left) || isNullish(right)) return isNullish(left) && isNullish(right);
        BigDecimal aNum = asDecimal(left);
        BigDecimal bNum = asDecimal(right);
        if (aNum != null && bNum != null) return aNum.compareTo(bNum) == 0;
        if (left.isBoolean() && right.isTextual() && isBooleanText(right.asText())) {
            return left.booleanValue() == Boolean.parseBoolean(right.asText());
        }
        if (right.isBoolean() && left.isTextual() && isBooleanText(left.asText())) {
            return Boolean.parseBoolean(left.asText()) == right.booleanValue();
        }
        if (left.isTextual() && right.isTextual()) return left.asText().equals(right.asText());
        return left.equals(right);
    }

    private int compare(JsonNode left, JsonNode right) {
        if (left == null || right == null || isNullish(left) || isNullish(right)) {
            throw new IllegalArgumentException("Cannot order null values");
        }
        BigDecimal aNum = asDecimal(left);
        BigDecimal bNum = asDecimal(right);
        if (aNum != null && bNum != null) return aNum.compareTo(bNum);
        if (left.isTextual() && right.isTextual()) return left.asText().compareTo(right.asText());
        throw new IllegalArgumentException("Incompatible comparison types: expected two numbers or two strings, got "
                + left.getNodeType() + " and " + right.getNodeType());
    }

    /** JSON number or numeric string -> BigDecimal; non-numeric values return null. */
    private BigDecimal asDecimal(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.decimalValue();
        if (node.isTextual()) return decimal(node.asText().trim());
        return null;
    }

    private boolean isBooleanText(String text) {
        return "true".equalsIgnoreCase(text) || "false".equalsIgnoreCase(text);
    }

    private BigDecimal decimal(String value) {
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean isNullish(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode();
    }

    private String requiredText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException(field + " must be a non-empty string");
        }
        return value.asText();
    }
}
