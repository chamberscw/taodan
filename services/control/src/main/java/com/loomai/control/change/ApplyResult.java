package com.loomai.control.change;

import java.util.List;
import java.util.UUID;

public record ApplyResult(long revision, List<UUID> appliedGroups, List<UUID> rejectedGroups,
                          List<ArtifactDigest> artifacts) {
    public record ArtifactDigest(UUID artifactId, UUID revisionId, int revisionNo, String digest) {}
}
