package com.loomai.control.project;

import java.time.Instant;
import java.util.UUID;

public record Project(
        UUID id,
        String name,
        String description,
        String status,
        long draftRevision,
        UUID activeReleaseId,
        Instant createdAt,
        Instant updatedAt
) {}
