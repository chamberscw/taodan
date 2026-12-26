package com.loomai.control.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RequirementAnalysisView(
        UUID requirementId,
        String goal,
        List<String> roles,
        List<String> forms,
        List<String> processes,
        List<String> rules,
        int attachmentCount,
        List<Clarification> clarifications,
        Instant generatedAt
) {}
