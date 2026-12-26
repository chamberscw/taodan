package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.engine.EngineAdapterService;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DoneViewScaffoldServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("019b1000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000003");

    private final ObjectMapper json = new ObjectMapper();
    private ProjectService projects;
    private ArtifactRepository artifacts;
    private EngineAdapterService engine;
    private AuditTrailService audit;
    private DoneViewScaffoldService service;

    @BeforeEach
    void setUp() {
        projects = mock(ProjectService.class);
        artifacts = mock(ArtifactRepository.class);
        engine = mock(EngineAdapterService.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        audit = mock(AuditTrailService.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        when(projects.get(PROJECT)).thenReturn(new Project(PROJECT, "员工请假", null, "active", 1, null,
                Instant.now(), Instant.now()));
        when(artifacts.findByKey(eq(TENANT), eq(PROJECT), eq("view"), anyString())).thenReturn(Optional.empty());
        service = new DoneViewScaffoldService(projects, artifacts, engine, workspace, audit, json);
    }

    @Test
    void createsDefaultDoneViewExcludingRoleDeniedColumnsAndWritesAudit() throws Exception {
        String todoSpec = "{\"title\":\"待我审批\",\"kind\":\"workbench\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[{\"fieldRef\":\"field.leaveType\",\"label\":\"请假类型\",\"format\":\"badge\",\"sortable\":true},"
                + "{\"fieldRef\":\"field.secret\",\"label\":\"机密\",\"format\":\"text\",\"sortable\":false}],"
                + "\"filters\":[{\"id\":\"filter.leaveType\",\"fieldRef\":\"field.leaveType\",\"label\":\"请假类型\",\"control\":\"select\"}],"
                + "\"roleBindings\":[{\"roleId\":\"role.approver\",\"isDefault\":true}]}";
        String formJson = "{\"spec\":{\"title\":\"请假\",\"fields\":[{\"id\":\"field.leaveType\",\"key\":\"leaveType\",\"label\":\"请假类型\",\"type\":\"select\"},"
                + "{\"id\":\"field.secret\",\"key\":\"secret\",\"label\":\"机密\",\"type\":\"text\"}]}}";
        String permJson = "{\"spec\":{\"grants\":[{\"roleId\":\"role.approver\",\"fieldRules\":[{\"fieldRef\":\"field.secret\",\"access\":\"none\"}]}]}}";
        List<ArtifactDetail> docs = List.of(
                artifact("view", "view.leave.todo", "{\"apiVersion\":\"loom.dev/v1\",\"kind\":\"ViewDef\",\"spec\":" + todoSpec + "}"),
                artifact("form", "form.leave", formJson),
                artifact("permission", "perm.leave", permJson));
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(docs);
        when(engine.validate(eq("view"), any())).thenReturn(
                new EngineAdapterService.ValidationResult("view", "1", true, "d", List.of(), "t"));
        when(artifacts.createManualArtifact(eq(TENANT), eq(PROJECT), eq(ACTOR), eq("view"), eq("view.leave.done"), any(), anyString()))
                .thenAnswer(inv -> new ArtifactDetail(Ids.uuidv7(), PROJECT, "view", inv.getArgument(4),
                        Ids.uuidv7(), 1, inv.getArgument(6), inv.getArgument(5), Instant.now()));

        DoneViewScaffoldService.DoneViewScaffold result = service.ensureDoneView(PROJECT);

        assertThat(result.created()).isTrue();
        assertThat(result.artifactKey()).isEqualTo("view.leave.done");
        ArgumentCaptor<JsonNode> captor = ArgumentCaptor.forClass(JsonNode.class);
        verify(artifacts).createManualArtifact(eq(TENANT), eq(PROJECT), eq(ACTOR), eq("view"),
                eq("view.leave.done"), captor.capture(), anyString());
        JsonNode content = captor.getValue();
        assertThat(content.path("apiVersion").asText()).isEqualTo("loom.dev/v1");
        assertThat(content.path("kind").asText()).isEqualTo("ViewDef");
        assertThat(content.path("spec").path("title").asText()).isEqualTo("我的已办");
        assertThat(content.path("spec").path("dataSource").path("entityId").asText()).isEqualTo("entity.leave");
        assertThat(content.path("spec").path("columns")).hasSize(1);
        assertThat(content.path("spec").path("columns").get(0).path("fieldRef").asText()).isEqualTo("field.leaveType");
        assertThat(content.path("spec").path("rowActions").get(0).path("label").asText()).isEqualTo("查看详情");
        assertThat(content.path("spec").path("roleBindings").get(0).path("roleId").asText()).isEqualTo("role.approver");
        verify(audit).record(eq(PROJECT), eq("user"), eq(ACTOR.toString()), any(), eq("artifact.manual_imported"),
                eq("artifact"), anyString(), eq("1"), any());
    }

    @Test
    void returnsExistingDoneViewWithoutCreatingDuplicate() throws Exception {
        ArtifactDetail done = artifact("view", "view.leave.done",
                "{\"apiVersion\":\"loom.dev/v1\",\"kind\":\"ViewDef\",\"spec\":{\"title\":\"我的已办\",\"kind\":\"workbench\","
                        + "\"dataSource\":{\"entityId\":\"entity.leave\"},\"columns\":[{\"fieldRef\":\"field.leaveType\"}]}}");
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(List.of(done));

        DoneViewScaffoldService.DoneViewScaffold result = service.ensureDoneView(PROJECT);

        assertThat(result.created()).isFalse();
        assertThat(result.artifactKey()).isEqualTo("view.leave.done");
        assertThat(result.artifactId()).isEqualTo(done.id());
        verify(artifacts, never()).createManualArtifact(any(), any(), any(), anyString(), anyString(), any(), anyString());
        verify(engine, never()).validate(anyString(), any());
        verify(audit, never()).record(any(), anyString(), anyString(), any(), anyString(), anyString(), anyString(), anyString(), any());
    }

    private ArtifactDetail artifact(String kind, String key, String content) throws Exception {
        return new ArtifactDetail(Ids.uuidv7(), PROJECT, kind, key, Ids.uuidv7(), 1, "digest", json.readTree(content), Instant.now());
    }
}
