package com.loomai.control.access;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("019b1000-0000-7000-8000-000000000001");
    private static final UUID ADMIN = UUID.fromString("019b0000-0000-7000-8000-000000000002");
    private static final UUID OWNER = UUID.fromString("019b0000-0000-7000-8000-000000000003");
    private static final UUID APPROVER = UUID.fromString("019b0000-0000-7000-8000-000000000004");
    private static final UUID GRANTEE = UUID.fromString("019b0000-0000-7000-8000-000000000005");

    private AccessRepository repository;
    private WorkspaceContext workspace;
    private AccessService service;

    @BeforeEach
    void setUp() {
        repository = mock(AccessRepository.class);
        workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ADMIN);
        service = new AccessService(repository, workspace);
    }

    @Test
    void centralGrantHelpersAreDefaultDenyAndIntersectTenantAndProjectRoles() {
        when(repository.activeTenantRoles(TENANT, ADMIN)).thenReturn(List.of("platform_admin"));
        when(repository.activeProjectRoles(TENANT, PROJECT, ADMIN)).thenReturn(List.of("app_owner"));
        assertThat(service.hasActionGrant(TENANT, ADMIN, PROJECT, "tenant.model_gateway.manage")).isTrue();
        assertThat(service.hasActionGrant(TENANT, ADMIN, PROJECT, "artifact.edit")).isTrue();
        assertThat(service.hasActionGrant(TENANT, ADMIN, null, "artifact.edit")).isFalse();
        when(repository.hasAnyActiveRole(TENANT, GRANTEE)).thenReturn(false);
        assertThat(service.hasAnyActiveRole(TENANT, GRANTEE)).isFalse();
    }

    @Test
    void multiActionGrantCheckResolvesRolesOnceAndRejectsUnknownActions() {
        when(repository.activeTenantRoles(TENANT, GRANTEE)).thenReturn(List.of());
        when(repository.activeProjectRoles(TENANT, PROJECT, GRANTEE)).thenReturn(List.of("builder"));

        assertThat(service.hasAnyActionGrant(TENANT, GRANTEE, PROJECT, java.util.Set.of("release.approve", "artifact.edit"))).isTrue();
        verify(repository, org.mockito.Mockito.times(1)).activeTenantRoles(TENANT, GRANTEE);
        verify(repository, org.mockito.Mockito.times(1)).activeProjectRoles(TENANT, PROJECT, GRANTEE);

        assertThat(service.hasAnyActionGrant(TENANT, GRANTEE, PROJECT, java.util.Set.of("tenant.manage"))).isFalse();
        assertThat(service.hasAnyActionGrant(TENANT, GRANTEE, PROJECT, java.util.Set.of("unknown.action"))).isFalse();
        assertThat(service.hasAnyActionGrant(TENANT, GRANTEE, PROJECT, java.util.Set.of())).isFalse();
    }

    @Test
    void projectRolesAreReturnedGroupedByProjectForListFiltering() {
        when(repository.activeProjectRolesByProject(TENANT, GRANTEE))
                .thenReturn(java.util.Map.of(PROJECT, List.of("builder")));
        when(repository.activeTenantRoles(TENANT, GRANTEE)).thenReturn(List.of());
        assertThat(service.projectRoles(TENANT, GRANTEE)).containsOnlyKeys(PROJECT);
        assertThat(service.hasTenantRole(TENANT, GRANTEE)).isFalse();
    }

    @Test
    void defaultDenyAndApplicationRolesNeverGrantPlatformPermissions() {
        when(repository.activeProjectRoles(TENANT, PROJECT, GRANTEE))
                .thenReturn(List.of("role.purchase_specialist"));

        var denied = service.decide(TENANT, GRANTEE, PROJECT, "artifact.edit", null);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.reason()).isEqualTo("NO_GRANT");
    }

    @Test
    void platformAdminHasTenantControlsButNotReleaseApprovalOrArtifactEditing() {
        when(repository.activeTenantRoles(TENANT, ADMIN)).thenReturn(List.of("platform_admin"));

        assertThat(service.decide(TENANT, ADMIN, PROJECT, "tenant.model_gateway.manage", null).allowed()).isTrue();
        assertThat(service.decide(TENANT, ADMIN, PROJECT, "role.assign", null).allowed()).isTrue();
        assertThat(service.decide(TENANT, ADMIN, PROJECT, "artifact.edit", null).allowed()).isFalse();
        assertThat(service.decide(TENANT, ADMIN, PROJECT, "release.approve", null).allowed()).isFalse();
        assertThat(PlatformRole.roleCodesWithAction("release.approve")).containsExactly("release_approver");
        assertThat(PlatformRole.roleCodesWithAction("role.assign")).containsExactly("platform_admin");
        assertThat(PlatformRole.roleCodesWithAction("tenant.model_gateway.manage")).containsExactly("platform_admin");
        assertThat(PlatformRole.roleCodesWithAction("project.delete")).containsExactly("app_owner");
        assertThat(service.hasActionGrant(TENANT, ADMIN, PROJECT, "project.delete")).isFalse();
    }

    @Test
    void builderAndAppOwnerCanConfirmAppSpecButReadOnlyRolesCannot() {
        assertThat(PlatformRole.roleCodesWithAction("spec.confirm"))
                .contains("app_owner", "builder", "business_owner")
                .doesNotContain("auditor", "release_approver", "runtime_user", "platform_admin");
        when(repository.activeProjectRoles(TENANT, PROJECT, OWNER)).thenReturn(List.of("builder"));
        when(repository.activeProjectRoles(TENANT, PROJECT, APPROVER)).thenReturn(List.of("business_owner"));

        assertThat(service.decide(TENANT, OWNER, PROJECT, "spec.confirm", null).allowed()).isTrue();
        assertThat(service.decide(TENANT, APPROVER, PROJECT, "spec.confirm", null).allowed()).isTrue();
        assertThat(service.decide(TENANT, APPROVER, PROJECT, "artifact.edit", null).allowed()).isFalse();
    }

    @Test
    void releaseApproverCannotApproveOwnSubmission() {
        when(repository.activeProjectRoles(TENANT, PROJECT, APPROVER)).thenReturn(List.of("release_approver"));

        assertThat(service.decide(TENANT, APPROVER, PROJECT, "release.approve", ADMIN).allowed()).isTrue();

        var self = service.decide(TENANT, APPROVER, PROJECT, "release.approve", APPROVER);
        assertThat(self.allowed()).isFalse();
        assertThat(self.reason()).isEqualTo("SOD_APPLICANT_APPROVER");

        var missingContext = service.decide(TENANT, APPROVER, PROJECT, "release.approve", null);
        assertThat(missingContext.allowed()).isFalse();
        assertThat(missingContext.reason()).isEqualTo("SOD_CONTEXT_REQUIRED");
    }

    @Test
    void projectOwnerCanGrantBuilderButCannotGrantRoleWithActionsTheyDoNotHold() {
        when(workspace.actorId()).thenReturn(OWNER);
        when(repository.activeProjectRoles(TENANT, PROJECT, OWNER)).thenReturn(List.of("app_owner"));
        when(repository.projectExists(TENANT, PROJECT)).thenReturn(true);

        service.assign(new RoleAssignmentRequest(GRANTEE, "builder", PROJECT));
        verify(repository).upsertProjectRole(TENANT, PROJECT, GRANTEE, "builder", OWNER);

        assertThatThrownBy(() -> service.assign(new RoleAssignmentRequest(GRANTEE, "release_approver", PROJECT)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo("GRANT_EXCEEDS_ACTOR");
        verify(repository, never()).upsertProjectRole(TENANT, PROJECT, GRANTEE, "release_approver", OWNER);
    }

    @Test
    void projectAdminRoleAndLastAdminRevocationAreBlocked() {
        when(repository.activeTenantRoles(TENANT, ADMIN)).thenReturn(List.of("platform_admin"));
        when(repository.countActiveTenantRole(TENANT, "platform_admin")).thenReturn(1L);

        assertThatThrownBy(() -> service.assign(new RoleAssignmentRequest(GRANTEE, "platform_admin", PROJECT)))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo("ROLE_SCOPE_MISMATCH");

        assertThatThrownBy(() -> service.revoke(ADMIN, "platform_admin", null))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo("LAST_PLATFORM_ADMIN");
    }
}
