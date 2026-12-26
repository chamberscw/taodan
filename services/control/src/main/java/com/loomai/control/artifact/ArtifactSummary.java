package com.loomai.control.artifact;

import java.time.Instant;
import java.util.UUID;

public record ArtifactSummary(
        UUID id,
        String kind,
        String artifactKey,
        Integer revisionNo,
        String digest,
        Instant updatedAt
) {}
