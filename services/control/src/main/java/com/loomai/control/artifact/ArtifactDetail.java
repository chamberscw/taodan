package com.loomai.control.artifact;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record ArtifactDetail(
        UUID id,
        UUID projectId,
        String kind,
        String artifactKey,
        UUID revisionId,
        int revisionNo,
        String digest,
        JsonNode content,
        Instant createdAt
) {}
