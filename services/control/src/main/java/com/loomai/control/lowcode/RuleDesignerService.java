package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class RuleDesignerService {
    private final RuleDesignValidator validator;
    private final RuleSetEvaluator evaluator;
    private final com.fasterxml.jackson.databind.ObjectMapper json;

    public RuleDesignerService(RuleDesignValidator validator, RuleSetEvaluator evaluator,
                               com.fasterxml.jackson.databind.ObjectMapper json) {
        this.validator = validator; this.evaluator = evaluator; this.json = json;
    }

    public RuleSetEvaluatorResult evaluateCandidate(JsonNode document, Map<String, Object> inputs) {
        var result = validator.validate(document);
        if (!result.valid()) return new RuleSetEvaluatorResult(false, result, null, null);
        try {
            java.util.Map<String, Object> normalized = new java.util.LinkedHashMap<>();
            for (var input : document.path("spec").path("inputs")) {
                String key = input.path("key").asText("");
                if (!key.isBlank()) normalized.put(key, null);
            }
            if (inputs != null) normalized.putAll(inputs);
            RuleEvaluationResult evaluation = evaluator.evaluate(document, normalized);
            return new RuleSetEvaluatorResult(true, result, evaluation, null);
        } catch (RuntimeException e) {
            return new RuleSetEvaluatorResult(false, result, null, e.getMessage());
        }
    }

    public record RuleSetEvaluatorResult(boolean valid, RuleDesignValidator.Result design, RuleEvaluationResult evaluation, String error) {}
}
