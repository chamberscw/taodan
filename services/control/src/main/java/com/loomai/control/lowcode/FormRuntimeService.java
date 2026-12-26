package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Form runtime preview from the accepted FormDef JSON. It intentionally
 * implements only the v1 field subset + ConditionExpr; security enforcement
 * still belongs to PermissionPolicy (not a UI `visibleWhen`).
 */
@Service
public class FormRuntimeService {
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;
    private final ConditionEvaluator conditions;
    private final RuleSetEvaluator rules;

    public FormRuntimeService(ArtifactRepository artifacts, WorkspaceContext workspace, ObjectMapper json,
                              ConditionEvaluator conditions, RuleSetEvaluator rules) {
        this.artifacts = artifacts;
        this.workspace = workspace;
        this.json = json;
        this.conditions = conditions;
        this.rules = rules;
    }

    public FormEvaluationResult evaluate(java.util.UUID artifactId, FormEvaluationRequest request) {
        ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), artifactId)
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found"));
        if (!"form".equals(artifact.kind())) {
            throw ApiException.unprocessable("NOT_A_FORM", "Artifact is not a FormDef", null);
        }
        return evaluateContent(artifact.content(), request, artifact.projectId());
    }

    /** Release-pinned runtime validation; same evaluation semantics as the designer preview. */
    public FormEvaluationResult evaluateContent(JsonNode content, FormEvaluationRequest request, java.util.UUID projectId) {
        JsonNode spec = content.path("spec");
        JsonNode fields = spec.get("fields");
        if (fields == null || !fields.isArray()) {
            throw ApiException.unprocessable("FORM_FIELDS_MISSING", "FormDef.spec.fields must exist", null);
        }
        Map<String, Object> values = request.values() == null ? Map.of() : request.values();
        ObjectNode context = json.createObjectNode();
        ObjectNode formContext = json.createObjectNode();
        for (JsonNode field : fields) {
            String key = field.path("key").asText();
            formContext.set(key, values.containsKey(key) ? json.valueToTree(values.get(key)) : json.nullNode());
        }
        context.set("form", formContext);
        context.set("process", json.valueToTree(request.processVariables() == null
                ? Map.of() : request.processVariables()));
        context.set("actor", json.valueToTree(request.actor() == null
                ? Map.of("id", "", "roleIds", List.of()) : request.actor()));

        List<FormEvaluationResult.FieldState> states = new ArrayList<>();
        for (JsonNode field : fields) {
            String id = field.path("id").asText();
            String key = field.path("key").asText();
            boolean visible = !field.has("visibleWhen") || condition(field.get("visibleWhen"), context, false);
            boolean readOnly = field.has("readOnlyWhen") && condition(field.get("readOnlyWhen"), context, true);
            boolean required = field.path("required").asBoolean(false)
                    || (field.has("requiredWhen") && condition(field.get("requiredWhen"), context, false));
            List<String> errors = new ArrayList<>();
            if (visible && !readOnly) validateField(field, values.get(key), context, errors, projectId);
            states.add(new FormEvaluationResult.FieldState(id, key, visible, readOnly, required, errors));
        }
        return new FormEvaluationResult(states.stream().allMatch(state -> state.errors().isEmpty()), states);
    }

    private boolean condition(JsonNode expression, ObjectNode context, boolean fallback) {
        try {
            return conditions.test(expression, context);
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private void validateField(JsonNode field, Object raw, ObjectNode context, List<String> errors,
                               java.util.UUID projectId) {
        String key = field.path("key").asText();
        JsonNode value = raw == null ? json.nullNode() : json.valueToTree(raw);
        boolean required = field.path("required").asBoolean(false)
                || (field.has("requiredWhen") && condition(field.get("requiredWhen"), context, false));
        if (isEmpty(value)) {
            if (required) errors.add("REQUIRED:" + key);
            return;
        }
        String type = field.path("type").asText();
        switch (type) {
            case "text", "textarea" -> validateText(field, value, errors, key);
            case "number" -> validateNumber(field, value, errors, key);
            case "currency" -> validateCurrency(field, value, errors, key);
            case "date" -> validateDate(field, value, errors, key);
            case "select" -> validateSelect(field, value, errors, key);
            case "user", "department" -> validateStringOrArray(value, errors, key, type, field.path("multiple").asBoolean());
            case "attachment" -> validateStringOrArray(value, errors, key, type, true);
            default -> errors.add("UNSUPPORTED_FIELD_TYPE:" + key);
        }
        validateValidators(field, context, errors, projectId);
    }

    private void validateText(JsonNode field, JsonNode value, List<String> errors, String key) {
        if (!value.isTextual()) {
            errors.add("TYPE:text:" + key);
            return;
        }
        String text = value.asText();
        int length = text.codePointCount(0, text.length());
        if (field.has("minLength") && length < field.get("minLength").asInt()) errors.add("MIN_LENGTH:" + key);
        if (field.has("maxLength") && length > field.get("maxLength").asInt()) errors.add("MAX_LENGTH:" + key);
        if (field.has("pattern")) {
            try {
                if (!Pattern.compile(field.get("pattern").asText()).matcher(text).matches()) {
                    errors.add("PATTERN:" + key);
                }
            } catch (PatternSyntaxException e) {
                errors.add("PATTERN_INVALID:" + key);
            }
        }
    }

    private void validateNumber(JsonNode field, JsonNode value, List<String> errors, String key) {
        if (!value.isNumber()) {
            errors.add("TYPE:number:" + key);
            return;
        }
        BigDecimal number = value.decimalValue();
        if (field.has("min") && number.compareTo(new BigDecimal(field.get("min").asText())) < 0) errors.add("MIN:" + key);
        if (field.has("max") && number.compareTo(new BigDecimal(field.get("max").asText())) > 0) errors.add("MAX:" + key);
    }

    private void validateCurrency(JsonNode field, JsonNode value, List<String> errors, String key) {
        if (!value.isTextual() && !value.isNumber()) {
            errors.add("TYPE:currency:" + key);
            return;
        }
        try {
            BigDecimal number = new BigDecimal(value.asText());
            if (field.has("min") && number.compareTo(new BigDecimal(field.get("min").asText())) < 0) errors.add("MIN:" + key);
            if (field.has("max") && number.compareTo(new BigDecimal(field.get("max").asText())) > 0) errors.add("MAX:" + key);
        } catch (NumberFormatException e) {
            errors.add("TYPE:currency:" + key);
        }
    }

    private void validateDate(JsonNode field, JsonNode value, List<String> errors, String key) {
        if (!value.isTextual()) {
            errors.add("TYPE:date:" + key);
            return;
        }
        try {
            LocalDate date = LocalDate.parse(value.asText());
            if (field.has("min") && date.isBefore(LocalDate.parse(field.get("min").asText()))) errors.add("MIN:" + key);
            if (field.has("max") && date.isAfter(LocalDate.parse(field.get("max").asText()))) errors.add("MAX:" + key);
        } catch (java.time.format.DateTimeParseException e) {
            errors.add("TYPE:date:" + key);
        }
    }

    private void validateSelect(JsonNode field, JsonNode value, List<String> errors, String key) {
        boolean multiple = field.path("multiple").asBoolean(false);
        List<JsonNode> values = valuesOf(value, multiple, errors, key);
        for (JsonNode candidate : values) {
            boolean found = false;
            for (JsonNode option : field.path("options")) {
                if (option.path("value").asText().equals(candidate.asText())) {
                    found = true;
                    if (option.path("disabled").asBoolean(false)) errors.add("OPTION_DISABLED:" + key);
                }
            }
            if (!found) errors.add("OPTION_UNKNOWN:" + key);
        }
    }

    private void validateStringOrArray(JsonNode value, List<String> errors, String key, String type, boolean multiple) {
        valuesOf(value, multiple, errors, key);
        if (!multiple && !value.isTextual()) errors.add("TYPE:" + type + ":" + key);
    }

    private List<JsonNode> valuesOf(JsonNode value, boolean multiple, List<String> errors, String key) {
        if (multiple) {
            if (!value.isArray()) {
                errors.add("TYPE:multiple:" + key);
                return List.of();
            }
            List<JsonNode> values = new ArrayList<>();
            value.forEach(values::add);
            return values;
        }
        return List.of(value);
    }

    private void validateValidators(JsonNode field, ObjectNode context, List<String> errors,
                                    java.util.UUID projectId) {
        JsonNode validators = field.get("validators");
        if (validators == null || !validators.isArray()) return;
        for (JsonNode validator : validators) {
            boolean passed;
            try {
                if (validator.has("expr")) {
                    passed = conditions.test(validator.get("expr"), context);
                } else if (validator.has("ruleRef")) {
                    passed = ruleValidatorPasses(validator.get("ruleRef").asText(), context, projectId);
                } else {
                    passed = true;
                }
            } catch (RuntimeException e) {
                passed = false;
            }
            if (!passed) errors.add(validator.path("code").asText(
                    validator.path("message").asText("VALIDATOR:" + field.path("key").asText())));
        }
    }

    private boolean ruleValidatorPasses(String ruleKey, ObjectNode context, java.util.UUID projectId) {
        ArtifactDetail rule = artifacts.findByKey(workspace.tenantId(), projectId, "rule", ruleKey).orElse(null);
        if (rule == null) throw new IllegalArgumentException("RuleSet not found: " + ruleKey);
        Map<String, Object> inputs = json.convertValue(context.get("form"),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        RuleEvaluationResult result = rules.evaluate(rule.content(), inputs);
        if (result.conflict() || result.outcomes().isEmpty()) return false;
        for (Map<String, Object> outcome : result.outcomes()) {
            for (Object value : outcome.values()) {
                if (value instanceof Boolean bool) return bool;
            }
        }
        return true;
    }

    private boolean isEmpty(JsonNode value) {
        return value == null || value.isNull() || value.isMissingNode()
                || (value.isTextual() && value.asText().isEmpty())
                || (value.isArray() && value.isEmpty());
    }
}
