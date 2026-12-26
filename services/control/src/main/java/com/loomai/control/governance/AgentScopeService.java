package com.loomai.control.governance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessDecision;
import com.loomai.control.access.AccessService;
import com.loomai.control.access.AccessEvaluationRequest;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Agent scope baseline: tenant + project + user + task + capability whitelist.
 * Effective permission is the intersection of the scope capabilities and the
 * user's own platform/project permissions. Agents can never perform production
 * release actions. Revocation is immediate; scopes expire.
 */
@Service
public class AgentScopeService {
    public record CreateRequest(UUID projectId, UUID userId, String taskId, String agentRole,
                                List<String> capabilities, Long ttlSeconds) {}
    public record ScopeView(UUID id, UUID projectId, UUID userId, String taskId, String agentRole,
                            List<String> capabilities, String status, Instant expiresAt, Instant createdAt, Instant revokedAt) {}
    public record AuthorizeRequest(String action) {}
    public record Decision(boolean allowed, String reason, String action, UUID scopeId,
                           List<String> effectiveCapabilities, String traceId) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final AccessService access;
    private final ProjectService projects;
    private final AuditTrailService audit;

    public AgentScopeService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                             AccessService access, ProjectService projects, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.access = access;
        this.projects = projects; this.audit = audit;
    }

    @Transactional
    public ScopeView create(CreateRequest request) {
        if (request == null || request.projectId() == null) throw ApiException.badRequest("PROJECT_REQUIRED", "projectId is required");
        projects.get(request.projectId());
        requireGrantAuthority(request.projectId());
        UUID userId = request.userId() == null ? workspace.actorId() : request.userId();
        if (userId == null) throw ApiException.badRequest("USER_REQUIRED", "userId is required");
        if (request.taskId() == null || request.taskId().isBlank()) throw ApiException.badRequest("TASK_REQUIRED", "taskId is required");
        if (request.agentRole() == null || request.agentRole().isBlank()) throw ApiException.badRequest("AGENT_ROLE_REQUIRED", "agentRole is required");
        if (request.capabilities() == null || request.capabilities().isEmpty()) throw ApiException.badRequest("CAPABILITIES_REQUIRED", "capabilities is required");
        long ttl = request.ttlSeconds() == null || request.ttlSeconds() <= 0 ? 600 : Math.min(request.ttlSeconds(), 3600);
        UUID id = Ids.uuidv7();
        db.execute("insert into control.agent_scope (id, tenant_id, project_id, user_id, task_id, agent_role, capabilities, "
                        + "status, expires_at, created_by, created_at) values (?, ?, ?, ?, ?, ?, ?, 'active', date_add(current_timestamp(6), interval ? second), ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(request.projectId()), Ids.binary(userId),
                request.taskId(), request.agentRole(), jsonString(request.capabilities()), ttl, Ids.binary(workspace.actorId()));
        audit.record(request.projectId(), "user", workspace.actorId().toString(), null, "agent_scope.created", "agentScope",
                id.toString(), null, java.util.Map.of("taskId", request.taskId(), "agentRole", request.agentRole(),
                        "capabilities", request.capabilities(), "expiresInSeconds", ttl));
        return get(id);
    }

    public ScopeView get(UUID scopeId) {
        Record r = db.fetchOne("""
                select id, project_id, user_id, task_id, agent_role, capabilities, status, expires_at, created_at, revoked_at
                from control.agent_scope where tenant_id = ? and id = ?
                """, Ids.binary(workspace.tenantId()), Ids.binary(scopeId));
        if (r == null) throw ApiException.notFound("AGENT_SCOPE_NOT_FOUND", "Agent scope not found");
        Instant expires = instant(r.get("expires_at", LocalDateTime.class));
        String status = r.get("status", String.class);
        if ("active".equals(status) && expires != null && expires.isBefore(Instant.now())) status = "expired";
        return new ScopeView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                Ids.fromBytes(r.get("user_id", byte[].class)), r.get("task_id", String.class), r.get("agent_role", String.class),
                parseCapabilities(r.get("capabilities", String.class)), status, expires,
                instant(r.get("created_at", LocalDateTime.class)), instant(r.get("revoked_at", LocalDateTime.class)));
    }

    @Transactional
    public Decision authorize(UUID scopeId, AuthorizeRequest request) {
        String action = request == null ? null : request.action();
        if (action == null || action.isBlank()) throw ApiException.badRequest("ACTION_REQUIRED", "action is required");
        ScopeView scope = get(scopeId);
        if ("revoked".equals(scope.status())) return denied("SCOPE_REVOKED", action, scope);
        if ("expired".equals(scope.status())) return denied("SCOPE_EXPIRED", action, scope);
        if (action.startsWith("release.") || action.equals("tenant.model_gateway.manage")) {
            return denied("AGENT_PRODUCTION_WRITE_FORBIDDEN", action, scope);
        }
        if (!scope.capabilities().contains(action)) return denied("SCOPE_CAPABILITY_MISSING", action, scope);
        AccessDecision accessDecision;
        try {
            accessDecision = access.decide(workspace.tenantId(), scope.userId(), scope.projectId(), action, null);
        } catch (ApiException e) {
            if ("UNKNOWN_ACTION".equals(e.code())) return denied("SCOPE_ACTION_UNKNOWN", action, scope);
            throw e;
        }
        if (!accessDecision.allowed()) return denied("USER_PERMISSION_DENIED", action, scope);
        return new Decision(true, "ALLOWED", action, scopeId, scope.capabilities(), trace());
    }

    @Transactional
    public void revoke(UUID scopeId) {
        ScopeView scope = get(scopeId);
        requireGrantAuthority(scope.projectId());
        db.execute("update control.agent_scope set status = 'revoked', revoked_by = ?, revoked_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(scopeId));
        audit.record(scope.projectId(), "user", workspace.actorId().toString(), null, "agent_scope.revoked", "agentScope",
                scopeId.toString(), null, java.util.Map.of("taskId", scope.taskId()));
    }

    private void requireGrantAuthority(UUID projectId) {
        AccessDecision manager = access.decide(workspace.tenantId(), workspace.actorId(), projectId, "project.member.manage", null);
        AccessDecision admin = access.decide(workspace.tenantId(), workspace.actorId(), null, "role.assign", null);
        if (!manager.allowed() && !admin.allowed()) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }

    private Decision denied(String reason, String action, ScopeView scope) {
        return new Decision(false, reason, action, scope.id(), List.of(), trace());
    }

    private List<String> parseCapabilities(String value) {
        try { return json.readValue(value, new TypeReference<List<String>>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime value) { return value == null ? null : value.toInstant(ZoneOffset.UTC); }
    private static String trace() { String id = org.slf4j.MDC.get("traceId"); return id == null ? "" : id; }
}
