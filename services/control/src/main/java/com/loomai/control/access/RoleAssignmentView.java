package com.loomai.control.access;

import java.time.Instant;
import java.util.UUID;

public record RoleAssignmentView(UUID userId, String roleCode, String roleLabel,
                                 UUID projectId, UUID grantedBy, Instant grantedAt) {}
