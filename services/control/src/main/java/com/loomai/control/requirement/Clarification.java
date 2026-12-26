package com.loomai.control.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Clarification(
        UUID id,
        UUID requirementId,
        String code,
        String question,
        int impactScore,
        List<String> options,
        String reason,
        int roundNo,
        String status,
        String answer,
        String assumption,
        UUID answeredBy,
        Instant answeredAt,
        Instant createdAt
) {}
