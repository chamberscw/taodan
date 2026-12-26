package com.loomai.control.requirement;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Requirement(
        UUID id,
        UUID projectId,
        String sourceText,
        List<String> sourceAttachments,
        String status,
        Integer currentSpecVersion,
        Instant createdAt
) {}
