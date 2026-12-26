package com.loomai.control.identity;

import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FR-07-01 centralized server-side authorization. Routes are matched by the
 * Spring route pattern and mapped to platform-role actions. No matched route
 * is allowed merely because the caller is authenticated: a permission is
 * granted by an active role, or explicitly by the self-managed access service.
 */
@Component
public class AccessInterceptor implements HandlerInterceptor {
    private final AccessService access;
    private final WorkspaceContext workspace;
    private final DSLContext db;
    private final AuditTrailService audit;

    public AccessInterceptor(AccessService access, WorkspaceContext workspace, DSLContext db, AuditTrailService audit) {
        this.access = access; this.workspace = workspace; this.db = db; this.audit = audit;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod)) return true;
        String pattern = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        String method = request.getMethod();
        if ("OPTIONS".equals(method) || pattern.equals("/v1/health") || pattern.startsWith("/v1/auth/")
                || pattern.startsWith("/v1/access/")) return true;
        UUID tenant = workspace.tenantId(), actor = workspace.actorId();
        Requirement required = requirement(request, method, pattern);
        if (required == null) {
            requireAnyRole(tenant, actor, pattern, method, null);
            return true;
        }
        if (required.anyRole) {
            requireAnyRole(tenant, actor, pattern, method, required.projectId);
            return true;
        }
        if (required.actions != null && access.hasAnyActionGrant(tenant, actor, required.projectId, required.actions)) {
            return true;
        }
        deny(request, pattern, method, required, "POLICY_DENIED");
        return false;
    }

    private record Requirement(UUID projectId, Set<String> actions, boolean anyRole, boolean hideExistence) {}

    private Requirement requirement(HttpServletRequest request, String method, String pattern) {
        Map<String, String> vars = uriVars(request);
        UUID project = null;
        String tail = "";
        if (pattern.equals("/v1/projects")) {
            if ("GET".equals(method)) return new Requirement(null, Set.of(), true, false);
            if ("POST".equals(method)) return new Requirement(null, Set.of("project.create", "role.assign"), false, false);
        }
        if (pattern.equals("/v1/projects/{projectId}")) {
            UUID projectId = projectFromVar(vars, "projectId");
            // Hard delete is destructive: it needs the project lifecycle action rather than read.
            if ("DELETE".equals(method)) return new Requirement(projectId, Set.of("project.delete"), false, false);
            // A tenant admin (role.assign) needs the project header to open the project access page
            // and grant project-scoped roles such as release_approver.
            if ("GET".equals(method)) return new Requirement(projectId, Set.of("project.read", "role.assign"), false, false);
            return new Requirement(projectId, Set.of("project.read"), false, false);
        }
        if (pattern.startsWith("/v1/projects/{projectId}/")) {
            project = projectFromVar(vars, "projectId");
            tail = pattern.substring("/v1/projects/{projectId}/".length());
            if (tail.startsWith("instances")) return action(project, "runtime.access");
            if (tail.startsWith("tasks") || tail.startsWith("notifications")) return action(project, "runtime.access");
            if (tail.startsWith("runtime-processes")) return action(project, "runtime.access");
            if (tail.startsWith("runtime-views")) return action(project, "runtime.access");
            if (tail.startsWith("view-designer")) return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
            if (tail.startsWith("runtime-roles")) return "GET".equals(method) ? action(project, "project.member.read") : any(project, "project.member.manage", "role.assign");
            if (tail.startsWith("runtime-routing")) return action(project, "runtime.access");
            if (tail.startsWith("data-protection")) return action(project, "project.read");
            if (tail.startsWith("data-subject-requests")) return any(project, "project.member.manage", "role.assign");
            if (tail.startsWith("memories")) return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
            if (tail.startsWith("ai-budget") || tail.startsWith("ai-spend")) return "GET".equals(method) ? action(project, "project.read") : any(project, "project.member.manage", "role.assign");
            if (tail.startsWith("assistant/")) return action(project, "runtime.access");
            if (tail.startsWith("instance-migrations")) return any(project, "release.request", "release.approve");
            if (tail.startsWith("releases")) return "GET".equals(method) ? action(project, "release.read") : action(project, "release.request");
            if (tail.startsWith("change-sets")) return "GET".equals(method) ? action(project, "project.read") : action(project, "change.request");
            if (tail.startsWith("locks")) return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
            if (tail.startsWith("test-cases")) return action(project, "test.run");
            if (tail.startsWith("agent-runs")) return action(project, "test.run");
            if (tail.startsWith("reference-apps")) return action(project, "artifact.edit");
            if (tail.startsWith("generation-plans")) return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
            if (tail.startsWith("requirements")) return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
            if (tail.startsWith("artifacts")) return action(project, "project.read");
            return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
        }
        // Project id needs resolving for resource routes. Missing resources stay 404; an existing
        // resource with a missing grant is masked as the same 404 to avoid existence disclosure.
        if (pattern.startsWith("/v1/project-memories/{memoryId}")) {
            project = lookupProject("select project_id from control.project_memory where tenant_id = ? and id = ?", var(vars, "memoryId"));
            if (project == null) return nullToNotFound();
            if ("GET".equals(method)) return action(project, "project.read");
            if (pattern.endsWith("/confirm")) return any(project, "spec.confirm", "project.member.manage");
            return any(project, "artifact.edit", "project.member.manage");
        }
        if (pattern.startsWith("/v1/requirements/{requirementId}")) {
            project = lookupProject("select project_id from control.requirement where tenant_id = ? and id = ?", var(vars, "requirementId"));
            if (project == null) return nullToNotFound();
            tail = pattern.substring("/v1/requirements/{requirementId}".length());
            return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
        }
        if (pattern.equals("/v1/clarifications/{clarificationId}/respond")) {
            project = lookupProject("select r.project_id from control.requirement_clarification c join control.requirement r on r.id=c.requirement_id where c.tenant_id = ? and c.id = ?", var(vars, "clarificationId"));
            if (project == null) return nullToNotFound();
            return action(project, "spec.edit");
        }
        if (pattern.startsWith("/v1/attachments/{attachmentId}")) {
            project = lookupProject("select project_id from control.requirement_attachment where tenant_id = ? and id = ?", var(vars, "attachmentId"));
            if (project == null) return nullToNotFound();
            return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
        }
        if (pattern.startsWith("/v1/app-specs/{appSpecId}")) {
            project = lookupProject("select project_id from control.app_spec where tenant_id = ? and id = ?", var(vars, "appSpecId"));
            if (project == null) return nullToNotFound();
            if (pattern.endsWith("/confirm")) return action(project, "spec.confirm");
            if (pattern.endsWith("/generation-plans")) return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
            return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
        }
        if (pattern.startsWith("/v1/change-sets/{changeSetId}")) {
            project = lookupProject("select project_id from control.change_set where tenant_id = ? and id = ?", var(vars, "changeSetId"));
            if (project == null) return nullToNotFound();
            return ("POST".equals(method) && (pattern.endsWith("/validate") || pattern.endsWith("/apply")
                    || pattern.endsWith("/reject") || pattern.endsWith("/auto-fix")))
                    ? action(project, "change.accept.r1r2") : action(project, "project.read");
        }
        if (pattern.startsWith("/v1/generation-plans/{planId}")) {
            project = lookupProject("select project_id from control.generation_plan where tenant_id = ? and id = ?", var(vars, "planId"));
            if (project == null) return nullToNotFound();
            return "GET".equals(method) ? action(project, "project.read") : action(project, "spec.edit");
        }
        if (pattern.startsWith("/v1/artifacts/{artifactId}")) {
            project = lookupProject("select project_id from control.artifact where tenant_id = ? and id = ?", var(vars, "artifactId"));
            if (project == null) return nullToNotFound();
            if (pattern.endsWith("/local-suggestions")) return action(project, "artifact.edit");
            if (pattern.contains("/revisions")) return action(project, "project.read");
            return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
        }
        if (pattern.startsWith("/v1/local-suggestions/{suggestionId}")) {
            project = lookupProject("select project_id from control.local_suggestion where tenant_id = ? and id = ?", var(vars, "suggestionId"));
            if (project == null) return nullToNotFound();
            return "GET".equals(method) ? action(project, "project.read") : action(project, "artifact.edit");
        }
        if (pattern.startsWith("/v1/lowcode/")) {
            String artifactId = var(vars, "artifactId");
            if (artifactId == null) return new Requirement(null, Set.of(), true, false);
            project = lookupProject("select project_id from control.artifact where tenant_id = ? and id = ?", artifactId);
            if (project == null) return nullToNotFound();
            return action(project, "project.read");
        }
        if (pattern.startsWith("/v1/test-cases/{artifactId}/simulate")) {
            project = lookupProject("select project_id from control.artifact where tenant_id = ? and id = ?", var(vars, "artifactId"));
            if (project == null) return nullToNotFound();
            return action(project, "test.run");
        }
        if (pattern.startsWith("/v1/locks/{lockId}")) {
            project = lookupProject("select project_id from control.element_lock where tenant_id = ? and id = ?", var(vars, "lockId"));
            if (project == null) return nullToNotFound();
            return action(project, "artifact.edit");
        }
        if (pattern.startsWith("/v1/releases/{releaseId}")) {
            project = lookupProject("select project_id from control.release where tenant_id = ? and id = ?", var(vars, "releaseId"));
            if (project == null) return nullToNotFound();
            if ("GET".equals(method)) return action(project, "release.read");
            return any(project, "release.request", "release.approve");
        }
        if (pattern.startsWith("/v1/release-approvals/{approvalId}")) {
            project = lookupProject("select project_id from control.release_approval where tenant_id = ? and id = ?", var(vars, "approvalId"));
            if (project == null) return nullToNotFound();
            return "GET".equals(method) ? action(project, "release.read") : any(project, "release.request", "release.approve");
        }
        if (pattern.startsWith("/v1/instances/{instanceId}")) {
            project = lookupProject("select project_id from control.process_instance where tenant_id = ? and id = ?", var(vars, "instanceId"));
            if (project == null) return nullToNotFound();
            return action(project, "runtime.access");
        }
        if (pattern.startsWith("/v1/agent-runs/{runId}")) {
            project = lookupProject("select project_id from agent.agent_run where tenant_id = ? and id = ?", var(vars, "runId"));
            if (project == null) return nullToNotFound();
            return action(project, "test.run");
        }
        if (pattern.startsWith("/v1/tasks/{taskId}")) {
            project = lookupProject("select project_id from control.runtime_task where tenant_id = ? and id = ?", var(vars, "taskId"));
            if (project == null) return nullToNotFound();
            return action(project, "runtime.access");
        }
        if (pattern.equals("/v1/notifications/{notificationId}/read")) {
            project = lookupProject("select project_id from control.runtime_notification where tenant_id = ? and id = ?", var(vars, "notificationId"));
            if (project == null) return nullToNotFound();
            return action(project, "runtime.access");
        }
        if (pattern.startsWith("/v1/instance-migrations/{migrationId}")) {
            project = lookupProject("select project_id from control.instance_migration where tenant_id = ? and id = ?", var(vars, "migrationId"));
            if (project == null) return nullToNotFound();
            return any(project, "release.request", "release.approve");
        }
        if (pattern.startsWith("/v1/assistant/suggestions/{suggestionId}")) {
            project = lookupProject("select project_id from assist.assistant_suggestion where tenant_id = ? and id = ?", var(vars, "suggestionId"));
            if (project == null) return nullToNotFound();
            return action(project, "runtime.access");
        }
        if (pattern.startsWith("/v1/assistant/feedback/{feedbackId}")) {
            project = lookupProject("select a.project_id from assist.feedback f join assist.assistant_suggestion a on a.id=f.suggestion_id where f.tenant_id = ? and f.id = ?", var(vars, "feedbackId"));
            if (project == null) return nullToNotFound();
            return action(project, "runtime.access");
        }
        if (pattern.startsWith("/v1/audit-events/")) return any(null, "audit.export", "audit.read");
        if (pattern.startsWith("/v1/data-subject-requests/{requestId}")) {
            project = lookupProject("select project_id from control.data_subject_request where tenant_id = ? and id = ?", var(vars, "requestId"));
            if (project == null) return nullToNotFound();
            return any(project, "project.member.manage", "role.assign");
        }
        if (pattern.equals("/v1/data-protection/retention/purge")) return any(null, "tenant.manage", "role.assign");
        if (pattern.startsWith("/v1/observability")) return new Requirement(null, Set.of("audit.read"), false, false);
        if (pattern.equals("/v1/audit-events")) {
            String p = request.getParameter("projectId");
            UUID pid = null;
            if (p != null && !p.isBlank()) try { pid = UUID.fromString(p); } catch (IllegalArgumentException ignored) { }
            return any(pid, "audit.read", "project.audit.read");
        }
        if (pattern.startsWith("/v1/agent-scopes/{scopeId}")) {
            project = lookupProject("select project_id from control.agent_scope where tenant_id = ? and id = ?", var(vars, "scopeId"));
            if (project == null) return nullToNotFound();
            return any(project, "project.member.manage", "role.assign");
        }
        if (pattern.equals("/v1/model-gateway/policy")) return new Requirement(null, Set.of("tenant.model_gateway.manage"), false, false);
        if (pattern.equals("/v1/model-gateway/invoke")) return new Requirement(null, Set.of(), true, false);
        if (pattern.startsWith("/v1/evaluation-sets") || pattern.startsWith("/v1/evaluations/") || pattern.startsWith("/v1/evaluation-set-runs")) {
            return "GET".equals(method) ? new Requirement(null, Set.of(), true, false) : new Requirement(null, Set.of("test.run"), false, false);
        }
        // Utility endpoints (engine adapters, global validation, model preview, agent-scope create)
        // require an authenticated principal with at least one active platform/project role.
        return new Requirement(null, Set.of(), true, false);
    }

    private Requirement action(UUID project, String action) { return new Requirement(project, Set.of(action), false, true); }
    private Requirement any(UUID project, String... actions) { return new Requirement(project, Set.of(actions), false, true); }
    private Requirement nullToNotFound() { return null; }

    private void requireAnyRole(UUID tenant, UUID actor, String pattern, String method, UUID projectId) {
        if (access.hasAnyActiveRole(tenant, actor)) return;
        denyRequest(null, pattern, method, "AUTHENTICATED_ROLE_REQUIRED", "default-deny: no active platform/project role");
        throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }

    private void deny(HttpServletRequest request, String pattern, String method, Requirement required, String reason) {
        denyRequest(required.projectId, pattern, method, "POLICY_DENIED", "required " + required.actions);
        // Resource routes are only resolved to a real project after lookup, so use the same 404
        // for a missing grant as for a missing resource. If the caller can already read the
        // project, its existence is not a secret: return an actionable 403 instead of the
        // misleading "Resource not found" (e.g. an auditor trying to submit a requirement).
        if (required.projectId != null
                && access.hasActionGrant(workspace.tenantId(), workspace.actorId(), required.projectId, "project.read")) {
            List<String> actions = required.actions.stream().sorted().toList();
            throw new ApiException(HttpStatus.FORBIDDEN, "POLICY_DENIED",
                    "Permission denied: required " + String.join(" or ", actions), false,
                    Map.of("requiredActions", actions));
        }
        if (required.hideExistence) throw ApiException.notFound("RESOURCE_NOT_FOUND", "Resource not found");
        throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }

    private void denyRequest(UUID projectId, String pattern, String method, String reason, String detail) {
        try {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("method", method); info.put("route", pattern); info.put("reason", reason); info.put("detail", detail);
            audit.record(projectId, "user", workspace.actorId().toString(), null, "access.denied", "apiRoute",
                    pattern, null, info);
        } catch (RuntimeException ignored) { /* denial must never depend on audit availability */ }
    }

    private UUID projectFromVar(Map<String, String> vars, String name) {
        String value = vars.get(name);
        return value == null ? null : UUID.fromString(value);
    }
    private String var(Map<String, String> vars, String name) { return vars.get(name); }
    private Map<String, String> uriVars(HttpServletRequest request) {
        Object value = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (value instanceof Map<?, ?> map) {
            Map<String, String> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), String.valueOf(v)));
            return result;
        }
        return Map.of();
    }
    private UUID lookupProject(String sql, String id) {
        if (id == null) return null;
        UUID uuid;
        try { uuid = UUID.fromString(id); } catch (IllegalArgumentException e) { return null; }
        Record row = db.fetchOne(sql, Ids.binary(workspace.tenantId()), Ids.binary(uuid));
        if (row == null) return null;
        byte[] bytes = row.get("project_id", byte[].class);
        return bytes == null ? null : Ids.fromBytes(bytes);
    }
}
