package com.loomai.control.lowcode;

import java.util.List;
import java.util.Map;

public record RuleEvaluationResult(
        String hitPolicy,
        List<String> matchedRowIds,
        List<Map<String, Object>> outcomes,
        boolean conflict
) {}
