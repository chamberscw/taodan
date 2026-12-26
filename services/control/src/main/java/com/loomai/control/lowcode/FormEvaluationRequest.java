package com.loomai.control.lowcode;

import java.util.List;
import java.util.Map;

public record FormEvaluationRequest(
        Map<String, Object> values,
        Map<String, Object> processVariables,
        Actor actor
) {
    public record Actor(String id, List<String> roleIds) {}
}
