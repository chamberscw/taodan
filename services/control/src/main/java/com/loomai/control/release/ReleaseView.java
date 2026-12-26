package com.loomai.control.release;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReleaseView(
        UUID id,
        UUID projectId,
        int versionNo,
        String status,
        String bundleDigest,
        JsonNode manifest,
        UUID requestedBy,
        UUID approvedBy,
        Instant approvedAt,
        Instant createdAt,
        List<DeploymentView> deployments
) {
    public record DeploymentView(UUID id, UUID releaseId, String environment, String status,
                                 int trafficPercent, Instant startedAt, Instant finishedAt) {}
}
