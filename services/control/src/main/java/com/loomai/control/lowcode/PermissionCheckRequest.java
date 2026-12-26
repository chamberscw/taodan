package com.loomai.control.lowcode;

import java.util.List;
import java.util.Map;

/** Design-time permission simulator request; roleIds are asserted by the caller, not a production identity. */
public record PermissionCheckRequest(
        String action,
        String resourceKind,
        String resourceId,
        List<String> roleIds,
        String actorId,
        String departmentId,
        Map<String, Object> record
) {}
