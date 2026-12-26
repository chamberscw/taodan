package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.lowcode.FormEvaluationResult;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import com.loomai.control.release.ReleaseRoutingService;
import com.loomai.control.release.ReleaseService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessInstanceServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("019b1000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000007");
    private static final UUID RELEASE = UUID.fromString("019b2000-0000-7000-8000-000000000001");
    private static final UUID FORM_REV = UUID.fromString("019b3000-0000-7000-8000-000000000001");
    private static final UUID PROCESS_REV = UUID.fromString("019b3000-0000-7000-8000-000000000002");

    private static final String PROCESS_JSON = "{\"spec\":{\"processKey\":\"expense.purchase\",\"nodes\":["
            + "{\"id\":\"start\",\"type\":\"startEvent\"},"
            + "{\"id\":\"manager_approval\",\"type\":\"userTask\",\"name\":\"部门经理审批\",\"formRef\":\"form.expense.purchase\","
            + "\"assignment\":{\"kind\":\"role\",\"roleId\":\"role.department_manager\"}},"
            + "{\"id\":\"end\",\"type\":\"endEvent\"}],"
            + "\"flows\":[{\"id\":\"f1\",\"from\":\"start\",\"to\":\"manager_approval\"},"
            + "{\"id\":\"f2\",\"from\":\"manager_approval\",\"to\":\"end\"}]}}";
    private static final String FORM_JSON = "{\"spec\":{\"title\":\"采购付款申请\",\"fields\":["
            + "{\"id\":\"field.expense.amount\",\"key\":\"amount\",\"label\":\"付款金额\",\"type\":\"currency\",\"required\":true},"
            + "{\"id\":\"field.expense.type\",\"key\":\"expenseType\",\"label\":\"费用类型\",\"type\":\"select\",\"required\":true}]}}";

    private DSLContext db;
    private ObjectMapper json;
    private WorkspaceContext workspace;
    private ArtifactRepository artifacts;
    private ProjectService projects;
    private ReleaseRoutingService routing;
    private RuntimeDefinitionService definitions;
    private FormRuntimeService forms;
    private AccessService access;
    private ProcessRuntimeService runtime;
    private ProcessInstanceService service;

    @BeforeEach
    void setUp() {
        db = mock(DSLContext.class);
        json = new ObjectMapper();
        workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        projects = mock(ProjectService.class);
        when(projects.get(PROJECT)).thenReturn(new Project(PROJECT, "采购项目", null, "active", 0, RELEASE,
                Instant.now(), Instant.now()));
        artifacts = mock(ArtifactRepository.class);
        routing = mock(ReleaseRoutingService.class);
        when(routing.decide(eq(PROJECT), any())).thenReturn(new ReleaseRoutingService.RoutingDecision(
                PROJECT, "key", RELEASE, 1, null, "active", "active", 100, null, false, "PROJECT_ACTIVE_RELEASE"));
        definitions = mock(RuntimeDefinitionService.class);
        forms = mock(FormRuntimeService.class);
        access = mock(AccessService.class);
        when(access.applicationRoles(TENANT, PROJECT, ACTOR)).thenReturn(List.of("role.purchase_specialist"));
        runtime = mock(ProcessRuntimeService.class);
        service = new ProcessInstanceService(db, json, workspace, artifacts, projects,
                mock(ReleaseService.class), mock(AuditTrailService.class), runtime, routing, definitions, forms, access);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsStartableProcessesWithStartFormFromActiveRelease() {
        Record release = mock(Record.class);
        when(release.get("version_no", Integer.class)).thenReturn(1);
        when(release.get("manifest", String.class)).thenReturn("{\"artifacts\":["
                + "{\"kind\":\"form\",\"artifactKey\":\"form.expense.purchase\",\"revisionId\":\"" + FORM_REV + "\"},"
                + "{\"kind\":\"process\",\"artifactKey\":\"process.expense.purchase\",\"revisionId\":\"" + PROCESS_REV + "\"}]}");
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(release);
        Result<Record> revisions = mock(Result.class);
        doAnswer(invocation -> {
            java.util.function.Consumer<Record> consumer = invocation.getArgument(0);
            consumer.accept(revision(FORM_REV, FORM_JSON));
            consumer.accept(revision(PROCESS_REV, PROCESS_JSON));
            return null;
        }).when(revisions).forEach(any());
        when(db.fetch(anyString(), any(Object[].class))).thenReturn(revisions);

        List<ProcessInstanceService.StartableProcessView> processes = service.listStartableProcesses(PROJECT);

        assertThat(processes).hasSize(1);
        ProcessInstanceService.StartableProcessView process = processes.get(0);
        assertThat(process.processKey()).isEqualTo("expense.purchase");
        assertThat(process.name()).isEqualTo("采购付款申请");
        assertThat(process.releaseId()).isEqualTo(RELEASE);
        assertThat(process.releaseVersion()).isEqualTo(1);
        assertThat(process.startNodeId()).isEqualTo("start");
        assertThat(process.firstTaskNodeId()).isEqualTo("manager_approval");
        assertThat(process.firstTaskTitle()).isEqualTo("部门经理审批");
        assertThat(process.assigneeRoleId()).isEqualTo("role.department_manager");
        assertThat(process.assigneeKind()).isEqualTo("role");
        assertThat(process.formRef()).isEqualTo("form.expense.purchase");
        assertThat(process.form().path("spec").path("fields")).hasSize(2);
    }

    @Test
    void startableProcessListFallsBackToDraftArtifactsWhenNoActiveReleaseIsBound() throws Exception {
        when(routing.decide(eq(PROJECT), any())).thenThrow(
                ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null));
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(List.of(
                artifactDetail("form", "form.expense.purchase", FORM_JSON),
                artifactDetail("process", "process.expense.purchase", PROCESS_JSON)));
        Record holder = mock(Record.class);
        when(db.fetchOne(org.mockito.ArgumentMatchers.contains("application_role_assignment"), any(Object[].class)))
                .thenReturn(holder);

        List<ProcessInstanceService.StartableProcessView> processes = service.listStartableProcesses(PROJECT);

        assertThat(processes).hasSize(1);
        ProcessInstanceService.StartableProcessView process = processes.get(0);
        assertThat(process.processKey()).isEqualTo("expense.purchase");
        assertThat(process.name()).isEqualTo("采购付款申请");
        assertThat(process.releaseId()).isNull();
        assertThat(process.releaseVersion()).isNull();
        assertThat(process.firstTaskNodeId()).isEqualTo("manager_approval");
        assertThat(process.assigneeRoleId()).isEqualTo("role.department_manager");
        assertThat(process.assigneeKind()).isEqualTo("role");
        assertThat(process.form().path("spec").path("fields")).hasSize(2);
        verify(db, never()).fetchOne(org.mockito.ArgumentMatchers.contains("from control.release"), any(Object[].class));
    }

    @Test
    void startableProcessMarksInitiatorWhenAssigneeRoleHasNoHolders() throws Exception {
        when(routing.decide(eq(PROJECT), any())).thenThrow(
                ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null));
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(List.of(
                artifactDetail("form", "form.expense.purchase", FORM_JSON),
                artifactDetail("process", "process.expense.purchase", PROCESS_JSON)));
        when(db.fetchOne(org.mockito.ArgumentMatchers.contains("application_role_assignment"), any(Object[].class)))
                .thenReturn(null);

        List<ProcessInstanceService.StartableProcessView> processes = service.listStartableProcesses(PROJECT);

        assertThat(processes).hasSize(1);
        ProcessInstanceService.StartableProcessView process = processes.get(0);
        assertThat(process.firstTaskNodeId()).isEqualTo("manager_approval");
        assertThat(process.assigneeRoleId()).isNull();
        assertThat(process.assigneeKind()).isEqualTo("initiator");
    }

    @Test
    void startableProcessListIsEmptyWhenNoActiveReleaseAndNoDraftArtifacts() {
        when(routing.decide(eq(PROJECT), any())).thenThrow(
                ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null));
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(List.of());

        assertThat(service.listStartableProcesses(PROJECT)).isEmpty();
        verify(db, never()).fetchOne(anyString(), any(Object[].class));
    }

    @Test
    void createRejectsInvalidStartFormBeforeInsertingInstance() throws Exception {
        Record release = mock(Record.class);
        when(release.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(release.get("version_no", Integer.class)).thenReturn(1);
        when(release.get("manifest", String.class)).thenReturn("{}");
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(release);
        JsonNode process = json.readTree(PROCESS_JSON);
        JsonNode form = json.readTree(FORM_JSON);
        when(definitions.load(TENANT, RELEASE, "expense.purchase")).thenReturn(
                new RuntimeDefinitionService.Snapshot(RELEASE, 1, PROJECT, process,
                        Map.of("form.expense.purchase", form), Map.of()));
        when(forms.evaluateContent(any(), any(), eq(PROJECT))).thenReturn(new FormEvaluationResult(false,
                List.of(new FormEvaluationResult.FieldState("field.expense.amount", "amount", true, false, true,
                        List.of("REQUIRED:amount")))));

        assertThatThrownBy(() -> service.create(PROJECT, new ProcessInstanceService.CreateInstanceRequest(
                "expense.purchase", null, null, null, json.createObjectNode(), null)))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status().value()).isEqualTo(422);
                    assertThat(api.code()).isEqualTo("FORM_VALIDATION_FAILED");
                    assertThat(api.details().toString()).contains("REQUIRED:amount");
                });
        verify(db, never()).execute(anyString(), any(Object[].class));
        verify(runtime, never()).start(any());
    }

    @Test
    void createValidatesStartFormThenStartsInstanceWithActorAsInitiator() throws Exception {
        Record release = mock(Record.class);
        when(release.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(release.get("version_no", Integer.class)).thenReturn(1);
        when(release.get("manifest", String.class)).thenReturn("{}");
        Record instance = instanceRow(RELEASE, 1);
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(release, instance);
        JsonNode process = json.readTree(PROCESS_JSON);
        JsonNode form = json.readTree(FORM_JSON);
        when(definitions.load(TENANT, RELEASE, "expense.purchase")).thenReturn(
                new RuntimeDefinitionService.Snapshot(RELEASE, 1, PROJECT, process,
                        Map.of("form.expense.purchase", form), Map.of()));
        when(forms.evaluateContent(any(), any(), eq(PROJECT))).thenReturn(new FormEvaluationResult(true, List.of()));
        var data = json.createObjectNode().put("amount", "50000.00").put("expenseType", "goods");

        ProcessInstanceService.InstanceView created = service.create(PROJECT, new ProcessInstanceService.CreateInstanceRequest(
                "expense.purchase", null, null, null, data, null));

        assertThat(created.status()).isEqualTo("running");
        assertThat(created.initiatorId()).isEqualTo(ACTOR);
        assertThat(created.currentNodeId()).isEqualTo("manager_approval");
        verify(forms).evaluateContent(any(), any(), eq(PROJECT));
        verify(runtime).start(any(UUID.class));
    }

    @Test
    void createFallsBackToDraftDefinitionsWhenNoActiveReleaseExists() throws Exception {
        when(routing.decide(eq(PROJECT), any())).thenThrow(
                ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null));
        Record instance = instanceRow(null, null);
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(instance);
        JsonNode process = json.readTree(PROCESS_JSON);
        JsonNode form = json.readTree(FORM_JSON);
        when(definitions.loadDraft(TENANT, PROJECT, "expense.purchase")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process,
                        Map.of("form.expense.purchase", form), Map.of()));
        when(forms.evaluateContent(any(), any(), eq(PROJECT))).thenReturn(new FormEvaluationResult(true, List.of()));
        var data = json.createObjectNode().put("amount", "8000.00").put("expenseType", "goods");

        ProcessInstanceService.InstanceView created = service.create(PROJECT, new ProcessInstanceService.CreateInstanceRequest(
                "expense.purchase", null, null, null, data, null));

        assertThat(created.releaseId()).isNull();
        assertThat(created.releaseVersion()).isNull();
        assertThat(created.status()).isEqualTo("running");
        assertThat(created.currentNodeId()).isEqualTo("manager_approval");
        verify(definitions).loadDraft(TENANT, PROJECT, "expense.purchase");
        verify(forms).evaluateContent(any(), any(), eq(PROJECT));
        verify(runtime).start(any(UUID.class));
        verify(db, never()).fetchOne(org.mockito.ArgumentMatchers.contains("from control.release"), any(Object[].class));
    }

    @Test
    void detailReturnsPinnedFormsProcessTasksTimelineAndWithdrawFlag() throws Exception {
        UUID instanceId = UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524");
        Record instance = instanceRow(RELEASE, 1);
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(instance);
        JsonNode process = json.readTree(PROCESS_JSON);
        JsonNode form = json.readTree(FORM_JSON);
        when(definitions.load(TENANT, RELEASE, "expense.purchase")).thenReturn(
                new RuntimeDefinitionService.Snapshot(RELEASE, 1, PROJECT, process,
                        Map.of("form.expense.purchase", form), Map.of()));
        ProcessRuntimeService.TaskView task = new ProcessRuntimeService.TaskView(UUID.randomUUID(), PROJECT, instanceId,
                RELEASE, "manager_approval", "form.expense.purchase", "部门经理审批", "role", "role.department_manager",
                null, "open", null, null, false, Instant.now(), null, null, null, null, null);
        ProcessRuntimeService.ActionView action = new ProcessRuntimeService.ActionView(UUID.randomUUID(), instanceId,
                null, ACTOR, "withdraw", "撤回", null, null, null, Instant.now());
        when(runtime.listInstanceTasks(instanceId)).thenReturn(List.of(task));
        when(runtime.timeline(instanceId)).thenReturn(List.of(action));

        ProcessInstanceService.InstanceDetailView detail = service.detail(instanceId);

        assertThat(detail.instance().id()).isEqualTo(instanceId);
        assertThat(detail.processName()).isEqualTo("采购付款申请");
        assertThat(detail.process().path("spec").path("nodes")).hasSize(3);
        assertThat(detail.forms()).hasSize(1);
        assertThat(detail.forms().get(0).formRef()).isEqualTo("form.expense.purchase");
        assertThat(detail.forms().get(0).title()).isEqualTo("采购付款申请");
        assertThat(detail.forms().get(0).form().path("spec").path("fields")).hasSize(2);
        assertThat(detail.tasks()).containsExactly(task);
        assertThat(detail.timeline()).containsExactly(action);
        assertThat(detail.canWithdraw()).isTrue();
        verify(definitions).load(TENANT, RELEASE, "expense.purchase");
    }

    @Test
    void detailStaysAvailableWhenPinnedDefinitionsAreMissing() throws Exception {
        UUID instanceId = UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524");
        Record instance = instanceRow(RELEASE, 1);
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(instance);
        when(definitions.load(TENANT, RELEASE, "expense.purchase")).thenThrow(
                ApiException.conflict("PROCESS_DEFINITION_NOT_FOUND", "Pinned release has no ProcessDef for expense.purchase", null));
        when(runtime.listInstanceTasks(instanceId)).thenReturn(List.of());
        when(runtime.timeline(instanceId)).thenReturn(List.of());

        ProcessInstanceService.InstanceDetailView detail = service.detail(instanceId);

        assertThat(detail.processName()).isEqualTo("expense.purchase");
        assertThat(detail.process()).isNull();
        assertThat(detail.forms()).isEmpty();
        assertThat(detail.tasks()).isEmpty();
        assertThat(detail.timeline()).isEmpty();
        assertThat(detail.canWithdraw()).isTrue();
    }

    @Test
    void listStartableProcessesWithAcceptedSourceUsesCurrentAcceptedArtifactsInsteadOfActiveRelease() throws Exception {
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenReturn(List.of(
                artifactDetail("form", "form.expense.purchase", FORM_JSON),
                artifactDetail("process", "process.expense.purchase", PROCESS_JSON)));

        List<ProcessInstanceService.StartableProcessView> processes = service.listStartableProcesses(PROJECT, "accepted");

        assertThat(processes).hasSize(1);
        ProcessInstanceService.StartableProcessView process = processes.get(0);
        assertThat(process.releaseId()).isNull();
        assertThat(process.releaseVersion()).isNull();
        assertThat(process.formRef()).isEqualTo("form.expense.purchase");
        assertThat(process.firstTaskTitle()).isEqualTo("部门经理审批");
        verify(routing, never()).decide(eq(PROJECT), any());
    }

    @Test
    void createWithAcceptedDefinitionSourceSkipsReleaseRoutingAndPinsDefinitionSnapshot() throws Exception {
        Record instance = instanceRow(null, null);
        when(db.fetchOne(anyString(), any(Object[].class))).thenReturn(instance);
        JsonNode process = json.readTree(PROCESS_JSON);
        JsonNode form = json.readTree(FORM_JSON);
        when(definitions.loadDraft(TENANT, PROJECT, "expense.purchase")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process,
                        Map.of("form.expense.purchase", form), Map.of()));
        when(forms.evaluateContent(any(), any(), eq(PROJECT))).thenReturn(new FormEvaluationResult(true, List.of()));

        ProcessInstanceService.InstanceView created = service.create(PROJECT, new ProcessInstanceService.CreateInstanceRequest(
                "expense.purchase", null, null, null, json.createObjectNode().put("amount", "8000"), null, "accepted"));

        assertThat(created.releaseId()).isNull();
        verify(routing, never()).decide(eq(PROJECT), any());
        boolean foundInsert = false;
        for (org.mockito.invocation.Invocation invocation : org.mockito.Mockito.mockingDetails(db).getInvocations()) {
            if (!"execute".equals(invocation.getMethod().getName())) continue;
            Object[] args = invocation.getArguments();
            if (args.length >= 12 && args[0] instanceof String sql && sql.contains("definition_snapshot_json")) {
                foundInsert = true;
                assertThat(args[5]).isNull(); // release_id
                assertThat(args[11]).isInstanceOf(String.class);
                assertThat((String) args[11]).contains("manager_approval").contains("部门经理审批");
            }
        }
        assertThat(foundInsert).isTrue();
        verify(runtime).start(any(UUID.class));
    }

    private static Record instanceRow(UUID releaseId, Integer releaseVersion) {
        Record instance = mock(Record.class);
        when(instance.get("id", byte[].class)).thenReturn(Ids.binary(UUID.fromString("01a2a0c4-3e8e-7fa0-a85b-2a770814a524")));
        when(instance.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(instance.get("process_key", String.class)).thenReturn("expense.purchase");
        when(instance.get("release_id", byte[].class)).thenReturn(releaseId == null ? null : Ids.binary(releaseId));
        when(instance.get("release_version", Integer.class)).thenReturn(releaseVersion);
        when(instance.get("initiator_id", byte[].class)).thenReturn(Ids.binary(ACTOR));
        when(instance.get("current_node_id", String.class)).thenReturn("manager_approval");
        when(instance.get("status", String.class)).thenReturn("running");
        when(instance.get("data_json", String.class)).thenReturn("{\"amount\":\"50000.00\",\"expenseType\":\"goods\"}");
        when(instance.get("variables_json", String.class)).thenReturn("{}");
        when(instance.get("finished_at", LocalDateTime.class)).thenReturn(null);
        when(instance.get("started_at", LocalDateTime.class)).thenReturn(LocalDateTime.now());
        when(instance.get("updated_at", LocalDateTime.class)).thenReturn(LocalDateTime.now());
        return instance;
    }

    private static ArtifactDetail artifactDetail(String kind, String key, String content) throws Exception {
        return new ArtifactDetail(UUID.randomUUID(), PROJECT, kind, key, UUID.randomUUID(), 1, "digest",
                new ObjectMapper().readTree(content), Instant.now());
    }

    private static Record revision(UUID id, String content) {
        Record row = mock(Record.class);
        when(row.get("id", byte[].class)).thenReturn(Ids.binary(id));
        when(row.get("content", String.class)).thenReturn(content);
        return row;
    }
}
