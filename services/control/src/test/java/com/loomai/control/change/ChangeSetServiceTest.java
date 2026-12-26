package com.loomai.control.change;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.collaboration.ElementLockService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectRepository;
import com.loomai.control.project.ProjectService;
import com.loomai.control.validation.LayeredValidationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeSetServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000003");
    private static final UUID PROJECT = UUID.fromString("01a2a6be-6fbc-76ef-8b08-fee1beb68586");
    private static final UUID CHANGE_SET = UUID.fromString("01a2a724-6d6e-71e1-aa2a-fcfe35cbffd3");
    private static final UUID GROUP = UUID.fromString("01a2a724-6d6f-70e0-8a17-90b2f04f2d1c");

    private ChangeSetRepository repository;
    private WorkspaceContext workspace;
    private ChangeSetService service;

    @BeforeEach
    void setUp() {
        repository = mock(ChangeSetRepository.class);
        workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        service = new ChangeSetService(repository, mock(ProjectRepository.class), mock(ProjectService.class),
                mock(ArtifactRepository.class), workspace, new ObjectMapper(),
                mock(LayeredValidationService.class), mock(ElementLockService.class));
    }

    @Test
    void rejectMarksOpenStaleChangeSetRejectedWithGroupDecisionAndAudit() {
        when(repository.findDetail(TENANT, CHANGE_SET))
                .thenReturn(Optional.of(detail("in_review", 1, 4)))
                .thenReturn(Optional.of(detail("rejected", 1, 4)));

        ChangeSetDetail result = service.reject(CHANGE_SET, new RejectChangeSetRequest("基于旧草稿，已重新创建"));

        assertThat(result.status()).isEqualTo("rejected");
        verify(repository).updateDecisionState(TENANT, CHANGE_SET, GROUP, "rejected");
        verify(repository).markRejected(TENANT, CHANGE_SET, ACTOR);
        verify(repository).insertAudit(eq(TENANT), eq(PROJECT), eq(ACTOR), eq("changeset.rejected"),
                eq(CHANGE_SET), eq(1L), any(), contains("\"stale\":true"));
    }

    @Test
    void rejectTreatsBlankReasonAsNull() {
        when(repository.findDetail(TENANT, CHANGE_SET))
                .thenReturn(Optional.of(detail("open", 2, 2)))
                .thenReturn(Optional.of(detail("rejected", 2, 2)));

        service.reject(CHANGE_SET, new RejectChangeSetRequest("   "));

        verify(repository).insertAudit(eq(TENANT), eq(PROJECT), eq(ACTOR), eq("changeset.rejected"),
                eq(CHANGE_SET), eq(2L), any(), contains("\"reason\":null"));
    }

    @Test
    void rejectRefusesChangeSetThatIsNoLongerOpen() {
        when(repository.findDetail(TENANT, CHANGE_SET)).thenReturn(Optional.of(detail("applied", 2, 3)));

        assertThatThrownBy(() -> service.reject(CHANGE_SET, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.code()).isEqualTo("INVALID_STATE");
                });
        verify(repository, never()).markRejected(any(), any(), any());
        verify(repository, never()).insertAudit(any(), any(), any(), anyString(), any(), eq(0L), any(), any());
    }

    private static ChangeSetDetail detail(String status, long baseRevision, long draftRevision) {
        return new ChangeSetDetail(CHANGE_SET, PROJECT, baseRevision, draftRevision, null, "manual", status,
                "explicit", null, "视图设计器：我的申请",
                List.of(new ChangeSetDetail.AtomicGroup(GROUP, 1, "pending", "R2", "manual batch")),
                List.of(), null);
    }
}
