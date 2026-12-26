package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.lowcode.ConditionEvaluator;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.lowcode.RuleSetEvaluator;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProcessRuntimeServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("01a2a61a-07c0-7c5e-b24b-a72b40cc26fe");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000003");
    private static final UUID INSTANCE = UUID.fromString("01a2ab16-053e-75d8-9c32-9d5e775a359d");
    private static final UUID HOLDER_A = UUID.fromString("019b0000-0000-7000-8000-0000000000a1");
    private static final UUID HOLDER_B = UUID.fromString("019b0000-0000-7000-8000-0000000000a2");
    private static final UUID HOLDER_C = UUID.fromString("019b0000-0000-7000-8000-0000000000a3");

    private static final String ROLE_PROCESS_JSON = "{\"spec\":{\"processKey\":\"supplier.approval\",\"nodes\":["
            + "{\"id\":\"start\",\"type\":\"startEvent\"},"
            + "{\"id\":\"manager_approval\",\"type\":\"userTask\",\"name\":\"审批处理\",\"formRef\":\"form.supplier\","
            + "\"assignment\":{\"kind\":\"role\",\"roleId\":\"role.approver\"}},"
            + "{\"id\":\"end\",\"type\":\"endEvent\"}],"
            + "\"flows\":[{\"id\":\"flow.start\",\"from\":\"start\",\"to\":\"manager_approval\"},"
            + "{\"id\":\"flow.manager_end\",\"from\":\"manager_approval\",\"to\":\"end\"}]}}";

    private DSLContext db;
    private ObjectMapper json;
    private RuntimeDefinitionService definitions;
    private AuditTrailService audit;
    private ProcessRuntimeService runtime;

    @BeforeEach
    void setUp() {
        db = mock(DSLContext.class);
        json = new ObjectMapper();
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        definitions = mock(RuntimeDefinitionService.class);
        audit = mock(AuditTrailService.class);
        runtime = new ProcessRuntimeService(db, json, workspace, definitions, mock(FormRuntimeService.class),
                mock(ConditionEvaluator.class), mock(RuleSetEvaluator.class), audit, mock(ProjectService.class),
                mock(AccessService.class));
    }

    @Test
    void startFallsBackToInitiatorWhenAssigneeRoleHasNoHolders() throws Exception {
        stubInstance();
        JsonNode process = json.readTree(ROLE_PROCESS_JSON);
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        when(db.fetchOne(contains("application_role_assignment"), any(Object[].class))).thenReturn(null);

        runtime.start(INSTANCE);

        Object[] task = executeParams("insert into control.runtime_task");
        assertThat(task).isNotNull();
        assertThat(task[4]).isNull(); // release_id
        assertThat(task[7]).isEqualTo("审批处理");
        assertThat(task[8]).isEqualTo("initiator"); // assignee_kind
        assertThat(task[9]).isNull(); // assignee_role_id
        assertThat(task[10]).isEqualTo(Ids.binary(ACTOR)); // assignee_user_id
        Object[] notification = executeParams("insert ignore into control.runtime_notification");
        assertThat(notification).isNotNull();
        assertThat(notification[5]).isEqualTo(Ids.binary(ACTOR));
        assertThat(notification[6]).isNull();
        Map<?, ?> detail = captureAuditDetail();
        assertThat(detail.get("assigneeKind")).isEqualTo("initiator");
        assertThat(detail.get("configuredRoleId")).isEqualTo("role.approver");
        assertThat(detail.get("fallback")).isEqualTo("role_unassigned_to_initiator");
    }

    @Test
    void startKeepsRoleAssignmentWhenRoleHasHolders() throws Exception {
        stubInstance();
        JsonNode process = json.readTree(ROLE_PROCESS_JSON);
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        when(db.fetchOne(contains("application_role_assignment"), any(Object[].class))).thenReturn(mock(Record.class));

        runtime.start(INSTANCE);

        Object[] task = executeParams("insert into control.runtime_task");
        assertThat(task).isNotNull();
        assertThat(task[8]).isEqualTo("role");
        assertThat(task[9]).isEqualTo("role.approver");
        assertThat(task[10]).isNull();
        Map<?, ?> detail = captureAuditDetail();
        assertThat(detail.get("assigneeKind")).isEqualTo("role");
        assertThat(detail.containsKey("fallback")).isFalse();
    }

    @Test
    void taskTitleFallsBackToDefaultNodeLabelWhenDesignerNameIsBlank() throws Exception {
        stubInstance();
        String processJson = "{\"spec\":{\"processKey\":\"supplier.approval\",\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\",\"name\":\"\"},"
                + "{\"id\":\"task_a\",\"type\":\"userTask\",\"name\":\"  \",\"formRef\":\"\",\"assignment\":{\"kind\":\"initiator\"}},"
                + "{\"id\":\"end\",\"type\":\"endEvent\"}],"
                + "\"flows\":[{\"id\":\"f1\",\"from\":\"start\",\"to\":\"task_a\"},{\"id\":\"f2\",\"from\":\"task_a\",\"to\":\"end\"}]}}";
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, json.readTree(processJson), Map.of(), Map.of()));

        runtime.start(INSTANCE);

        Object[] task = executeParams("insert into control.runtime_task");
        assertThat(task).isNotNull();
        assertThat(task[5]).isEqualTo("task_a");
        assertThat(task[6]).isNull(); // blank formRef treated as no form
        assertThat(task[7]).isEqualTo("用户任务");
    }

    @Test
    void branchRoutingSkipsNullConditionAndEvaluatesMissingFormFieldAsNullLikeDesignerSimulation() throws Exception {
        stubInstance();
        org.jooq.DSLContext branchDb = mock(org.jooq.DSLContext.class);
        Record branchInstance = mock(Record.class);
        when(branchInstance.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(branchInstance.get("release_id", byte[].class)).thenReturn(null);
        when(branchInstance.get("process_key", String.class)).thenReturn("leave.approval");
        when(branchInstance.get("data_json", String.class)).thenReturn("{}"); // remark absent
        when(branchInstance.get("variables_json", String.class)).thenReturn("{}");
        when(branchInstance.get("initiator_id", byte[].class)).thenReturn(Ids.binary(ACTOR));
        when(branchInstance.get("current_node_id", String.class)).thenReturn("start");
        when(branchInstance.get("status", String.class)).thenReturn("running");
        when(branchDb.fetchOne(contains("from control.process_instance"), any(Object[].class))).thenReturn(branchInstance);
        String processJson = "{\"spec\":{\"processKey\":\"leave.approval\",\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\"},"
                + "{\"id\":\"gw\",\"type\":\"exclusiveGateway\",\"defaultFlow\":\"f_def\"},"
                + "{\"id\":\"task_null\",\"type\":\"userTask\",\"name\":\"为空分支\",\"assignment\":{\"kind\":\"initiator\"}},"
                + "{\"id\":\"task_def\",\"type\":\"userTask\",\"name\":\"默认分支\",\"assignment\":{\"kind\":\"initiator\"}}],"
                + "\"flows\":["
                + "{\"id\":\"s1\",\"from\":\"start\",\"to\":\"gw\"},"
                + "{\"id\":\"f_null_literal\",\"from\":\"gw\",\"to\":\"task_def\",\"condition\":null},"
                + "{\"id\":\"f_isnull\",\"from\":\"gw\",\"to\":\"task_null\",\"condition\":{\"op\":\"isNull\",\"value\":{\"var\":\"form.remark\"}}},"
                + "{\"id\":\"f_def\",\"from\":\"gw\",\"to\":\"task_def\"}],"
                + "\"variables\":[{\"key\":\"requiresGm\",\"type\":\"boolean\"}]}}";
        String formJson = "{\"spec\":{\"title\":\"表单\",\"fields\":[{\"id\":\"fld_remark\",\"key\":\"remark\",\"label\":\"备注\",\"type\":\"textarea\"}]}}";
        RuntimeDefinitionService branchDefs = mock(RuntimeDefinitionService.class);
        when(branchDefs.loadDraft(TENANT, PROJECT, "leave.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, json.readTree(processJson),
                        Map.of("form.leave", json.readTree(formJson)), Map.of()));
        WorkspaceContext ws = mock(WorkspaceContext.class);
        when(ws.tenantId()).thenReturn(TENANT);
        when(ws.actorId()).thenReturn(ACTOR);
        ProcessRuntimeService branchRuntime = new ProcessRuntimeService(branchDb, json, ws, branchDefs,
                mock(FormRuntimeService.class), new ConditionEvaluator(json), mock(RuleSetEvaluator.class),
                mock(AuditTrailService.class), mock(ProjectService.class), mock(AccessService.class));

        branchRuntime.start(INSTANCE);

        String insertedNodeId = null;
        for (Invocation invocation : mockingDetails(branchDb).getInvocations()) {
            if (!"execute".equals(invocation.getMethod().getName())) continue;
            Object[] args = invocation.getArguments();
            if (args.length >= 7 && args[0] instanceof String sql && sql.contains("insert into control.runtime_task")) {
                insertedNodeId = (String) args[6]; // id, tenant, project, instance, release, node_id
            }
        }
        assertThat(insertedNodeId).isEqualTo("task_null");
    }

    @Test
    void startUsesPinnedDefinitionSnapshotAndIgnoresLaterDraftEdits() throws Exception {
        String processJson = "{\"spec\":{\"processKey\":\"supplier.approval\",\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\"},"
                + "{\"id\":\"pinned_task\",\"type\":\"userTask\",\"name\":\"发起时锁定的任务\",\"assignment\":{\"kind\":\"initiator\"}},"
                + "{\"id\":\"end\",\"type\":\"endEvent\"}],"
                + "\"flows\":[{\"id\":\"f1\",\"from\":\"start\",\"to\":\"pinned_task\"},{\"id\":\"f2\",\"from\":\"pinned_task\",\"to\":\"end\"}]}}";
        RuntimeDefinitionService.Snapshot pinned = new RuntimeDefinitionService.Snapshot(null, 0, PROJECT,
                json.readTree(processJson), Map.of(), Map.of());
        Record instance = mock(Record.class);
        when(instance.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(instance.get("release_id", byte[].class)).thenReturn(null);
        when(instance.get("process_key", String.class)).thenReturn("supplier.approval");
        when(instance.get("definition_snapshot_json", String.class)).thenReturn(json.writeValueAsString(pinned));
        when(instance.get("data_json", String.class)).thenReturn("{}");
        when(instance.get("variables_json", String.class)).thenReturn("{}");
        when(instance.get("initiator_id", byte[].class)).thenReturn(Ids.binary(ACTOR));
        when(instance.get("current_node_id", String.class)).thenReturn("start");
        when(instance.get("status", String.class)).thenReturn("running");
        when(db.fetchOne(contains("from control.process_instance"), any(Object[].class))).thenReturn(instance);

        runtime.start(INSTANCE);

        Object[] task = executeParams("insert into control.runtime_task");
        assertThat(task).isNotNull();
        assertThat(task[5]).isEqualTo("pinned_task");
        assertThat(task[7]).isEqualTo("发起时锁定的任务");
        verify(definitions, org.mockito.Mockito.never()).loadDraft(any(), any(), anyString());
    }

    private String countersignProcess(String approvalMode, Integer required) {
        String modePart = ",\"approvalMode\":\"" + approvalMode + "\"" + (required == null ? "" : ",\"requiredApprovals\":" + required);
        return "{\"spec\":{\"processKey\":\"supplier.approval\",\"nodes\":["
                + "{\"id\":\"start\",\"type\":\"startEvent\"},"
                + "{\"id\":\"task_a\",\"type\":\"userTask\",\"name\":\"会签审批\",\"assignment\":{\"kind\":\"role\",\"roleId\":\"role.approver\"}" + modePart + "},"
                + "{\"id\":\"task_b\",\"type\":\"userTask\",\"name\":\"下一节点\",\"assignment\":{\"kind\":\"initiator\"}},"
                + "{\"id\":\"end\",\"type\":\"endEvent\"}],"
                + "\"flows\":[{\"id\":\"f1\",\"from\":\"start\",\"to\":\"task_a\"},{\"id\":\"f2\",\"from\":\"task_a\",\"to\":\"task_b\"},{\"id\":\"f3\",\"from\":\"task_b\",\"to\":\"end\"}]}}";
    }

    @Test
    void startCreatesTaskGroupAndOneTaskPerRoleHolderForCountersign() throws Exception {
        stubInstance();
        JsonNode process = json.readTree(countersignProcess("all", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        when(db.fetchOne(contains("application_role_assignment"), any(Object[].class))).thenReturn(mock(Record.class));
        stubRoleHolders(HOLDER_A, HOLDER_B, HOLDER_C);

        runtime.start(INSTANCE);

        Object[] group = executeParams("insert into control.runtime_task_group");
        assertThat(group).isNotNull();
        assertThat(group[4]).isEqualTo("task_a");
        assertThat(group[5]).isEqualTo("all");
        assertThat(group[6]).isEqualTo(3); // required_approvals = 全部
        assertThat(group[7]).isEqualTo(3); // total_tasks
        byte[] groupId = (byte[]) group[0];

        List<Object[]> tasks = executeParamsList("insert into control.runtime_task (");
        assertThat(tasks).hasSize(3);
        assertThat(tasks).extracting(task -> task[8]).containsOnly("user");
        assertThat(tasks).extracting(task -> task[10])
                .containsExactly(Ids.binary(HOLDER_A), Ids.binary(HOLDER_B), Ids.binary(HOLDER_C));
        for (Object[] task : tasks) assertThat((byte[]) task[12]).isEqualTo(groupId);
        verify(audit, times(3)).record(any(), anyString(), anyString(), any(), anyString(), anyString(), anyString(), any(), any());
    }

    @Test
    void countersignFallsBackToSingleInitiatorTaskWhenRoleHasNoHolders() throws Exception {
        stubInstance();
        JsonNode process = json.readTree(countersignProcess("all", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        when(db.fetchOne(contains("application_role_assignment"), any(Object[].class))).thenReturn(null);

        runtime.start(INSTANCE);

        assertThat(executedSql("insert into control.runtime_task_group")).isFalse();
        List<Object[]> tasks = executeParamsList("insert into control.runtime_task (");
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0)[8]).isEqualTo("initiator");
        assertThat(tasks.get(0)[10]).isEqualTo(Ids.binary(ACTOR));
        assertThat(tasks.get(0)[12]).isNull();
    }

    @Test
    void approvingOneOfThreeCountersignTasksKeepsInstanceAtNode() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("all", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        Record group = groupRecord("all", 3, 3, 0, 0);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("approve", "同意", null, null, null));

        Object[] groupUpdate = executeParams("update control.runtime_task_group set approved_count");
        assertThat(groupUpdate).isNotNull();
        assertThat(groupUpdate[0]).isEqualTo(1);
        assertThat(executedSql("update control.runtime_task_group set status = 'completed'")).isFalse();
        assertThat(executeParamsList("insert into control.runtime_task (")).isEmpty();
    }

    @Test
    void approvingFinalCountersignTaskCompletesGroupCancelsSiblingsAndAdvances() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("all", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        Record group = groupRecord("all", 3, 3, 2, 0);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("approve", null, null, null, null));

        assertThat(executeParams("update control.runtime_task_group set approved_count")[0]).isEqualTo(3);
        assertThat(executedSql("update control.runtime_task_group set status = 'completed'")).isTrue();
        assertThat(executedSql("update control.runtime_task set status = 'cancelled'")).isTrue();
        List<Object[]> nextTasks = executeParamsList("insert into control.runtime_task (");
        assertThat(nextTasks).hasSize(1);
        assertThat(nextTasks.get(0)[5]).isEqualTo("task_b");
        assertThat(nextTasks.get(0)[8]).isEqualTo("initiator");
        assertThat(nextTasks.get(0)[12]).isNull();
    }

    @Test
    void rejectingOneCountersignTaskRejectsGroupCancelsInstanceAndSiblings() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("all", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        Record group = groupRecord("all", 3, 3, 1, 0);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("reject", "不同意", null, null, null));

        assertThat(executeParams("update control.runtime_task_group set rejected_count")[0]).isEqualTo(1);
        assertThat(executedSql("update control.runtime_task_group set status = 'rejected'")).isTrue();
        assertThat(executedSql("update control.runtime_task set status = 'cancelled'")).isTrue();
        Object[] instanceUpdate = executeParams("update control.process_instance set data_json");
        assertThat(instanceUpdate[3]).isEqualTo("cancelled");
        assertThat(executeParamsList("insert into control.runtime_task (")).isEmpty();
    }

    @Test
    void anyModeApprovesOnFirstApprovalCancelsSiblingAndAdvances() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("any", null));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        Record group = groupRecord("any", 1, 2, 0, 0);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("approve", null, null, null, null));

        assertThat(executeParams("update control.runtime_task_group set approved_count")[0]).isEqualTo(1);
        assertThat(executedSql("update control.runtime_task_group set status = 'completed'")).isTrue();
        assertThat(executedSql("update control.runtime_task set status = 'cancelled'")).isTrue();
        List<Object[]> nextTasks = executeParamsList("insert into control.runtime_task (");
        assertThat(nextTasks).hasSize(1);
        assertThat(nextTasks.get(0)[5]).isEqualTo("task_b");
    }

    @Test
    void ratioCountersignKeepsGroupOpenUntilThresholdBecomesUnreachable() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("ratio", 2));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        // 3 人比例会签，需 2 人同意：第 1 人驳回后仍有 2 个 open，0 同意 + 2 open >= 2 → 分组保持 open
        Record group = groupRecord("ratio", 2, 3, 0, 0);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("reject", "不同意", null, null, null));

        assertThat(executeParams("update control.runtime_task_group set rejected_count")[0]).isEqualTo(1);
        assertThat(executedSql("update control.runtime_task_group set status = 'rejected'")).isFalse();
        assertThat(executedSql("update control.process_instance set data_json")).isFalse();
        assertThat(executeParamsList("insert into control.runtime_task (")).isEmpty();
    }

    @Test
    void ratioCountersignRejectsGroupWhenRemainingApprovalsCannotReachThreshold() throws Exception {
        UUID taskId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        JsonNode process = json.readTree(countersignProcess("ratio", 2));
        when(definitions.loadDraft(TENANT, PROJECT, "supplier.approval")).thenReturn(
                new RuntimeDefinitionService.Snapshot(null, 0, PROJECT, process, Map.of(), Map.of()));
        stubRunningInstance("task_a");
        Record task = taskRecord(taskId, groupId, "task_a", ACTOR);
        when(db.fetchOne(contains("control.runtime_task where"), any(Object[].class))).thenReturn(task);
        // 已驳回 1 人、0 人同意：第 2 人再驳回后仅剩 1 个 open，0 + 1 < 2 → 分组拒绝、实例取消
        Record group = groupRecord("ratio", 2, 3, 0, 1);
        when(db.fetchOne(contains("runtime_task_group"), any(Object[].class))).thenReturn(group);

        runtime.act(taskId, new ProcessRuntimeService.TaskActionRequest("reject", "不同意", null, null, null));

        assertThat(executeParams("update control.runtime_task_group set rejected_count")[0]).isEqualTo(2);
        assertThat(executedSql("update control.runtime_task_group set status = 'rejected'")).isTrue();
        Object[] instanceUpdate = executeParams("update control.process_instance set data_json");
        assertThat(instanceUpdate[3]).isEqualTo("cancelled");
    }

    private void stubRunningInstance(String currentNode) {
        Record instance = mock(Record.class);
        when(instance.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(instance.get("release_id", byte[].class)).thenReturn(null);
        when(instance.get("process_key", String.class)).thenReturn("supplier.approval");
        when(instance.get("data_json", String.class)).thenReturn("{}");
        when(instance.get("variables_json", String.class)).thenReturn("{}");
        when(instance.get("initiator_id", byte[].class)).thenReturn(Ids.binary(ACTOR));
        when(instance.get("current_node_id", String.class)).thenReturn(currentNode);
        when(instance.get("status", String.class)).thenReturn("running");
        when(instance.get("definition_snapshot_json", String.class)).thenReturn(null);
        when(db.fetchOne(contains("from control.process_instance"), any(Object[].class))).thenReturn(instance);
        stubEmptyFetch("select role_id from control.application_role_assignment");
    }

    @SuppressWarnings("unchecked")
    private void stubEmptyFetch(String sqlFragment) {
        Result<Record> rows = mock(Result.class);
        when(rows.iterator()).thenAnswer(invocation -> List.<Record>of().iterator());
        when(db.fetch(contains(sqlFragment), any(Object[].class))).thenReturn(rows);
    }

    private Record taskRecord(UUID taskId, UUID groupId, String nodeId, UUID assigneeUser) {
        Record task = mock(Record.class);
        when(task.get("id", byte[].class)).thenReturn(Ids.binary(taskId));
        when(task.get("instance_id", byte[].class)).thenReturn(Ids.binary(INSTANCE));
        when(task.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(task.get("release_id", byte[].class)).thenReturn(null);
        when(task.get("node_id", String.class)).thenReturn(nodeId);
        when(task.get("form_ref", String.class)).thenReturn(null);
        when(task.get("title", String.class)).thenReturn("会签审批");
        when(task.get("assignee_kind", String.class)).thenReturn("user");
        when(task.get("assignee_role_id", String.class)).thenReturn(null);
        when(task.get("assignee_user_id", byte[].class)).thenReturn(assigneeUser == null ? null : Ids.binary(assigneeUser));
        when(task.get("status", String.class)).thenReturn("open");
        when(task.get("decision", String.class)).thenReturn(null);
        when(task.get("due_at", LocalDateTime.class)).thenReturn(null);
        when(task.get("created_at", LocalDateTime.class)).thenReturn(LocalDateTime.of(2026, 12, 27, 8, 0));
        when(task.get("completed_at", LocalDateTime.class)).thenReturn(null);
        when(task.get("group_id", byte[].class)).thenReturn(groupId == null ? null : Ids.binary(groupId));
        return task;
    }

    private Record groupRecord(String mode, int required, int total, int approved, int rejected) {
        Record group = mock(Record.class);
        when(group.get("mode", String.class)).thenReturn(mode);
        when(group.get("required_approvals", Integer.class)).thenReturn(required);
        when(group.get("total_tasks", Integer.class)).thenReturn(total);
        when(group.get("approved_count", Integer.class)).thenReturn(approved);
        when(group.get("rejected_count", Integer.class)).thenReturn(rejected);
        when(group.get("status", String.class)).thenReturn("open");
        return group;
    }

    @SuppressWarnings("unchecked")
    private void stubRoleHolders(UUID... holders) {
        Result<Record> rows = mock(Result.class);
        List<Record> records = new ArrayList<>();
        for (UUID holder : holders) {
            Record r = mock(Record.class);
            when(r.get("user_id", byte[].class)).thenReturn(Ids.binary(holder));
            records.add(r);
        }
        when(rows.iterator()).thenAnswer(invocation -> List.copyOf(records).iterator());
        when(db.fetch(contains("select distinct user_id"), any(Object[].class))).thenReturn(rows);
    }

    private List<Object[]> executeParamsList(String sqlFragment) {
        List<Object[]> out = new ArrayList<>();
        for (Invocation invocation : mockingDetails(db).getInvocations()) {
            if (!"execute".equals(invocation.getMethod().getName())) continue;
            Object[] args = invocation.getArguments();
            if (args.length >= 2 && args[0] instanceof String sql && sql.contains(sqlFragment)) {
                out.add(java.util.Arrays.copyOfRange(args, 1, args.length));
            }
        }
        return out;
    }

    private boolean executedSql(String sqlFragment) {
        for (Invocation invocation : mockingDetails(db).getInvocations()) {
            if (!"execute".equals(invocation.getMethod().getName())) continue;
            Object[] args = invocation.getArguments();
            if (args.length >= 1 && args[0] instanceof String sql && sql.contains(sqlFragment)) return true;
        }
        return false;
    }

    private void stubInstance() {
        Record instance = mock(Record.class);
        when(instance.get("project_id", byte[].class)).thenReturn(Ids.binary(PROJECT));
        when(instance.get("release_id", byte[].class)).thenReturn(null);
        when(instance.get("process_key", String.class)).thenReturn("supplier.approval");
        when(instance.get("data_json", String.class)).thenReturn("{}");
        when(instance.get("variables_json", String.class)).thenReturn("{}");
        when(instance.get("initiator_id", byte[].class)).thenReturn(Ids.binary(ACTOR));
        when(instance.get("current_node_id", String.class)).thenReturn("start");
        when(instance.get("status", String.class)).thenReturn("running");
        when(db.fetchOne(contains("from control.process_instance"), any(Object[].class))).thenReturn(instance);
    }

    private Object[] executeParams(String sqlFragment) {
        for (Invocation invocation : mockingDetails(db).getInvocations()) {
            if (!"execute".equals(invocation.getMethod().getName())) continue;
            Object[] args = invocation.getArguments();
            if (args.length >= 2 && args[0] instanceof String sql && sql.contains(sqlFragment)) {
                // Mockito expands varargs into individual invocation arguments.
                return java.util.Arrays.copyOfRange(args, 1, args.length);
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<?, ?> captureAuditDetail() {
        org.mockito.ArgumentCaptor<Object> detail = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(audit).record(any(), anyString(), anyString(), any(), anyString(), anyString(), anyString(), any(), detail.capture());
        return (Map<?, ?>) detail.getValue();
    }
}
