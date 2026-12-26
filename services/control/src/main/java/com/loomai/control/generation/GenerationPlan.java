package com.loomai.control.generation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record GenerationPlan(
        UUID id,
        UUID projectId,
        UUID appSpecId,
        int appSpecVersionNo,
        String status,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        List<GenerationTask> tasks
) {}
