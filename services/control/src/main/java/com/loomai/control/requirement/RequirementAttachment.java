package com.loomai.control.requirement;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RequirementAttachment(
        UUID id,
        UUID requirementId,
        String fileName,
        String contentType,
        long sizeBytes,
        String sha256,
        String parseStatus,
        String parseError,
        List<Segment> segments,
        @JsonIgnore String storageKey,
        Instant createdAt
) {
    public record Segment(String locator, String text) {}
}
