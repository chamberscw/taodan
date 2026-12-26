package com.loomai.control.generation;

import java.util.List;
import java.util.UUID;

public record CoverageView(
        UUID planId,
        UUID appSpecId,
        int appSpecVersionNo,
        int total,
        int covered,
        int assumptionOnly,
        int uncovered,
        List<RequirementCoverage> requirements
) {
    public record RequirementCoverage(String requirementRef, String statement, String priority,
                                      String status, List<Evidence> evidence) {}
    public record Evidence(String artifactKind, String artifactKey, String pointer, String basis) {}
}
