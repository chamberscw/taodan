package com.loomai.control.access;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side platform authorization (FR-07-01).
 *
 * <p>Default deny: no active assignment means no capability. Tenant-level
 * assignments apply tenant-wide; project-level assignments only inside that
 * project. The role catalog contains platform roles only — application roles
 * from PermissionPolicy are never consulted here.</p>
 */
@Service
public class AccessService {
    public static final String ROLE_ASSIGN = "role.assign";
    public static final String PROJECT_MEMBER_MANAGE = "project.member.manage";
    public static final String PROJECT_MEMBER_READ = "project.member.read";
    public static final String RELEASE_APPROVE = "release.approve";
    private static final Set<String> ALL_ACTIONS = PlatformRole.allActions();

    private final AccessRepository repository;
    private final WorkspaceContext workspace;

    public AccessService(AccessRepository repository, WorkspaceContext workspace) {
        this.repository = repository;
        this.workspace = workspace;
    }

    public List<RoleView> catalog() {
        return java.util.Arrays.stream(PlatformRole.values()).map(RoleView::of).toList();
    }

    public EffectiveAccessView me(UUID projectId) {
        return effectiveFor(workspace.tenantId(), workspace.actorId(), projectId);
    }

    /** SoD-free grant check for centralized route interception (e.g. release.approve still checked again by release service). */
    public boolean hasActionGrant(UUID tenantId, UUID userId, UUID projectId, String action) {
        if (action == null || !ALL_ACTIONS.contains(action)) return false;
        return roles(tenantId, userId, projectId).stream().anyMatch(code -> PlatformRole.fromCode(code)
                .map(role -> role.actions().contains(action)).orElse(false));
    }

    /** Multi-action variant used by route interception: resolves the actor's roles once instead of once per action. */
    public boolean hasAnyActionGrant(UUID tenantId, UUID userId, UUID projectId, Collection<String> actions) {
        if (actions == null || actions.isEmpty()) return false;
        List<String> granted = roles(tenantId, userId, projectId);
        for (String action : actions) {
            if (action == null || !ALL_ACTIONS.contains(action)) continue;
            for (String code : granted) {
                if (PlatformRole.fromCode(code).map(role -> role.actions().contains(action)).orElse(false)) return true;
            }
        }
        return false;
    }

    /** True when the actor holds at least one active tenant-level role (sees every project in the tenant). */
    public boolean hasTenantRole(UUID tenantId, UUID userId) {
        return !repository.activeTenantRoles(tenantId, userId).isEmpty();
    }

    /** Active project-level roles grouped by project for one actor; one query instead of one per project. */
    public Map<UUID, List<String>> projectRoles(UUID tenantId, UUID userId) {
        return repository.activeProjectRolesByProject(tenantId, userId);
    }

    /** At least one active platform/project role exists. Used only for non-project utility endpoints. */
    public boolean hasAnyActiveRole(UUID tenantId, UUID userId) {
        return repository.hasAnyActiveRole(tenantId, userId);
    }

    /** Application roles assigned to a user in a project. Never grants platform actions. */
    public List<String> applicationRoles(UUID tenantId, UUID projectId, UUID userId) {
        return repository.activeApplicationRoles(tenantId, projectId, userId);
    }

    public EffectiveAccessView effectiveFor(UUID tenantId, UUID userId, UUID projectId) {
        List<String> roles = roles(tenantId, userId, projectId);
        List<String> actions = roles.stream().flatMap(code -> PlatformRole.fromCode(code).stream())
                .flatMap(role -> role.actions().stream()).distinct().sorted().toList();
        return new EffectiveAccessView(userId, projectId, roles, actions);
    }

    /** Pure decision used by the access evaluation endpoint and tests. */
    public AccessDecision decide(UUID tenantId, UUID userId, UUID projectId, String action, UUID submittedBy) {
        if (action == null || !ALL_ACTIONS.contains(action)) {
            throw ApiException.badRequest("UNKNOWN_ACTION", "Unknown platform action: " + action);
        }
        List<String> matched = roles(tenantId, userId, projectId).stream()
                .filter(code -> PlatformRole.fromCode(code)
                        .map(role -> role.actions().contains(action)).orElse(false))
                .sorted().toList();
        if (matched.isEmpty()) {
            return denied("NO_GRANT", "The user has no active platform role granting this action");
        }
        if (RELEASE_APPROVE.equals(action)) {
            if (submittedBy == null) {
                return denied("SOD_CONTEXT_REQUIRED", "release.approve needs submittedBy to evaluate duty separation");
            }
            if (submittedBy.equals(userId)) {
                return denied("SOD_APPLICANT_APPROVER", "The release applicant cannot approve their own release");
            }
        }
        return new AccessDecision(true, "ALLOWED", "Allowed by a matching active platform role", matched);
    }

    public void requireCurrent(UUID projectId, String action) {
        AccessDecision decision = decide(workspace.tenantId(), workspace.actorId(), projectId, action, null);
        if (!decision.allowed()) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }

    public List<RoleAssignmentView> listAssignments(UUID projectId) {
        if (projectId == null) {
            if (!allowed(workspace.tenantId(), workspace.actorId(), null, ROLE_ASSIGN, null)) {
                throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
            }
            return repository.listTenantAssignments(workspace.tenantId());
        }
        boolean privileged = allowed(workspace.tenantId(), workspace.actorId(), null, ROLE_ASSIGN, null)
                || allowed(workspace.tenantId(), workspace.actorId(), projectId, PROJECT_MEMBER_READ, null);
        if (!privileged) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
        if (!repository.projectExists(workspace.tenantId(), projectId)) {
            throw ApiException.notFound("PROJECT_NOT_FOUND", "Project not found");
        }
        return repository.listProjectAssignments(workspace.tenantId(), projectId);
    }

    @Transactional
    public void assign(RoleAssignmentRequest request) {
        RoleAssignmentContext context = authorizeMutation(request.userId(), request.roleCode(), request.projectId());
        if (context.projectId() == null) {
            repository.upsertTenantRole(workspace.tenantId(), context.userId(), context.role().code(),
                    workspace.actorId());
            repository.audit(workspace.tenantId(), null, workspace.actorId(), "access.role.granted",
                    context.userId(), context.role().code(), null);
        } else {
            repository.upsertProjectRole(workspace.tenantId(), context.projectId(), context.userId(),
                    context.role().code(), workspace.actorId());
            repository.audit(workspace.tenantId(), context.projectId(), workspace.actorId(),
                    "access.role.granted", context.userId(), context.role().code(), context.projectId());
        }
    }

    @Transactional
    public void revoke(UUID userId, String roleCode, UUID projectId) {
        RoleAssignmentContext context = authorizeMutation(userId, roleCode, projectId);
        if (context.projectId() == null && context.role() == PlatformRole.PLATFORM_ADMIN
                && repository.countActiveTenantRole(workspace.tenantId(), PlatformRole.PLATFORM_ADMIN.code()) <= 1) {
            throw ApiException.conflict("LAST_PLATFORM_ADMIN", "Cannot revoke the last platform administrator", null);
        }
        if (context.projectId() == null) {
            repository.revokeTenantRole(workspace.tenantId(), context.userId(), context.role().code());
            repository.audit(workspace.tenantId(), null, workspace.actorId(), "access.role.revoked",
                    context.userId(), context.role().code(), null);
        } else {
            repository.revokeProjectRole(workspace.tenantId(), context.projectId(), context.userId(),
                    context.role().code());
            repository.audit(workspace.tenantId(), context.projectId(), workspace.actorId(),
                    "access.role.revoked", context.userId(), context.role().code(), context.projectId());
        }
    }

    /** Only role.assign holders may simulate another user's decision. */
    public AccessDecision evaluate(AccessEvaluationRequest request) {
        if (request.userId() == null) throw ApiException.badRequest("USER_REQUIRED", "userId is required");
        if (!allowed(workspace.tenantId(), workspace.actorId(), null, ROLE_ASSIGN, null)) {
            throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
        }
        return decide(workspace.tenantId(), request.userId(), request.projectId(), request.action(),
                request.submittedBy());
    }

    private RoleAssignmentContext authorizeMutation(UUID userId, String roleCode, UUID projectId) {
        if (userId == null) throw ApiException.badRequest("USER_REQUIRED", "userId is required");
        PlatformRole role = PlatformRole.fromCode(roleCode)
                .orElseThrow(() -> ApiException.unprocessable("UNKNOWN_ROLE",
                        "Unknown platform role: " + roleCode, null));
        PlatformRole.Scope scope = projectId == null ? PlatformRole.Scope.TENANT : PlatformRole.Scope.PROJECT;
        if (!role.assignableIn(scope)) {
            throw ApiException.unprocessable("ROLE_SCOPE_MISMATCH",
                    role.code() + " cannot be assigned in this scope", null);
        }
        boolean tenantAdmin = allowed(workspace.tenantId(), workspace.actorId(), null, ROLE_ASSIGN, null);
        if (projectId == null) {
            if (!tenantAdmin) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
        } else {
            boolean projectManager = allowed(workspace.tenantId(), workspace.actorId(), projectId,
                    PROJECT_MEMBER_MANAGE, null);
            if (!tenantAdmin && !projectManager) {
                throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
            }
            if (!tenantAdmin) {
                Set<String> actorActions = new LinkedHashSet<>(effectiveFor(
                        workspace.tenantId(), workspace.actorId(), projectId).actions());
                if (!actorActions.containsAll(role.actions())) {
                    throw ApiException.forbidden("GRANT_EXCEEDS_ACTOR",
                            "Cannot grant a role whose actions exceed the actor's own project permissions");
                }
            }
            if (!repository.projectExists(workspace.tenantId(), projectId)) {
                throw ApiException.notFound("PROJECT_NOT_FOUND", "Project not found");
            }
        }
        return new RoleAssignmentContext(userId, role, projectId);
    }

    private boolean allowed(UUID tenantId, UUID userId, UUID projectId, String action, UUID submittedBy) {
        try {
            return decide(tenantId, userId, projectId, action, submittedBy).allowed();
        } catch (ApiException e) {
            if ("UNKNOWN_ACTION".equals(e.code())) return false;
            throw e;
        }
    }

    private List<String> roles(UUID tenantId, UUID userId, UUID projectId) {
        Set<String> roles = new LinkedHashSet<>(repository.activeTenantRoles(tenantId, userId));
        if (projectId != null) roles.addAll(repository.activeProjectRoles(tenantId, projectId, userId));
        return new ArrayList<>(roles);
    }

    private AccessDecision denied(String reason, String message) {
        return new AccessDecision(false, reason, message, List.of());
    }

    private record RoleAssignmentContext(UUID userId, PlatformRole role, UUID projectId) {}
}
