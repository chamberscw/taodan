package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RuntimeViewServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID PROJECT = UUID.fromString("019b1000-0000-7000-8000-000000000001");
    private static final UUID ACTOR = UUID.fromString("019b0000-0000-7000-8000-000000000003");
    private static final String VIEW_KEY = "view.leave.my";

    private DSLContext db;
    private ObjectMapper json;
    private WorkspaceContext workspace;
    private ArtifactRepository artifacts;
    private AccessService access;
    private RuntimeViewService service;
    private List<ArtifactDetail> docs;
    private List<Record> instanceRows;
    private List<String> userRoles;

    @BeforeEach
    void setUp() {
        db = mock(DSLContext.class);
        json = new ObjectMapper();
        workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        when(workspace.actorId()).thenReturn(ACTOR);
        artifacts = mock(ArtifactRepository.class);
        access = mock(AccessService.class);
        ProjectService projects = mock(ProjectService.class);
        when(projects.get(PROJECT)).thenReturn(new Project(PROJECT, "员工请假申请", null, "active", 1, null,
                Instant.now(), Instant.now()));
        docs = new ArrayList<>(List.of(view(viewSpec(List.of(
                        column("field.leaveType", "请假类型", "text", false),
                        column("field.startDate", "开始日期", "date", true),
                        column("field.secret", "备注", "text", false)),
                "[]", "[]", "[{\"roleId\":\"role.applicant\",\"isDefault\":true}]")),
                form(), permission("[{\"roleId\":\"role.applicant\",\"fieldRules\":["
                        + "{\"fieldRef\":\"field.leaveType\",\"access\":\"write\"},"
                        + "{\"fieldRef\":\"field.startDate\",\"access\":\"read\",\"mask\":\"****\"},"
                        + "{\"fieldRef\":\"field.secret\",\"access\":\"none\"}]}]"),
                artifact("process", "process.leave", "{\"spec\":{\"processKey\":\"leave.approval\",\"nodes\":["
                        + "{\"id\":\"start\",\"type\":\"startEvent\"},"
                        + "{\"id\":\"approval\",\"type\":\"userTask\",\"formRef\":\"form.leave\"}]}}")));
        instanceRows = new ArrayList<>();
        userRoles = new ArrayList<>(List.of("role.applicant"));
        when(access.applicationRoles(TENANT, PROJECT, ACTOR)).thenAnswer(invocation -> userRoles);
        when(artifacts.findAllDetails(TENANT, PROJECT)).thenAnswer(invocation -> docs);
        service = new RuntimeViewService(db, json, workspace, artifacts, projects, access);
    }

    @Test
    void projectsColumnsAndMasksValuesByRolePermission() {
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000001", "leave.approval", "running",
                "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-25\",\"secret\":\"内部备注\"}", 100));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000002", "leave.approval", "completed",
                "{\"leaveType\":\"病假\",\"startDate\":\"2026-12-20\"}", 90));
        stubInstances();

        RuntimeViewService.MyApplicationsView view = service.myApplications(PROJECT, 1, 10, null, null, Map.of());

        assertThat(view.viewArtifactKey()).isEqualTo(VIEW_KEY);
        assertThat(view.viewTitle()).isEqualTo("我的申请");
        assertThat(view.roleId()).isEqualTo("role.applicant");
        assertThat(view.columns()).extracting(RuntimeViewService.ColumnView::fieldRef)
                .containsExactly("field.leaveType", "field.startDate");
        assertThat(view.hiddenFields()).containsExactly("field.secret");
        assertThat(view.total()).isEqualTo(2);
        RuntimeViewService.RowView first = view.rows().get(0);
        assertThat(first.processName()).isEqualTo("请假申请");
        assertThat(first.values()).containsEntry("field.leaveType", "年假")
                .containsEntry("field.startDate", "****")
                .doesNotContainKey("field.secret");
        assertThat(first.maskedFields()).containsExactly("field.startDate");
        assertThat(first.canWithdraw()).isTrue();
        assertThat(view.rows().get(1).canWithdraw()).isFalse();
    }

    @Test
    void paginatesAtMostTenRowsPerPageAndClampsRequests() {
        for (int i = 1; i <= 12; i++) {
            instanceRows.add(instance(String.format("01a2a6be-0000-7000-8000-%012d", i), "leave.approval", "running",
                    "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-0" + (i % 9 + 1) + "\"}", i));
        }
        stubInstances();

        RuntimeViewService.MyApplicationsView pageOne = service.myApplications(PROJECT, 1, 10, null, null, Map.of());
        assertThat(pageOne.total()).isEqualTo(12);
        assertThat(pageOne.pageSize()).isEqualTo(10);
        assertThat(pageOne.totalPages()).isEqualTo(2);
        assertThat(pageOne.rows()).hasSize(10);

        RuntimeViewService.MyApplicationsView pageTwo = service.myApplications(PROJECT, 2, 10, null, null, Map.of());
        assertThat(pageTwo.page()).isEqualTo(2);
        assertThat(pageTwo.rows()).hasSize(2);

        RuntimeViewService.MyApplicationsView capped = service.myApplications(PROJECT, 1, 50, null, null, Map.of());
        assertThat(capped.pageSize()).isEqualTo(10);
        assertThat(capped.rows()).hasSize(10);

        RuntimeViewService.MyApplicationsView beyond = service.myApplications(PROJECT, 99, 10, null, null, Map.of());
        assertThat(beyond.page()).isEqualTo(2);
        assertThat(beyond.rows()).hasSize(2);

        RuntimeViewService.MyApplicationsView invalid = service.myApplications(PROJECT, -3, 0, null, null, Map.of());
        assertThat(invalid.page()).isEqualTo(1);
        assertThat(invalid.pageSize()).isEqualTo(10);
    }

    @Test
    void sortsByViewDefaultAndOnlyAcceptsSortableOverrides() {
        docs.clear();
        docs.add(view(viewSpec(List.of(
                        column("field.reason", "申请说明", "text", false),
                        column("field.amount", "金额", "amount", true)),
                "[]", "[{\"fieldRef\":\"field.amount\",\"direction\":\"desc\"}]",
                "[{\"roleId\":\"role.applicant\",\"isDefault\":true}]")));
        docs.add(formWithAmount());
        docs.add(permission("[]"));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000001", "expense.purchase", "running",
                "{\"reason\":\"a\",\"amount\":\"10\"}", 100));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000002", "expense.purchase", "running",
                "{\"reason\":\"b\",\"amount\":\"200\"}", 90));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000003", "expense.purchase", "running",
                "{\"reason\":\"c\",\"amount\":\"30\"}", 80));
        stubInstances();

        RuntimeViewService.MyApplicationsView byDefault = service.myApplications(PROJECT, 1, 10, null, null, Map.of());
        assertThat(byDefault.sortFieldRef()).isEqualTo("field.amount");
        assertThat(byDefault.sortDirection()).isEqualTo("desc");
        assertThat(byDefault.rows()).extracting(row -> row.values().get("field.amount"))
                .containsExactly("200", "30", "10");

        RuntimeViewService.MyApplicationsView ascending = service.myApplications(PROJECT, 1, 10, "field.amount", "asc", Map.of());
        assertThat(ascending.rows()).extracting(row -> row.values().get("field.amount"))
                .containsExactly("10", "30", "200");

        RuntimeViewService.MyApplicationsView ignored = service.myApplications(PROJECT, 1, 10, "field.reason", "asc", Map.of());
        assertThat(ignored.sortFieldRef()).isEqualTo("field.amount");
        assertThat(ignored.sortDirection()).isEqualTo("desc");
    }

    @Test
    void filtersByViewFiltersAndRecomputesTotal() {
        docs.clear();
        docs.add(view(viewSpec(List.of(
                        column("field.leaveType", "请假类型", "text", false),
                        column("field.reason", "申请说明", "text", false)),
                "[{\"id\":\"filter.leaveType\",\"fieldRef\":\"field.leaveType\",\"label\":\"请假类型\",\"control\":\"select\"},"
                        + "{\"id\":\"filter.reason\",\"fieldRef\":\"field.reason\",\"label\":\"申请说明\",\"control\":\"text\"}]",
                "[]", "[{\"roleId\":\"role.applicant\",\"isDefault\":true}]")));
        docs.add(formWithReason());
        docs.add(permission("[]"));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000001", "leave.approval", "running",
                "{\"leaveType\":\"年假\",\"reason\":\"春节返乡\"}", 100));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000002", "leave.approval", "running",
                "{\"leaveType\":\"病假\",\"reason\":\"牙科手术\"}", 90));
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000003", "leave.approval", "running",
                "{\"leaveType\":\"年假\",\"reason\":\"探亲\"}", 80));
        stubInstances();

        RuntimeViewService.MyApplicationsView all = service.myApplications(PROJECT, 1, 10, null, null, Map.of());
        assertThat(all.filters()).hasSize(2);
        assertThat(all.filters().get(0).options()).containsExactly("年假", "病假");

        RuntimeViewService.MyApplicationsView select = service.myApplications(PROJECT, 1, 10, null, null,
                Map.of("filter.leaveType", "年假"));
        assertThat(select.total()).isEqualTo(2);
        assertThat(select.rows()).extracting(row -> row.values().get("field.reason")).containsExactly("春节返乡", "探亲");
        assertThat(select.filters().get(0).options()).containsExactly("年假", "病假");

        RuntimeViewService.MyApplicationsView text = service.myApplications(PROJECT, 1, 10, null, null,
                Map.of("filter.reason", "探亲"));
        assertThat(text.total()).isEqualTo(1);
        assertThat(text.rows().get(0).instanceId()).isEqualTo(UUID.fromString("01a2a6be-0000-7000-8000-000000000003"));

        RuntimeViewService.MyApplicationsView combined = service.myApplications(PROJECT, 1, 10, null, null,
                Map.of("filter.leaveType", "年假", "filter.reason", "春节"));
        assertThat(combined.total()).isEqualTo(1);
    }

    @Test
    void fallsBackToDefaultRoleBindingWhenUserHoldsNoApplicationRole() {
        userRoles.clear();
        instanceRows.add(instance("01a2a6be-0000-7000-8000-000000000001", "leave.approval", "running",
                "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-25\"}", 100));
        stubInstances();

        RuntimeViewService.MyApplicationsView view = service.myApplications(PROJECT, 1, 10, null, null, Map.of());

        assertThat(view.roleId()).isEqualTo("role.applicant");
        assertThat(view.columns()).extracting(RuntimeViewService.ColumnView::fieldRef)
                .containsExactly("field.leaveType", "field.startDate");
        assertThat(view.rows().get(0).values()).containsEntry("field.startDate", "****");
    }

    @Test
    void missingViewArtifactIsNotFound() {
        docs.removeIf(doc -> "view".equals(doc.kind()));

        assertThatThrownBy(() -> service.myApplications(PROJECT, 1, 10, null, null, Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void openTasksRenderTodoViewColumnsAndOnlyCallerActionableTasks() {
        docs.add(todoView("[]", "[]"));
        instanceRows.clear();
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000a1", ACTOR.toString(), "user", null,
                "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-25\",\"secret\":\"x\"}", 5, 60));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000b2", "019b0000-0000-7000-8000-0000000000ff", "user", null,
                "{\"leaveType\":\"病假\",\"startDate\":\"2026-12-26\"}", 5, 50));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000c3", null, "role", "role.applicant",
                "{\"leaveType\":\"事假\",\"startDate\":\"2026-12-28\"}", 5, 40));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000d4", null, "role", "role.other",
                "{\"leaveType\":\"事假\",\"startDate\":\"2026-12-29\"}", 5, 30));
        stubRows(instanceRows);

        RuntimeViewService.OpenTasksView view = service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of());

        assertThat(view.viewArtifactKey()).isEqualTo("view.leave.todo");
        assertThat(view.viewTitle()).isEqualTo("待我审批");
        assertThat(view.roleId()).isEqualTo("role.applicant");
        assertThat(view.columns()).extracting(RuntimeViewService.ColumnView::fieldRef)
                .containsExactly("field.leaveType", "field.startDate");
        assertThat(view.hiddenFields()).containsExactly("field.secret");
        assertThat(view.total()).isEqualTo(2);
        assertThat(view.rows()).extracting(RuntimeViewService.OpenTaskRowView::title).containsExactly("审批处理A", "审批处理C");
        RuntimeViewService.OpenTaskRowView first = view.rows().get(0);
        assertThat(first.values()).containsEntry("field.leaveType", "年假").containsEntry("field.startDate", "****");
        assertThat(first.maskedFields()).containsExactly("field.startDate");
        assertThat(first.overdue()).isTrue();
        assertThat(view.rows().get(1).values()).containsEntry("field.leaveType", "事假");
    }

    @Test
    void openTasksPaginateAtMostTenRowsPerPageAndSortByViewDefault() {
        docs.add(todoView("[]", "[{\"fieldRef\":\"field.startDate\",\"direction\":\"desc\"}]"));
        for (int i = 1; i <= 12; i++) {
            instanceRows.add(task(String.format("01a2a6be-0000-7000-8000-%012d", i), ACTOR.toString(), "user", null,
                    "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-" + String.format("%02d", i) + "\"}", 5, 60 + i));
        }
        stubRows(instanceRows);

        RuntimeViewService.OpenTasksView pageOne = service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of());
        assertThat(pageOne.total()).isEqualTo(12);
        assertThat(pageOne.pageSize()).isEqualTo(10);
        assertThat(pageOne.totalPages()).isEqualTo(2);
        assertThat(pageOne.rows()).hasSize(10);
        assertThat(pageOne.rows().get(0).taskId()).isEqualTo(UUID.fromString("01a2a6be-0000-7000-8000-000000000012"));
        assertThat(pageOne.rows().get(0).values()).containsEntry("field.startDate", "****");

        RuntimeViewService.OpenTasksView pageTwo = service.openTasks(PROJECT, 2, 50, null, null, java.util.Map.of());
        assertThat(pageTwo.pageSize()).isEqualTo(10);
        assertThat(pageTwo.page()).isEqualTo(2);
        assertThat(pageTwo.rows()).hasSize(2);
    }

    @Test
    void openTasksApplyTodoViewSelectFilter() {
        docs.add(todoView("[{\"id\":\"filter.leaveType\",\"fieldRef\":\"field.leaveType\",\"label\":\"请假类型\",\"control\":\"select\"}]", "[]"));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000e1", ACTOR.toString(), "user", null,
                "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-25\"}", 5, 60));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000e2", ACTOR.toString(), "user", null,
                "{\"leaveType\":\"病假\",\"startDate\":\"2026-12-26\"}", 5, 50));
        stubRows(instanceRows);

        RuntimeViewService.OpenTasksView all = service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of());
        assertThat(all.filters()).hasSize(1);
        assertThat(all.filters().get(0).options()).containsExactly("年假", "病假");

        RuntimeViewService.OpenTasksView filtered = service.openTasks(PROJECT, 1, 10, null, null,
                java.util.Map.of("filter.leaveType", "病假"));
        assertThat(filtered.total()).isEqualTo(1);
        assertThat(filtered.rows().get(0).values()).containsEntry("field.leaveType", "病假");
    }

    @Test
    void openTasksMissingTodoViewIsNotFound() {
        assertThatThrownBy(() -> service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND"));
    }

    @Test
    void todoAndMyWorkbenchFallbacksDoNotStealEachOthersViews() {
        // Replace default list .my view with a workbench .my view: todo must NOT steal .my in workbench fallback.
        docs.removeIf(doc -> "view".equals(doc.kind()));
        String myWorkbenchSpec = "{\"title\":\"我的申请工作台\",\"kind\":\"workbench\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[" + column("field.leaveType", "请假类型", "text", false) + "],\"filters\":[],\"sort\":[],"
                + "\"rowActions\":[{\"id\":\"act.open\",\"label\":\"打开申请\",\"kind\":\"openDetail\"}],"
                + "\"roleBindings\":[{\"roleId\":\"role.applicant\",\"isDefault\":true}]}";
        docs.add(artifact("view", "view.leave.my", "{\"kind\":\"ViewDef\",\"spec\":" + myWorkbenchSpec + "}"));
        assertThatThrownBy(() -> service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND"));

        // Add a workbench .todo view and remove .my: myApplications must NOT fall back to the .todo workbench view.
        docs.removeIf(doc -> "view".equals(doc.kind()));
        docs.add(todoView("[]", "[]"));
        assertThatThrownBy(() -> service.myApplications(PROJECT, 1, 10, null, null, java.util.Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND"));
        stubRows(List.of());
        assertThat(service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of()).viewArtifactKey())
                .isEqualTo("view.leave.todo");
    }

    @Test
    void openTasksUsesCustomViewTitleAndRowActionsFromTodoView() {
        String customSpec = "{\"title\":\"我的待办\",\"kind\":\"workbench\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[" + column("field.leaveType", "类型", "badge", true) + "],\"filters\":[],"
                + "\"sort\":[{\"fieldRef\":\"field.leaveType\",\"direction\":\"asc\"}],"
                + "\"rowActions\":[{\"id\":\"act.handle\",\"label\":\"去审批\",\"kind\":\"openDetail\"},"
                + "{\"id\":\"act.ok\",\"label\":\"同意\",\"kind\":\"approve\"}],"
                + "\"roleBindings\":[{\"roleId\":\"role.applicant\",\"isDefault\":true}]}";
        docs.add(artifact("view", "view.leave.todo", "{\"kind\":\"ViewDef\",\"spec\":" + customSpec + "}"));
        instanceRows.add(task("01a2a6be-0000-7000-8000-0000000000e5", ACTOR.toString(), "user", null,
                "{\"leaveType\":\"事假\",\"startDate\":\"2026-12-25\"}", 5, 60));
        stubRows(instanceRows);

        RuntimeViewService.OpenTasksView view = service.openTasks(PROJECT, 1, 10, null, null, java.util.Map.of());
        assertThat(view.viewTitle()).isEqualTo("我的待办");
        assertThat(view.columns()).extracting(RuntimeViewService.ColumnView::label).containsExactly("类型");
        assertThat(view.rowActions()).extracting(RuntimeViewService.ActionView::label).containsExactly("去审批", "同意");
        assertThat(view.rowActions()).extracting(RuntimeViewService.ActionView::kind).containsExactly("openDetail", "approve");
    }

    @Test
    void doneTasksProjectDoneViewColumnsAndApplyFieldRules() {
        docs.add(doneView());
        List<Record> doneRows = new ArrayList<>();
        doneRows.add(doneTask("01a2a6be-0000-7000-8000-0000000000f1", "completed", "approved",
                "{\"leaveType\":\"年假\",\"startDate\":\"2026-12-20\"}", 120));
        doneRows.add(doneTask("01a2a6be-0000-7000-8000-0000000000f2", "rejected", "rejected",
                "{\"leaveType\":\"病假\",\"startDate\":\"2026-12-21\"}", 90));
        stubRows(doneRows);

        RuntimeViewService.DoneTasksView view = service.doneTasks(PROJECT, 1, 10, null, null, Map.of());

        assertThat(view.viewArtifactKey()).isEqualTo("view.leave.done");
        assertThat(view.viewTitle()).isEqualTo("我的已办");
        assertThat(view.columns()).extracting(RuntimeViewService.ColumnView::fieldRef)
                .containsExactly("field.leaveType", "field.startDate");
        assertThat(view.hiddenFields()).containsExactly("field.secret");
        assertThat(view.rowActions()).extracting(RuntimeViewService.ActionView::label).containsExactly("查看详情");
        assertThat(view.total()).isEqualTo(2);
        assertThat(view.rows().get(0).decision()).isEqualTo("approved");
        assertThat(view.rows().get(0).status()).isEqualTo("completed");
        assertThat(view.rows().get(0).completedAt()).isNotNull();
        assertThat(view.rows().get(0).values()).containsEntry("field.startDate", "****").containsEntry("field.leaveType", "年假");
        assertThat(view.rows().get(1).decision()).isEqualTo("rejected");
        verify(db).fetch(argThat((String sql) -> sql.contains("t.completed_by = ?") && sql.contains("completed_at desc")),
                any(Object[].class));
    }

    @Test
    void doneTasksRequireDedicatedDoneViewAndDoNotCollideWithOtherSlots() {
        docs.add(todoView("[]", "[]"));
        assertThatThrownBy(() -> service.doneTasks(PROJECT, 1, 10, null, null, Map.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND"));

        // A workbench .done view alone must not be stolen as todo or my view.
        docs.removeIf(doc -> "view".equals(doc.kind()));
        docs.add(doneView());
        assertThatThrownBy(() -> service.openTasks(PROJECT, 1, 10, null, null, Map.of()))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.myApplications(PROJECT, 1, 10, null, null, Map.of()))
                .isInstanceOf(ApiException.class);
        stubRows(List.of());
        assertThat(service.doneTasks(PROJECT, 1, 10, null, null, Map.of()).viewArtifactKey()).isEqualTo("view.leave.done");
    }

    private ArtifactDetail doneView() {
        String spec = "{\"title\":\"我的已办\",\"kind\":\"workbench\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[" + column("field.leaveType", "请假类型", "badge", true) + ","
                + column("field.startDate", "开始日期", "date", true) + ","
                + column("field.secret", "备注", "text", false) + "],\"filters\":[],\"sort\":[],"
                + "\"rowActions\":[{\"id\":\"act.open\",\"label\":\"查看详情\",\"kind\":\"openDetail\"}],"
                + "\"roleBindings\":[{\"roleId\":\"role.applicant\",\"isDefault\":true}]}";
        return artifact("view", "view.leave.done", "{\"kind\":\"ViewDef\",\"spec\":" + spec + "}");
    }

    private Record doneTask(String id, String status, String decision, String dataJson, int minute) {
        Record record = mock(Record.class);
        when(record.get("task_id", byte[].class)).thenReturn(Ids.binary(UUID.fromString(id)));
        when(record.get("instance_id", byte[].class)).thenReturn(Ids.binary(UUID.fromString("01a2a6be-0000-7000-8000-0000000000ee")));
        when(record.get("node_id", String.class)).thenReturn("manager_approval");
        when(record.get("title", String.class)).thenReturn("审批处理");
        when(record.get("status", String.class)).thenReturn(status);
        when(record.get("decision", String.class)).thenReturn(decision);
        when(record.get("completed_at", LocalDateTime.class)).thenReturn(LocalDateTime.of(2026, 12, 25, 10, 0).plusMinutes(minute));
        when(record.get("process_key", String.class)).thenReturn("leave.approval");
        when(record.get("instance_status", String.class)).thenReturn("running");
        when(record.get("data_json", String.class)).thenReturn(dataJson);
        return record;
    }

    private ArtifactDetail todoView(String filters, String sort) {
        String spec = "{\"title\":\"待我审批\",\"kind\":\"workbench\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[" + column("field.leaveType", "请假类型", "text", false) + ","
                + column("field.startDate", "开始日期", "date", true) + ","
                + column("field.secret", "备注", "text", false) + "],\"filters\":" + filters + ",\"sort\":" + sort
                + ",\"rowActions\":[{\"id\":\"act.open\",\"label\":\"打开待办\",\"kind\":\"openDetail\"}],"
                + "\"roleBindings\":[{\"roleId\":\"role.applicant\",\"isDefault\":true}]}";
        return artifact("view", "view.leave.todo", "{\"kind\":\"ViewDef\",\"spec\":" + spec + "}");
    }

    private Record task(String id, String assigneeUserId, String assigneeKind, String assigneeRoleId,
                        String dataJson, int dueDay, int minute) {
        Record record = mock(Record.class);
        when(record.get("task_id", byte[].class)).thenReturn(Ids.binary(UUID.fromString(id)));
        when(record.get("instance_id", byte[].class)).thenReturn(Ids.binary(UUID.fromString("01a2a6be-0000-7000-8000-0000000000ee")));
        when(record.get("node_id", String.class)).thenReturn("manager_approval");
        when(record.get("title", String.class)).thenReturn("审批处理" + (id.endsWith("b2") ? "B" : id.endsWith("d4") ? "D" : id.endsWith("c3") ? "C" : "A"));
        when(record.get("assignee_kind", String.class)).thenReturn(assigneeKind);
        when(record.get("assignee_role_id", String.class)).thenReturn(assigneeRoleId);
        when(record.get("assignee_user_id", byte[].class)).thenReturn(assigneeUserId == null ? null : Ids.binary(UUID.fromString(assigneeUserId)));
        when(record.get("status", String.class)).thenReturn("open");
        when(record.get("due_at", LocalDateTime.class)).thenReturn(LocalDateTime.of(2020, 1, dueDay, 0, 0).plusMinutes(minute));
        when(record.get("created_at", LocalDateTime.class)).thenReturn(LocalDateTime.of(2026, 12, 25, 8, 0).plusMinutes(minute));
        when(record.get("process_key", String.class)).thenReturn("leave.approval");
        when(record.get("instance_status", String.class)).thenReturn("running");
        when(record.get("data_json", String.class)).thenReturn(dataJson);
        return record;
    }

    @SuppressWarnings("unchecked")
    private void stubRows(List<Record> rows) {
        Result<Record> result = mock(Result.class);
        when(result.iterator()).thenAnswer(invocation -> List.copyOf(rows).iterator());
        when(db.fetch(anyString(), any(Object[].class))).thenReturn(result);
    }

    private void stubInstances() {
        Result<Record> result = mock(Result.class);
        when(result.iterator()).thenAnswer(invocation -> List.copyOf(instanceRows).iterator());
        when(db.fetch(anyString(), any(Object[].class))).thenReturn(result);
    }

    private Record instance(String id, String processKey, String status, String dataJson, int minute) {
        Record record = mock(Record.class);
        when(record.get("id", byte[].class)).thenReturn(Ids.binary(UUID.fromString(id)));
        when(record.get("process_key", String.class)).thenReturn(processKey);
        when(record.get("current_node_id", String.class)).thenReturn("approval");
        when(record.get("status", String.class)).thenReturn(status);
        when(record.get("data_json", String.class)).thenReturn(dataJson);
        when(record.get("started_at", LocalDateTime.class)).thenReturn(LocalDateTime.of(2026, 12, 25, 8, 0).plusMinutes(minute));
        return record;
    }

    private String viewSpec(List<String> columns, String filters, String sort, String roleBindings) {
        return "{\"title\":\"我的申请\",\"kind\":\"list\",\"dataSource\":{\"entityId\":\"entity.leave\"},"
                + "\"columns\":[" + String.join(",", columns) + "],\"filters\":" + filters + ",\"sort\":" + sort
                + ",\"rowActions\":[{\"id\":\"act.open\",\"label\":\"打开申请\",\"kind\":\"openDetail\"}],"
                + "\"roleBindings\":" + roleBindings + "}";
    }

    private String column(String fieldRef, String label, String format, boolean sortable) {
        return "{\"fieldRef\":\"" + fieldRef + "\",\"label\":\"" + label + "\",\"format\":\"" + format
                + "\",\"sortable\":" + sortable + "}";
    }

    private ArtifactDetail view(String spec) {
        return artifact("view", VIEW_KEY, "{\"kind\":\"ViewDef\",\"spec\":" + spec + "}");
    }

    private ArtifactDetail form() {
        return artifact("form", "form.leave", "{\"spec\":{\"title\":\"请假申请\",\"fields\":["
                + "{\"id\":\"field.leaveType\",\"key\":\"leaveType\",\"label\":\"请假类型\",\"type\":\"text\"},"
                + "{\"id\":\"field.startDate\",\"key\":\"startDate\",\"label\":\"开始日期\",\"type\":\"date\"},"
                + "{\"id\":\"field.secret\",\"key\":\"secret\",\"label\":\"备注\",\"type\":\"text\"}]}}");
    }

    private ArtifactDetail formWithAmount() {
        return artifact("form", "form.expense", "{\"spec\":{\"title\":\"采购付款申请\",\"fields\":["
                + "{\"id\":\"field.reason\",\"key\":\"reason\",\"label\":\"申请说明\",\"type\":\"text\"},"
                + "{\"id\":\"field.amount\",\"key\":\"amount\",\"label\":\"金额\",\"type\":\"currency\"}]}}");
    }

    private ArtifactDetail formWithReason() {
        return artifact("form", "form.leave", "{\"spec\":{\"title\":\"请假申请\",\"fields\":["
                + "{\"id\":\"field.leaveType\",\"key\":\"leaveType\",\"label\":\"请假类型\",\"type\":\"text\"},"
                + "{\"id\":\"field.reason\",\"key\":\"reason\",\"label\":\"申请说明\",\"type\":\"text\"}]}}");
    }

    private ArtifactDetail permission(String grants) {
        return artifact("permission", "perm.leave", "{\"spec\":{\"roles\":[],\"grants\":" + grants + "}}");
    }

    private ArtifactDetail artifact(String kind, String key, String content) {
        JsonNode node;
        try {
            node = json.readTree(content);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new ArtifactDetail(Ids.uuidv7(), PROJECT, kind, key, Ids.uuidv7(), 1, "digest", node, Instant.now());
    }
}
