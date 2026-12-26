package com.loomai.control.lowcode;

import java.util.List;
import java.util.Map;

public record PermissionEvaluationResult(
        boolean allowed,
        List<String> matchedGrantIds,
        Map<String, String> fieldAccess,
        Map<String, String> fieldMask
) {}
