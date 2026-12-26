package com.loomai.control.identity;

import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessInterceptorPermissionTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000006");
    private static final UUID PROJECT = UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524");

    private AccessService access;
    private WorkspaceContext workspace;
    private AuditTrailService audit;
    private AccessInterceptor interceptor;

    @BeforeEach
    void setUp() {
        access = mock(AccessService.class);
        workspace = mock(WorkspaceContext.class);
        audit = mock(AuditTrailService.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        interceptor = new AccessInterceptor(access, workspace, mock(DSLContext.class), audit);
    }

    private MockHttpServletRequest requirePost() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/projects/" + PROJECT + "/requirements");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/projects/{projectId}/requirements");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));
        return request;
    }

    @Test
    void readableProjectWithoutSpecEditReturnsActionable403InsteadOfResourceNotFound() {
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "spec.edit")).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(true);

        assertThatThrownBy(() -> interceptor.preHandle(requirePost(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    org.assertj.core.api.Assertions.assertThat(api.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    org.assertj.core.api.Assertions.assertThat(api.code()).isEqualTo("POLICY_DENIED");
                    org.assertj.core.api.Assertions.assertThat(api.getMessage()).contains("spec.edit");
                });
        verify(audit).record(org.mockito.ArgumentMatchers.eq(PROJECT), org.mockito.ArgumentMatchers.eq("user"),
                org.mockito.ArgumentMatchers.eq(ACTOR.toString()), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("access.denied"), org.mockito.ArgumentMatchers.eq("apiRoute"),
                org.mockito.ArgumentMatchers.eq("/v1/projects/{projectId}/requirements"), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void callerWhoCannotReadProjectStillGetsMasked404() {
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "spec.edit")).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(false);

        assertThatThrownBy(() -> interceptor.preHandle(requirePost(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> org.assertj.core.api.Assertions.assertThat(((ApiException) ex).status()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private MockHttpServletRequest requireReadProject() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/projects/" + PROJECT);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/projects/{projectId}");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));
        return request;
    }

    @Test
    void platformAdminWithRoleAssignCanReadProjectHeaderForAccessPage() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("project.read", "role.assign")))
                .thenReturn(true);

        org.assertj.core.api.Assertions.assertThat(
                        interceptor.preHandle(requireReadProject(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isTrue();
    }

    @Test
    void projectHeaderStillDeniesCallerWithoutProjectReadOrRoleAssign() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("project.read", "role.assign")))
                .thenReturn(false);

        assertThatThrownBy(() -> interceptor.preHandle(requireReadProject(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(api.code()).isEqualTo("POLICY_DENIED");
                });
    }

    private MockHttpServletRequest requireDeleteProject() {
        MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/v1/projects/" + PROJECT);
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/projects/{projectId}");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));
        return request;
    }

    @Test
    void deletingProjectRequiresProjectDeleteAction() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("project.delete"))).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(true);

        assertThatThrownBy(() -> interceptor.preHandle(requireDeleteProject(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    org.assertj.core.api.Assertions.assertThat(api.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    org.assertj.core.api.Assertions.assertThat(api.getMessage()).contains("project.delete");
                });
    }

    @Test
    void projectOwnerWithProjectDeletePassesInterceptor() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("project.delete"))).thenReturn(true);

        org.assertj.core.api.Assertions.assertThat(
                        interceptor.preHandle(requireDeleteProject(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isTrue();
    }

    private MockHttpServletRequest confirmAppSpec(UUID appSpecId) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/app-specs/" + appSpecId + "/confirm");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/app-specs/{appSpecId}/confirm");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("appSpecId", appSpecId.toString()));
        return request;
    }

    private AccessInterceptor interceptorWithProjectLookup() {
        DSLContext db = mock(DSLContext.class);
        Record row = mock(Record.class);
        when(row.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(row);
        return new AccessInterceptor(access, workspace, db, audit);
    }

    @Test
    void builderWithSpecConfirmPassesAppSpecConfirmRoute() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("spec.confirm"))).thenReturn(true);

        assertThat(interceptorWithProjectLookup().preHandle(
                confirmAppSpec(UUID.randomUUID()), new MockHttpServletResponse(), mock(HandlerMethod.class))).isTrue();
    }

    @Test
    void appSpecConfirmRouteDeniesCallerWithoutSpecConfirm() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("spec.confirm"))).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(true);

        assertThatThrownBy(() -> interceptorWithProjectLookup().preHandle(
                confirmAppSpec(UUID.randomUUID()), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(api.getMessage()).contains("spec.confirm");
                });
    }

    private MockHttpServletRequest startableProcesses() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/projects/" + PROJECT + "/runtime-processes");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/projects/{projectId}/runtime-processes");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));
        return request;
    }

    @Test
    void runtimeUserCanListStartableProcessesWithRuntimeAccess() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("runtime.access"))).thenReturn(true);

        org.assertj.core.api.Assertions.assertThat(
                        interceptor.preHandle(startableProcesses(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isTrue();
    }

    @Test
    void startableProcessesRouteDeniesCallerWithoutRuntimeAccess() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("runtime.access"))).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(false);

        assertThatThrownBy(() -> interceptor.preHandle(startableProcesses(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.code()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }

    @Test
    void runtimeUserCanReadMyApplicationsRuntimeViewWithRuntimeAccess() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("runtime.access"))).thenReturn(true);

        assertThat(interceptor.preHandle(myApplicationsView(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isTrue();
    }

    @Test
    void myApplicationsRuntimeViewDeniesCallerWithoutRuntimeAccess() {
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("runtime.access"))).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "project.read")).thenReturn(false);

        assertThatThrownBy(() -> interceptor.preHandle(myApplicationsView(), new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(api.code()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }

    @Test
    void doneViewScaffoldRequiresArtifactEditNotJustRuntimeAccess() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST",
                "/v1/projects/" + PROJECT + "/view-designer/done-view");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/v1/projects/{projectId}/view-designer/done-view");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));

        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("artifact.edit"))).thenReturn(false);
        when(access.hasActionGrant(TENANT, ACTOR, PROJECT, "artifact.edit")).thenReturn(false);
        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("runtime.access"))).thenReturn(true);
        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), mock(HandlerMethod.class)))
                .isInstanceOf(ApiException.class);

        when(access.hasAnyActionGrant(TENANT, ACTOR, PROJECT, java.util.Set.of("artifact.edit"))).thenReturn(true);
        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), mock(HandlerMethod.class))).isTrue();
    }

    private MockHttpServletRequest myApplicationsView() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET",
                "/v1/projects/" + PROJECT + "/runtime-views/my-applications");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/v1/projects/{projectId}/runtime-views/my-applications");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("projectId", PROJECT.toString()));
        return request;
    }
}
