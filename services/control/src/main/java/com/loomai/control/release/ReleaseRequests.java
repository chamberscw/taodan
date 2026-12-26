package com.loomai.control.release;

import java.util.UUID;

public final class ReleaseRequests {
    private ReleaseRequests() {}

    public record CreateReleaseRequest(String note, String rollbackPlan) {}
    public record PromoteReleaseRequest(String environment, UUID approvedBy, String note, Integer trafficPercent, UUID approvalId) {}
    public record RollbackReleaseRequest(UUID approvedBy, String note) {}
    public record TrafficRequest(Integer trafficPercent, String note) {}
    public record PauseRequest(String reason) {}
    public record HealthRequest(Double errorRate, Double threshold, Integer blockingEvents, Integer blockingThreshold) {}
}
