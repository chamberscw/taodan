package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ChangeSetDetail(
        UUID id,
        UUID projectId,
        long baseRevision,
        long projectDraftRevision,
        String candidateDigest,
        String origin,
        String status,
        String reviewMode,
        String title,
        String intent,
        List<AtomicGroup> atomicGroups,
        List<Operation> operations,
        ValidationRun latestValidation
) {
    public record AtomicGroup(UUID id, int groupNo, String state, String riskLevel, String reason) {}

    public record Operation(
            UUID id,
            long seq,
            UUID groupId,
            UUID artifactId,
            String op,
            String path,
            JsonNode value,
            JsonNode preconditions,
            String state,
            Instant createdAt
    ) {}

    public record ValidationRun(UUID id, String status, String candidateDigest, JsonNode gates,
                                Instant createdAt, List<Finding> findings) {}

    public record Finding(UUID id, String gate, String code, String severity, String path,
                          String message, JsonNode details) {}
}
