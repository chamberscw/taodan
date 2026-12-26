package com.loomai.control.project;

import com.loomai.control.access.AccessRepository;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.WorkspaceContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000002");

    @Test
    void creatingProjectGrantsCreatorAppOwnerRole() {
        ProjectRepository repository = mock(ProjectRepository.class);
        AccessRepository access = mock(AccessRepository.class);
        AccessService accessService = mock(AccessService.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        when(repository.findById(eq(TENANT), any(UUID.class))).thenAnswer(invocation -> {
            UUID id = invocation.getArgument(1);
            return Optional.of(new Project(id, "采购项目", "desc", "active", 0, null, Instant.now(), Instant.now()));
        });
        ProjectService service = new ProjectService(repository, access, accessService, workspace);

        Project created = service.create(new CreateProjectRequest("  采购项目  ", "desc"));

        ArgumentCaptor<UUID> id = ArgumentCaptor.forClass(UUID.class);
        verify(access).upsertProjectRole(eq(TENANT), id.capture(), eq(ACTOR), eq("app_owner"), eq(ACTOR));
        assertThat(id.getValue()).isEqualTo(created.id());
        verify(repository).insert(eq(created.id()), eq(TENANT), eq(ACTOR), eq("采购项目"), eq("desc"));
        verify(access).audit(eq(TENANT), eq(created.id()), eq(ACTOR), eq("access.role.granted"),
                eq(ACTOR), eq("app_owner"), eq(created.id()));
    }

    @Test
    void listOnlyReturnsProjectsWhereActorHasAnActiveRole() {
        UUID visibleProject = UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524");
        UUID hiddenProject = UUID.fromString("01a2a0c4-1111-7000-8000-000000000099");
        ProjectRepository repository = mock(ProjectRepository.class);
        AccessService access = mock(AccessService.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        Project visible = new Project(visibleProject, "可见", null, "active", 0, null, Instant.now(), Instant.now());
        Project hidden = new Project(hiddenProject, "不可见", null, "active", 0, null, Instant.now(), Instant.now());
        when(repository.findAll(TENANT)).thenReturn(java.util.List.of(visible, hidden));
        when(access.hasTenantRole(TENANT, ACTOR)).thenReturn(false);
        when(access.projectRoles(TENANT, ACTOR)).thenReturn(java.util.Map.of(visibleProject, java.util.List.of("builder")));
        ProjectService service = new ProjectService(repository, mock(AccessRepository.class), access, workspace);

        var page = service.list();

        org.assertj.core.api.Assertions.assertThat(page.items()).extracting(Project::id).containsExactly(visibleProject);
    }

    @Test
    void listReturnsEveryProjectWhenActorHoldsATenantRole() {
        ProjectRepository repository = mock(ProjectRepository.class);
        AccessService access = mock(AccessService.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        Project first = new Project(UUID.randomUUID(), "一", null, "active", 0, null, Instant.now(), Instant.now());
        Project second = new Project(UUID.randomUUID(), "二", null, "active", 0, null, Instant.now(), Instant.now());
        when(repository.findAll(TENANT)).thenReturn(java.util.List.of(first, second));
        when(access.hasTenantRole(TENANT, ACTOR)).thenReturn(true);
        ProjectService service = new ProjectService(repository, mock(AccessRepository.class), access, workspace);

        var page = service.list();

        org.assertj.core.api.Assertions.assertThat(page.items()).extracting(Project::id).containsExactly(first.id(), second.id());
        verify(access, org.mockito.Mockito.never()).projectRoles(TENANT, ACTOR);
    }
}
