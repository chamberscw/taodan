package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class RuleDesignerController {
    private final RuleDesignValidator validator;
    private final RuleDesignerService designer;

    public RuleDesignerController(RuleDesignValidator validator, RuleDesignerService designer) {
        this.validator = validator; this.designer = designer;
    }

    public record CandidateRuleRequest(JsonNode document, Map<String, Object> inputs) {}

    @PostMapping("/v1/lowcode/rules/validate")
    public RuleDesignValidator.Result validate(@RequestBody JsonNode document) { return validator.validate(document); }

    @PostMapping("/v1/lowcode/rules/evaluate-candidate")
    public RuleDesignerService.RuleSetEvaluatorResult evaluateCandidate(@RequestBody CandidateRuleRequest request) {
        return designer.evaluateCandidate(request.document(), request.inputs());
    }
}
