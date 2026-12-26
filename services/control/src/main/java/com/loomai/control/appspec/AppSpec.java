package com.loomai.control.appspec;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record AppSpec(
        UUID id,
        UUID projectId,
        UUID requirementId,
        int versionNo,
        String status,
        JsonNode content,
        String digest,
        UUID confirmedBy,
        Instant confirmedAt,
        Integer supersededByVersionNo,
        UUID createdBy,
        Instant createdAt
) {}
