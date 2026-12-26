package com.loomai.control.project;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.requirement.RequirementAttachmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hard-deletes a project and all project-scoped rows in one transaction.
 *
 * <p>Authorization (project.delete) is enforced by AccessInterceptor on
 * DELETE /v1/projects/{projectId}; this service only verifies the project
 * exists inside the caller's tenant before cascading. Audit events are
 * append-only and survive the deletion; a {@code project.deleted} event is
 * appended with the project id so the deletion stays traceable.</p>
 */
@Service
public class ProjectDeletionService {
    private static final Logger log = LoggerFactory.getLogger(ProjectDeletionService.class);

    private final ProjectRepository repository;
    private final RequirementAttachmentRepository attachments;
    private final AuditTrailService audit;
    private final WorkspaceContext workspace;
    private final Path storageRoot;

    public ProjectDeletionService(ProjectRepository repository, RequirementAttachmentRepository attachments,
                                  AuditTrailService audit, WorkspaceContext workspace,
                                  @Value("${loom.storage.root:./data/uploads}") String storageRoot) {
        this.repository = repository;
        this.attachments = attachments;
        this.audit = audit;
        this.workspace = workspace;
        this.storageRoot = Paths.get(storageRoot).toAbsolutePath().normalize();
    }

    @Transactional
    public void delete(UUID projectId) {
        UUID tenant = workspace.tenantId();
        Project project = repository.findById(tenant, projectId)
                .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "Project not found"));
        List<String> storageKeys = attachments.storageKeysForProject(tenant, projectId);
        repository.deleteCascade(tenant, projectId);
        removeStoredFiles(storageKeys);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("name", project.name());
        detail.put("draftRevision", project.draftRevision());
        detail.put("attachmentsRemoved", storageKeys.size());
        audit.record(projectId, "user", workspace.actorId().toString(), null, "project.deleted", "project",
                projectId.toString(), null, detail);
    }

    /** Best-effort blob cleanup: the DB rows are already gone, so a missing file is not an error. */
    private void removeStoredFiles(List<String> storageKeys) {
        for (String key : storageKeys) {
            if (key == null || key.isBlank()) continue;
            try {
                Path file = storageRoot.resolve(key).normalize();
                if (!file.startsWith(storageRoot)) {
                    log.warn("Skipping attachment outside storage root: {}", key);
                    continue;
                }
                Files.deleteIfExists(file);
            } catch (IOException | RuntimeException e) {
                log.warn("Could not remove attachment {} for a deleted project: {}", key, e.toString());
            }
        }
    }
}
