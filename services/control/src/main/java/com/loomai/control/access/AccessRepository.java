package com.loomai.control.access;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Explicit SQL for platform-role grants. Every query is tenant-scoped. */
@Repository
public class AccessRepository {
    private final DSLContext db;
    private final ObjectMapper json;

    public AccessRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<String> activeTenantRoles(UUID tenantId, UUID userId) {
        return db.fetch("""
                select role_code from control.platform_role_assignment
                where tenant_id = ? and user_id = ? and revoked_at is null
                order by role_code
                """, Ids.binary(tenantId), Ids.binary(userId)).map(r -> r.get("role_code", String.class));
    }

    public List<String> activeProjectRoles(UUID tenantId, UUID projectId, UUID userId) {
        return db.fetch("""
                select role_code from control.project_role_assignment
                where tenant_id = ? and project_id = ? and user_id = ? and revoked_at is null
                order by role_code
                """, Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(userId))
                .map(r -> r.get("role_code", String.class));
    }

    /** Application roles (e.g. role.purchase_specialist) assigned to one user inside a project. */
    public List<String> activeApplicationRoles(UUID tenantId, UUID projectId, UUID userId) {
        return db.fetch("""
                select role_id from control.application_role_assignment
                where tenant_id = ? and project_id = ? and user_id = ? and revoked_at is null
                order by role_id
                """, Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(userId))
                .map(r -> r.get("role_id", String.class));
    }

    /** All active project-level roles of one user, grouped by project id. */
    public Map<UUID, List<String>> activeProjectRolesByProject(UUID tenantId, UUID userId) {
        Map<UUID, List<String>> roles = new LinkedHashMap<>();
        db.fetch("""
                select project_id, role_code from control.project_role_assignment
                where tenant_id = ? and user_id = ? and revoked_at is null
                order by project_id, role_code
                """, Ids.binary(tenantId), Ids.binary(userId))
                .forEach(r -> roles.computeIfAbsent(Ids.fromBytes(r.get("project_id", byte[].class)), k -> new ArrayList<>())
                        .add(r.get("role_code", String.class)));
        return roles;
    }

    public boolean hasAnyActiveRole(UUID tenantId, UUID userId) {
        Record row = db.fetchOne("""
                select user_id from control.platform_role_assignment
                where tenant_id = ? and user_id = ? and revoked_at is null
                union all
                select user_id from control.project_role_assignment
                where tenant_id = ? and user_id = ? and revoked_at is null
                limit 1
                """, Ids.binary(tenantId), Ids.binary(userId), Ids.binary(tenantId), Ids.binary(userId));
        return row != null;
    }

    public List<RoleAssignmentView> listTenantAssignments(UUID tenantId) {
        return db.fetch("""
                select user_id, role_code, granted_by, granted_at
                from control.platform_role_assignment
                where tenant_id = ? and revoked_at is null
                order by granted_at desc, user_id, role_code
                """, Ids.binary(tenantId)).map(r -> view(r, null));
    }

    public List<RoleAssignmentView> listProjectAssignments(UUID tenantId, UUID projectId) {
        return db.fetch("""
                select user_id, role_code, granted_by, granted_at
                from control.project_role_assignment
                where tenant_id = ? and project_id = ? and revoked_at is null
                order by granted_at desc, user_id, role_code
                """, Ids.binary(tenantId), Ids.binary(projectId)).map(r -> view(r, projectId));
    }

    public void upsertTenantRole(UUID tenantId, UUID userId, String roleCode, UUID grantedBy) {
        db.execute("""
                insert into control.platform_role_assignment
                  (tenant_id, user_id, role_code, granted_by, granted_at, revoked_at)
                values (?, ?, ?, ?, current_timestamp(6), null)
                on duplicate key update granted_by = ?, granted_at = current_timestamp(6), revoked_at = null
                """, Ids.binary(tenantId), Ids.binary(userId), roleCode, Ids.binary(grantedBy),
                Ids.binary(grantedBy));
    }

    public void upsertProjectRole(UUID tenantId, UUID projectId, UUID userId, String roleCode, UUID grantedBy) {
        db.execute("""
                insert into control.project_role_assignment
                  (tenant_id, project_id, user_id, role_code, granted_by, granted_at, revoked_at)
                values (?, ?, ?, ?, ?, current_timestamp(6), null)
                on duplicate key update granted_by = ?, granted_at = current_timestamp(6), revoked_at = null
                """, Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(userId), roleCode,
                Ids.binary(grantedBy), Ids.binary(grantedBy));
    }

    public boolean revokeTenantRole(UUID tenantId, UUID userId, String roleCode) {
        return db.execute("""
                update control.platform_role_assignment set revoked_at = current_timestamp(6)
                where tenant_id = ? and user_id = ? and role_code = ? and revoked_at is null
                """, Ids.binary(tenantId), Ids.binary(userId), roleCode) == 1;
    }

    public boolean revokeProjectRole(UUID tenantId, UUID projectId, UUID userId, String roleCode) {
        return db.execute("""
                update control.project_role_assignment set revoked_at = current_timestamp(6)
                where tenant_id = ? and project_id = ? and user_id = ? and role_code = ? and revoked_at is null
                """, Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(userId), roleCode) == 1;
    }

    public long countActiveTenantRole(UUID tenantId, String roleCode) {
        Long count = db.fetchOne("""
                select count(*) as n from control.platform_role_assignment
                where tenant_id = ? and role_code = ? and revoked_at is null
                """, Ids.binary(tenantId), roleCode).get("n", Long.class);
        return count == null ? 0 : count;
    }

    public boolean projectExists(UUID tenantId, UUID projectId) {
        return db.fetchOne("select id from control.project where tenant_id = ? and id = ?",
                Ids.binary(tenantId), Ids.binary(projectId)) != null;
    }

    public void audit(UUID tenantId, UUID projectId, UUID actorId, String action,
                      UUID subjectUserId, String roleCode, UUID targetProjectId) {
        ObjectNode detail = json.createObjectNode();
        detail.put("userId", subjectUserId.toString());
        detail.put("roleCode", roleCode);
        if (targetProjectId != null) detail.put("projectId", targetProjectId.toString());
        db.execute("""
                insert into ops.audit_event
                  (id, tenant_id, project_id, actor_type, actor_id, action, object_type, object_id,
                   object_version, detail, trace_id, occurred_at)
                values (?, ?, ?, 'user', ?, ?, 'roleAssignment', ?, null, ?, ?, current_timestamp(6))
                """,
                Ids.binary(Ids.uuidv7()), Ids.binary(tenantId),
                projectId == null ? null : Ids.binary(projectId), actorId.toString(), action,
                subjectUserId.toString(), detail.toString(), MDC.get("traceId"));
    }

    private RoleAssignmentView view(Record r, UUID projectId) {
        String code = r.get("role_code", String.class);
        String label = PlatformRole.fromCode(code).map(PlatformRole::label).orElse(code);
        LocalDateTime at = r.get("granted_at", LocalDateTime.class);
        return new RoleAssignmentView(
                Ids.fromBytes(r.get("user_id", byte[].class)), code, label, projectId,
                Ids.fromBytes(r.get("granted_by", byte[].class)),
                at == null ? null : at.toInstant(ZoneOffset.UTC));
    }
}
