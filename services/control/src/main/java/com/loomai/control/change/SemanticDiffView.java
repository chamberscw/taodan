package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

/** Semantic, identity-preserving diff for one ChangeSet (no model call). */
public record SemanticDiffView(
        UUID changeSetId,
        UUID projectId,
        long baseRevision,
        List<ArtifactDiff> artifacts
) {
    public record ArtifactDiff(
            UUID artifactId,
            String artifactKey,
            String kind,
            String beforeDigest,
            String afterDigest,
            String summary,
            List<Change> changes
    ) {}

    /**
     * A change is keyed by stable IR identity (field.id, node.id, flow.id,
     * rule row.id, column.fieldRef, grant.id ...), so a rename is modified,
     * never removed+added. {@code changedFields} lists changed immediate properties.
     */
    public record Change(
            String changeType,
            String entityType,
            String entityId,
            String label,
            String path,
            List<String> changedFields,
            JsonNode before,
            JsonNode after
    ) {}
}
