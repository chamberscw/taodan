package com.loomai.control.lowcode;

import java.util.List;

public record FormEvaluationResult(boolean valid, List<FieldState> fields) {
    public record FieldState(
            String fieldId,
            String fieldKey,
            boolean visible,
            boolean readOnly,
            boolean required,
            List<String> errors
    ) {}
}
