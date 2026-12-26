package com.loomai.control.project;

import com.loomai.control.access.AccessRepository;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.PageResponse;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class ProjectService {
    private final ProjectRepository repository;
    private final AccessRepository accessRepository;
    private final AccessService access;
    private final WorkspaceContext workspace;

    public ProjectService(ProjectRepository repository, AccessRepository accessRepository, AccessService access,
                          WorkspaceContext workspace) {
        this.repository = repository;
        this.accessRepository = accessRepository;
        this.access = access;
        this.workspace = workspace;
    }

    public PageResponse<Project> list() {
        // The home list must reflect the same project-level roles as AccessInterceptor.
        // Tenant-level roles (for example auditor/platform_admin) see all projects;
        // a project-scoped builder only sees projects to which they were assigned.
        // Roles are resolved in two fixed queries (tenant + all project assignments)
        // instead of two queries per project.
        UUID tenant = workspace.tenantId(), actor = workspace.actorId();
        var all = repository.findAll(tenant);
        if (access.hasTenantRole(tenant, actor)) return PageResponse.of(all);
        var projectRoles = access.projectRoles(tenant, actor);
        return PageResponse.of(all.stream()
                .filter(project -> !projectRoles.getOrDefault(project.id(), java.util.List.of()).isEmpty())
                .toList());
    }

    public Project get(UUID id) {
        return repository.findById(workspace.tenantId(), id)
                .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "Project not found"));
    }

    @Transactional
    public Project create(CreateProjectRequest request) {
        UUID id = Ids.uuidv7();
        try {
            repository.insert(id, workspace.tenantId(), workspace.actorId(), request.name().trim(),
                    request.description());
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("PROJECT_NAME_EXISTS", "A project with this name already exists", null);
        }
        // A project creator needs an explicit project-level role: platform_admin alone has no
        // project.read / artifact.edit. Without this grant the new project appears in the list
        // but its detail page (and every project-scoped endpoint) is masked as 404.
        accessRepository.upsertProjectRole(workspace.tenantId(), id, workspace.actorId(), "app_owner", workspace.actorId());
        accessRepository.audit(workspace.tenantId(), id, workspace.actorId(), "access.role.granted",
                workspace.actorId(), "app_owner", id);
        return get(id);
    }
}
