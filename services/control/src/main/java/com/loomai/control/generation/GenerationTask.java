package com.loomai.control.generation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record GenerationTask(
        UUID id,
        UUID planId,
        String taskKey,
        int taskNo,
        String artifactKind,
        List<String> dependsOn,
        List<String> inputRefs,
        String expectedArtifactKey,
        String status,
        UUID artifactId,
        UUID revisionId,
        String message,
        Instant startedAt,
        Instant finishedAt,
        Instant createdAt
) {}
