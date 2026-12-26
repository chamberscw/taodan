package com.loomai.control.runtime;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Mapping from tenant users to design-time application roles such as role.department_manager. */
@Service
public class RuntimeRoleService {
    public record RoleAssignmentView(UUID userId, String roleId, Instant grantedAt) {}
    public record GrantRequest(UUID userId, String roleId) {}

    private final DSLContext db;
    private final WorkspaceContext workspace;
    private final ProjectService projects;
    public RuntimeRoleService(DSLContext db, WorkspaceContext workspace, ProjectService projects) {
        this.db = db; this.workspace = workspace; this.projects = projects;
    }

    public List<RoleAssignmentView> list(UUID projectId, UUID userId) {
        projects.get(projectId);
        return db.fetch("select user_id, role_id, granted_at from control.application_role_assignment where tenant_id = ? and project_id = ? "
                        + (userId == null ? "" : "and user_id = ? ") + "and revoked_at is null order by role_id, user_id",
                userId == null ? new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId)}
                        : new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(userId)})
                .map(r -> new RoleAssignmentView(Ids.fromBytes(r.get("user_id", byte[].class)), r.get("role_id", String.class),
                        r.get("granted_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
    }

    @Transactional
    public RoleAssignmentView grant(UUID projectId, GrantRequest request) {
        projects.get(projectId);
        if (request == null || request.userId() == null || request.roleId() == null || request.roleId().isBlank())
            throw ApiException.badRequest("RUNTIME_ROLE_ASSIGNMENT_INVALID", "userId and roleId are required");
        db.execute("insert into control.application_role_assignment (tenant_id, project_id, user_id, role_id, granted_by, granted_at, revoked_at) "
                        + "values (?, ?, ?, ?, ?, current_timestamp(6), null) on duplicate key update granted_by = ?, granted_at = current_timestamp(6), revoked_at = null",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(request.userId()), request.roleId(),
                Ids.binary(workspace.actorId()), Ids.binary(workspace.actorId()));
        return list(projectId, request.userId()).stream().filter(r -> r.roleId().equals(request.roleId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("role assignment disappeared"));
    }

    @Transactional
    public boolean revoke(UUID projectId, UUID userId, String roleId) {
        projects.get(projectId);
        if (userId == null || roleId == null || roleId.isBlank()) throw ApiException.badRequest("RUNTIME_ROLE_ASSIGNMENT_INVALID", "userId and roleId are required");
        return db.execute("update control.application_role_assignment set revoked_at = current_timestamp(6) where tenant_id = ? and project_id = ? and user_id = ? and role_id = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(userId), roleId) == 1;
    }
}
