package com.loomai.control.access;

import java.util.UUID;

/** projectId == null means a tenant-wide platform role assignment. */
public record RoleAssignmentRequest(UUID userId, String roleCode, UUID projectId) {}
