package com.loomai.control.project;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.requirement.RequirementAttachmentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectDeletionServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000002");
    private static final UUID PROJECT = UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524");

    @Test
    void deleteCascadesRemovesStoredAttachmentsAndRecordsAudit(@TempDir Path tempDir) throws Exception {
        Path storageRoot = Files.createDirectories(tempDir.resolve("uploads"));
        Path pdf = Files.writeString(Files.createDirectories(storageRoot.resolve(TENANT.toString())).resolve("att.pdf"), "pdf");
        ProjectRepository repository = mock(ProjectRepository.class);
        RequirementAttachmentRepository attachments = mock(RequirementAttachmentRepository.class);
        AuditTrailService audit = mock(AuditTrailService.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        when(repository.findById(TENANT, PROJECT))
                .thenReturn(Optional.of(new Project(PROJECT, "采购项目", "desc", "active", 3, null, Instant.now(), Instant.now())));
        when(attachments.storageKeysForProject(TENANT, PROJECT))
                .thenReturn(List.of(TENANT + "/att.pdf", TENANT + "/missing.txt"));
        ProjectDeletionService service = new ProjectDeletionService(repository, attachments, audit, workspace, storageRoot.toString());

        service.delete(PROJECT);

        verify(repository).deleteCascade(TENANT, PROJECT);
        assertThat(Files.exists(pdf)).isFalse();

        ArgumentCaptor<Object> detail = ArgumentCaptor.forClass(Object.class);
        verify(audit).record(eq(PROJECT), eq("user"), eq(ACTOR.toString()), isNull(), eq("project.deleted"),
                eq("project"), eq(PROJECT.toString()), isNull(), detail.capture());
        assertThat(detail.getValue()).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> recorded = (Map<String, Object>) detail.getValue();
        assertThat(recorded)
                .containsEntry("name", "采购项目")
                .containsEntry("draftRevision", 3L)
                .containsEntry("attachmentsRemoved", 2);
    }

    @Test
    void missingProjectIs404AndNothingIsDeleted() {
        ProjectRepository repository = mock(ProjectRepository.class);
        RequirementAttachmentRepository attachments = mock(RequirementAttachmentRepository.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(repository.findById(TENANT, PROJECT)).thenReturn(Optional.empty());
        ProjectDeletionService service = new ProjectDeletionService(repository, attachments, mock(AuditTrailService.class),
                workspace, "/tmp/unused");

        assertThatThrownBy(() -> service.delete(PROJECT))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status().value()).isEqualTo(404);
                    assertThat(api.code()).isEqualTo("PROJECT_NOT_FOUND");
                });
        verify(repository, never()).deleteCascade(any(), any());
        verify(attachments, never()).storageKeysForProject(any(), any());
    }

    @Test
    void attachmentKeysEscapingStorageRootAreNotRemoved(@TempDir Path tempDir) throws Exception {
        Path storageRoot = Files.createDirectories(tempDir.resolve("uploads"));
        Path outside = Files.writeString(tempDir.resolve("outside.txt"), "keep");
        ProjectRepository repository = mock(ProjectRepository.class);
        RequirementAttachmentRepository attachments = mock(RequirementAttachmentRepository.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        when(repository.findById(TENANT, PROJECT))
                .thenReturn(Optional.of(new Project(PROJECT, "项目", null, "active", 0, null, Instant.now(), Instant.now())));
        when(attachments.storageKeysForProject(TENANT, PROJECT)).thenReturn(List.of("../outside.txt"));
        ProjectDeletionService service = new ProjectDeletionService(repository, attachments, mock(AuditTrailService.class),
                workspace, storageRoot.toString());

        service.delete(PROJECT);

        assertThat(Files.exists(outside)).isTrue();
    }
}
