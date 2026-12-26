package com.loomai.control.artifact;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ArtifactHistoryView(UUID artifactId, String artifactKey, String kind,
                                 int currentRevisionNo, List<RevisionView> revisions) {
    public record RevisionView(int revisionNo, UUID revisionId, String digest, String origin,
                               UUID sourceChangeSetId, UUID createdBy, Instant createdAt,
                               String summary, int changeCount, boolean current) {}
}
