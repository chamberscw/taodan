package com.loomai.control.release;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ReleasePreflightView(UUID id, UUID releaseId, String status, List<Check> checks, Instant createdAt) {
    public record Check(String key, String status, String message) {}
}
