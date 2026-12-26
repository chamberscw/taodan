package com.loomai.control.access;

import java.util.UUID;

/** Design-time check; submittedBy is required for the release.approve duty-conflict rule. */
public record AccessEvaluationRequest(UUID userId, UUID projectId, String action, UUID submittedBy) {}
