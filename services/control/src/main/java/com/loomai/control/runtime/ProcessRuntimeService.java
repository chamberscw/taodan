package com.loomai.control.runtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.lowcode.ConditionEvaluator;
import com.loomai.control.lowcode.FormEvaluationRequest;
import com.loomai.control.lowcode.FormEvaluationResult;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.lowcode.RuleEvaluationResult;
import com.loomai.control.lowcode.RuleSetEvaluator;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Phase-2 executable process runtime for the MVP process subset. */
@Service
public class ProcessRuntimeService {
    private static final UUID SYSTEM_ACTOR = new UUID(0, 0);

    public record TaskView(UUID id, UUID projectId, UUID instanceId, UUID releaseId, String nodeId, String formRef,
                           String title, String assigneeKind, String assigneeRoleId, UUID assigneeUserId,
                           String status, String decision, Instant dueAt, boolean overdue,
                           Instant createdAt, Instant completedAt,
                           UUID groupId, String approvalMode, Integer approvedCount, Integer totalTasks) {}
    public record TaskDetail(TaskView task, UUID instanceId, UUID initiatorId, String instanceStatus, JsonNode data,
                             JsonNode variables, JsonNode form, FormEvaluationResult formState,
                             List<String> allowedActions, boolean canWithdraw) {}
    public record TaskActionRequest(String action, String comment, UUID toUserId, JsonNode data, JsonNode variables) {}
    public record ActionView(UUID id, UUID instanceId, UUID taskId, UUID actorId, String action, String comment,
                             JsonNode data, JsonNode variables, JsonNode result, Instant createdAt) {}
    public record ReasonRequest(String reason) {}
    public record NotificationView(UUID id, UUID projectId, UUID instanceId, UUID taskId, String recipientRoleId,
                                   UUID recipientUserId, String kind, String title, String message,
                                   Instant createdAt, Instant readAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final RuntimeDefinitionService definitions;
    private final FormRuntimeService forms;
    private final ConditionEvaluator conditions;
    private final RuleSetEvaluator rules;
    private final AuditTrailService audit;
    private final ProjectService projects;
    private final AccessService access;

    public ProcessRuntimeService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                                 RuntimeDefinitionService definitions, FormRuntimeService forms,
                                 ConditionEvaluator conditions, RuleSetEvaluator rules,
                                 AuditTrailService audit, ProjectService projects, AccessService access) {
        this.db = db; this.json = json; this.workspace = workspace; this.definitions = definitions;
        this.forms = forms; this.conditions = conditions; this.rules = rules; this.audit = audit;
        this.projects = projects; this.access = access;
    }

    public List<TaskView> listProjectTasks(UUID projectId, String status, boolean mine) {
        projects.get(projectId);
        List<Record> rows = db.fetch("select * from control.runtime_task where tenant_id = ? and project_id = ? "
                + (status == null || status.isBlank() ? "" : "and status = ? ") + "order by created_at desc, id desc limit 500",
                status == null || status.isBlank() ? new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId)}
                        : new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId), status});
        Set<String> roles = applicationRoles(projectId);
        List<TaskView> out = new ArrayList<>();
        for (Record r : rows) if (!mine || canAct(r, workspace.actorId(), roles)) out.add(mapTask(r));
        return out;
    }

    public List<TaskView> listInstanceTasks(UUID instanceId) {
        requireInstance(instanceId);
        return db.fetch("select * from control.runtime_task where tenant_id = ? and instance_id = ? order by created_at, id",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId)).map(this::mapTask);
    }

    public TaskDetail detail(UUID taskId) {
        Record task = task(taskId);
        Record instance = instance(Ids.fromBytes(task.get("instance_id", byte[].class)));
        UUID projectId = Ids.fromBytes(task.get("project_id", byte[].class));
        RuntimeDefinitionService.Snapshot snapshot = snapshotForInstance(instance);
        String formRef = nonBlankOrNull(task.get("form_ref", String.class));
        JsonNode form = formRef == null ? null : snapshot.forms().get(formRef);
        JsonNode data = objectOrEmpty(instance.get("data_json", String.class));
        JsonNode vars = objectOrEmpty(instance.get("variables_json", String.class));
        Set<String> roles = applicationRoles(projectId);
        FormEvaluationResult state = null;
        if (form != null) {
            state = forms.evaluateContent(form, new FormEvaluationRequest(map(data), map(vars),
                    new FormEvaluationRequest.Actor(workspace.actorId().toString(), new ArrayList<>(roles))), projectId);
        }
        List<String> allowed = new ArrayList<>();
        if ("open".equals(task.get("status", String.class)) && canAct(task, workspace.actorId(), roles)) {
            allowed.add("approve"); allowed.add("reject"); allowed.add("transfer");
        }
        UUID initiator = instance.get("initiator_id", byte[].class) == null ? null : Ids.fromBytes(instance.get("initiator_id", byte[].class));
        boolean withdraw = "running".equals(instance.get("status", String.class))
                && (workspace.actorId().equals(initiator) || access.hasActionGrant(workspace.tenantId(), workspace.actorId(),
                projectId, "project.member.manage"));
        return new TaskDetail(mapTask(task), Ids.fromBytes(task.get("instance_id", byte[].class)), initiator,
                instance.get("status", String.class), data, vars, form, state, allowed, withdraw);
    }

    @Transactional
    public TaskDetail act(UUID taskId, TaskActionRequest request) {
        if (request == null || request.action() == null) throw ApiException.badRequest("TASK_ACTION_REQUIRED", "action is required");
        Record task = task(taskId);
        if (!"open".equals(task.get("status", String.class))) throw ApiException.conflict("TASK_NOT_OPEN", "Task is not open", null);
        UUID projectId = Ids.fromBytes(task.get("project_id", byte[].class));
        Set<String> roles = applicationRoles(projectId);
        if (!canAct(task, workspace.actorId(), roles)) throw ApiException.forbidden("TASK_NOT_ASSIGNED", "Task is not assigned to current actor");
        if ("transfer".equals(request.action())) {
            transfer(task, request);
            return detail(taskId);
        }
        if (!Set.of("approve", "reject").contains(request.action()))
            throw ApiException.badRequest("TASK_ACTION_INVALID", "action must be approve, reject or transfer");
        decide(task, request, roles);
        return detail(taskId);
    }

    private void transfer(Record task, TaskActionRequest request) {
        if (request.toUserId() == null) throw ApiException.badRequest("TRANSFER_TARGET_REQUIRED", "toUserId is required");
        if (request.toUserId().equals(workspace.actorId())) throw ApiException.unprocessable("TRANSFER_TO_SELF", "Cannot transfer a task to yourself", null);
        UUID projectId = Ids.fromBytes(task.get("project_id", byte[].class));
        if (!access.hasActionGrant(workspace.tenantId(), request.toUserId(), projectId, "runtime.access"))
            throw ApiException.unprocessable("TRANSFER_TARGET_NOT_RUNTIME_USER", "Target user has no runtime.access in this project", null);
        UUID taskId = Ids.fromBytes(task.get("id", byte[].class));
        db.execute("update control.runtime_task set assignee_kind = 'user', assignee_role_id = null, assignee_user_id = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ? and status = 'open'",
                Ids.binary(request.toUserId()), Ids.binary(workspace.tenantId()), Ids.binary(taskId));
        db.execute("update control.runtime_timer set status = 'cancelled' where tenant_id = ? and task_id = ? and status = 'scheduled'",
                Ids.binary(workspace.tenantId()), Ids.binary(taskId));
        action(taskId, projectId, Ids.fromBytes(task.get("instance_id", byte[].class)), "transfer", request.comment(), null, null,
                Map.of("toUserId", request.toUserId().toString()));
        insertNotification(projectId, Ids.fromBytes(task.get("instance_id", byte[].class)), taskId, "task_transferred", "待办转交",
                task.get("title", String.class) + " 已转交给 " + request.toUserId(), request.toUserId(), null,
                "task:" + taskId + ":transfer:" + UUID.randomUUID());
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_transferred", "runtimeTask", taskId.toString(), null,
                Map.of("toUserId", request.toUserId().toString(), "taskId", taskId.toString()));
    }

    private void decide(Record task, TaskActionRequest request, Set<String> roles) {
        UUID taskId = Ids.fromBytes(task.get("id", byte[].class));
        UUID instanceId = Ids.fromBytes(task.get("instance_id", byte[].class));
        Record instance = instance(instanceId);
        if (!"running".equals(instance.get("status", String.class))) throw ApiException.conflict("INSTANCE_NOT_RUNNING", "Instance is no longer running", null);
        UUID projectId = Ids.fromBytes(task.get("project_id", byte[].class));
        UUID releaseId = instance.get("release_id", byte[].class) == null ? null : Ids.fromBytes(instance.get("release_id", byte[].class));
        RuntimeDefinitionService.Snapshot snapshot = snapshotForInstance(instance);
        State state = new State(instanceId, projectId, releaseId, snapshot,
                objectOrEmpty(instance.get("data_json", String.class)), objectOrEmpty(instance.get("variables_json", String.class)),
                instance.get("initiator_id", byte[].class) == null ? null : Ids.fromBytes(instance.get("initiator_id", byte[].class)),
                instance.get("current_node_id", String.class));
        merge(state.data, request.data(), "data");
        merge(state.variables, request.variables(), "variables");
        boolean approved = "approve".equals(request.action());
        if (approved) validateForm(state, snapshot, task.get("node_id", String.class), task.get("form_ref", String.class), roles);
        applyRules(state);
        byte[] groupBytes = task.get("group_id", byte[].class);
        UUID groupId = groupBytes == null ? null : Ids.fromBytes(groupBytes);
        if (!approved) {
            if (groupId != null) {
                rejectGroupedTask(task, state, groupId, projectId, taskId, instanceId, request);
                return;
            }
            persistState(state, "cancelled");
            db.execute("update control.runtime_task set status = 'rejected', decision = 'rejected', completed_at = current_timestamp(6), completed_by = ?, updated_at = current_timestamp(6) "
                            + "where tenant_id = ? and id = ? and status = 'open'", Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(taskId));
            cancelOtherTasks(instanceId, taskId);
            cancelTimers(instanceId, null);
            action(taskId, projectId, instanceId, "reject", request.comment(), request.data(), request.variables(), Map.of("decision", "rejected"));
            audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_rejected", "runtimeTask", taskId.toString(), null,
                    Map.of("instanceId", instanceId.toString(), "comment", request.comment() == null ? "" : request.comment()));
            return;
        }
        // Persist the validated form values + derived variables before following outgoing flows.
        persistState(state, "running");
        db.execute("update control.runtime_task set status = 'completed', decision = 'approved', completed_at = current_timestamp(6), completed_by = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ? and status = 'open'", Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(taskId));
        cancelTimers(instanceId, taskId);
        action(taskId, projectId, instanceId, "approve", request.comment(), request.data(), request.variables(), Map.of("decision", "approved"));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_approved", "runtimeTask", taskId.toString(), null,
                Map.of("instanceId", instanceId.toString(), "comment", request.comment() == null ? "" : request.comment()));
        if (groupId != null && !completeGroupedApproval(task, groupId, taskId, instanceId, projectId)) return;
        advance(state, task.get("node_id", String.class), 0);
    }

    /**
     * 会签/或签/比例会签：一名审批人同意后推进分组计数；达到通过条件时把同组其余 open 待办置为 cancelled
     * 并返回 true（调用方继续流转），否则返回 false（实例停在该节点等待其他审批人）。
     */
    private boolean completeGroupedApproval(Record task, UUID groupId, UUID taskId, UUID instanceId, UUID projectId) {
        Record g = group(groupId);
        String mode = g.get("mode", String.class);
        int required = g.get("required_approvals", Integer.class);
        int total = g.get("total_tasks", Integer.class);
        int approvedCount = g.get("approved_count", Integer.class) + 1;
        int rejectedCount = g.get("rejected_count", Integer.class);
        int remainingOpen = Math.max(0, total - approvedCount - rejectedCount);
        ApprovalGroupPolicy.Outcome outcome = ApprovalGroupPolicy.afterApprove(mode, required, total, approvedCount, remainingOpen);
        db.execute("update control.runtime_task_group set approved_count = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                approvedCount, Ids.binary(workspace.tenantId()), Ids.binary(groupId));
        if (outcome != ApprovalGroupPolicy.Outcome.APPROVED) return false;
        db.execute("update control.runtime_task_group set status = 'completed', completed_at = current_timestamp(6), updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(groupId));
        cancelGroupOpenTasks(groupId, taskId, instanceId);
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_group_completed", "runtimeTaskGroup", groupId.toString(), null,
                Map.of("instanceId", instanceId.toString(), "nodeId", task.get("node_id", String.class), "mode", mode,
                        "approvedCount", approvedCount, "totalTasks", total));
        return true;
    }

    /**
     * 会签/或签/比例会签：一名审批人驳回后记录 rejected_count；仅当分组判定为拒绝时才终止实例
     * （会签任一驳回即拒；或签需全部驳回；比例会签在剩余待办不足以达标时拒绝）。
     */
    private void rejectGroupedTask(Record task, State state, UUID groupId, UUID projectId, UUID taskId, UUID instanceId, TaskActionRequest request) {
        Record g = group(groupId);
        String mode = g.get("mode", String.class);
        int required = g.get("required_approvals", Integer.class);
        int total = g.get("total_tasks", Integer.class);
        int approvedCount = g.get("approved_count", Integer.class);
        int rejectedCount = g.get("rejected_count", Integer.class) + 1;
        int remainingOpen = Math.max(0, total - approvedCount - rejectedCount);
        ApprovalGroupPolicy.Outcome outcome = ApprovalGroupPolicy.afterReject(mode, required, total, approvedCount, rejectedCount, remainingOpen);
        db.execute("update control.runtime_task set status = 'rejected', decision = 'rejected', completed_at = current_timestamp(6), completed_by = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ? and status = 'open'", Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(taskId));
        db.execute("update control.runtime_task_group set rejected_count = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                rejectedCount, Ids.binary(workspace.tenantId()), Ids.binary(groupId));
        action(taskId, projectId, instanceId, "reject", request.comment(), request.data(), request.variables(),
                Map.of("decision", "rejected", "groupOutcome", outcome.name().toLowerCase()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_rejected", "runtimeTask", taskId.toString(), null,
                Map.of("instanceId", instanceId.toString(), "comment", request.comment() == null ? "" : request.comment()));
        if (outcome != ApprovalGroupPolicy.Outcome.REJECTED) return;
        db.execute("update control.runtime_task_group set status = 'rejected', completed_at = current_timestamp(6), updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(groupId));
        persistState(state, "cancelled");
        cancelOtherTasks(instanceId, taskId);
        cancelTimers(instanceId, null);
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.task_group_rejected", "runtimeTaskGroup", groupId.toString(), null,
                Map.of("instanceId", instanceId.toString(), "nodeId", task.get("node_id", String.class), "mode", mode));
    }

    private Record group(UUID groupId) {
        Record g = db.fetchOne("select mode, required_approvals, total_tasks, approved_count, rejected_count, status from control.runtime_task_group where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(groupId));
        if (g == null) throw ApiException.conflict("TASK_GROUP_MISSING", "Task group not found: " + groupId, null);
        return g;
    }

    private void cancelGroupOpenTasks(UUID groupId, UUID exceptTaskId, UUID instanceId) {
        db.execute("update control.runtime_task set status = 'cancelled', updated_at = current_timestamp(6) where tenant_id = ? and instance_id = ? and group_id = ? and status = 'open' and id <> ?",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId), Ids.binary(groupId), Ids.binary(exceptTaskId));
        db.execute("update control.runtime_timer set status = 'cancelled' where tenant_id = ? and status = 'scheduled' and task_id in "
                        + "(select id from control.runtime_task where tenant_id = ? and group_id = ? and status = 'cancelled')",
                Ids.binary(workspace.tenantId()), Ids.binary(workspace.tenantId()), Ids.binary(groupId));
    }

    @Transactional
    public void withdraw(UUID instanceId, ReasonRequest request) { terminate(instanceId, "withdraw", request == null ? null : request.reason()); }
    @Transactional
    public void cancel(UUID instanceId, ReasonRequest request) { terminate(instanceId, "cancel", request == null ? null : request.reason()); }

    private void terminate(UUID instanceId, String actionName, String reason) {
        Record i = instance(instanceId);
        if (!"running".equals(i.get("status", String.class))) throw ApiException.conflict("INSTANCE_NOT_RUNNING", "Instance is no longer running", null);
        UUID projectId = Ids.fromBytes(i.get("project_id", byte[].class));
        UUID initiator = i.get("initiator_id", byte[].class) == null ? null : Ids.fromBytes(i.get("initiator_id", byte[].class));
        boolean allowed = workspace.actorId().equals(initiator) || access.hasActionGrant(workspace.tenantId(), workspace.actorId(), projectId, "project.member.manage");
        if (!allowed) throw ApiException.forbidden("INSTANCE_TERMINATE_FORBIDDEN", "Only the initiator or a project manager can withdraw/cancel");
        db.execute("update control.process_instance set status = 'cancelled', finished_at = current_timestamp(6), updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        db.execute("update control.runtime_task set status = 'cancelled', updated_at = current_timestamp(6) where tenant_id = ? and instance_id = ? and status = 'open'",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        db.execute("update control.runtime_task_group set status = 'cancelled', updated_at = current_timestamp(6) where tenant_id = ? and instance_id = ? and status = 'open'",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        cancelTimers(instanceId, null);
        action(null, projectId, instanceId, actionName, reason, null, null, Map.of("reason", reason == null ? "" : reason));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "runtime.instance_" + actionName, "processInstance", instanceId.toString(), null,
                Map.of("reason", reason == null ? "" : reason));
    }

    public List<ActionView> timeline(UUID instanceId) {
        instance(instanceId);
        return db.fetch("select id, instance_id, task_id, actor_id, action, comment, data_json, variables_json, result_json, created_at "
                        + "from control.runtime_task_action where tenant_id = ? and instance_id = ? order by created_at, id",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId)).map(this::mapAction);
    }

    public List<NotificationView> notifications(UUID projectId, boolean unreadOnly) {
        projects.get(projectId);
        Set<String> roles = applicationRoles(projectId);
        return db.fetch("select id, project_id, instance_id, task_id, recipient_user_id, recipient_role_id, kind, title, message, created_at, read_at "
                        + "from control.runtime_notification where tenant_id = ? and project_id = ? order by created_at desc, id desc limit 200",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId)).stream()
                .filter(r -> notificationRecipient(r, roles)).filter(r -> !unreadOnly || r.get("read_at", LocalDateTime.class) == null)
                .map(this::mapNotification).toList();
    }

    @Transactional
    public NotificationView markRead(UUID notificationId) {
        Record r = db.fetchOne("select id, project_id, instance_id, task_id, recipient_user_id, recipient_role_id, kind, title, message, created_at, read_at "
                + "from control.runtime_notification where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(notificationId));
        if (r == null) throw ApiException.notFound("NOTIFICATION_NOT_FOUND", "Notification not found");
        Set<String> roles = applicationRoles(Ids.fromBytes(r.get("project_id", byte[].class)));
        if (!notificationRecipient(r, roles)) throw ApiException.notFound("NOTIFICATION_NOT_FOUND", "Notification not found");
        db.execute("update control.runtime_notification set read_at = coalesce(read_at, current_timestamp(6)) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(notificationId));
        Record updated = db.fetchOne("select id, project_id, instance_id, task_id, recipient_user_id, recipient_role_id, kind, title, message, created_at, read_at "
                + "from control.runtime_notification where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(notificationId));
        return mapNotification(updated == null ? r : updated);
    }

    /** Called after an instance row is inserted by ProcessInstanceService. */
    @Transactional
    public void start(UUID instanceId) {
        Record i = instance(instanceId);
        if (!"running".equals(i.get("status", String.class))) return;
        UUID projectId = Ids.fromBytes(i.get("project_id", byte[].class));
        UUID releaseId = i.get("release_id", byte[].class) == null ? null : Ids.fromBytes(i.get("release_id", byte[].class));
        RuntimeDefinitionService.Snapshot snapshot = snapshotForInstance(i);
        State state = new State(instanceId, projectId, releaseId, snapshot,
                objectOrEmpty(i.get("data_json", String.class)), objectOrEmpty(i.get("variables_json", String.class)),
                i.get("initiator_id", byte[].class) == null ? null : Ids.fromBytes(i.get("initiator_id", byte[].class)),
                i.get("current_node_id", String.class));
        for (JsonNode variable : snapshot.process().path("spec").path("variables")) {
            String key = variable.path("key").asText();
            if (!key.isBlank() && !state.variables.has(key)) state.variables.set(key, variable.has("initial") ? variable.get("initial").deepCopy() : json.nullNode());
        }
        applyRules(state);
        String node = state.currentNode();
        if (node == null || node.isBlank()) node = firstStart(snapshot.process());
        if (node == null) throw ApiException.conflict("RUNTIME_NO_START_NODE", "ProcessDef has no startEvent", null);
        enterNode(state, node, 0);
    }

    private void advance(State state, String nodeId, int depth) {
        JsonNode node = findNode(state.snapshot.process(), nodeId);
        if (node == null) throw ApiException.conflict("RUNTIME_NODE_MISSING", "Process node not found: " + nodeId, null);
        state.setCurrentNode(nodeId);
        enterNode(state, nextFrom(state, node), depth + 1);
    }

    private void enterNode(State state, String nodeId, int depth) {
        if (depth > 100) throw ApiException.conflict("RUNTIME_LOOP_LIMIT", "Process transition limit exceeded", null);
        JsonNode node = findNode(state.snapshot.process(), nodeId);
        if (node == null) throw ApiException.conflict("RUNTIME_NODE_MISSING", "Process node not found: " + nodeId, null);
        String type = node.path("type").asText();
        if ("endEvent".equals(type)) {
            state.setCurrentNode(nodeId); state.status = "completed"; state.finishedAt = now();
            persistState(state, "completed");
            cancelTimers(state.instanceId, null);
            return;
        }
        if ("userTask".equals(type)) {
            state.setCurrentNode(nodeId);
            persistState(state, "running");
            createTask(state, node);
            return;
        }
        String next = nextFrom(state, node);
        enterNode(state, next, depth + 1);
    }

    private void createTask(State state, JsonNode node) {
        String nodeId = node.path("id").asText();
        JsonNode assignment = node.path("assignment");
        String kind = assignment.path("kind").asText("");
        String roleId = null; UUID userId = null;
        String fallbackRoleId = null;
        if ("role".equals(kind)) {
            roleId = assignment.path("roleId").asText(null);
            // 审批角色在项目内没有任何持有人时，任务对所有人不可见（待办任务无数据）。
            // 回退为「审批人为发起人」，让发起人能在任务中心看到并办理该待办。
            if (roleId != null && state.initiatorId != null && !roleHasHolders(state.projectId, roleId)) {
                fallbackRoleId = roleId;
                kind = "initiator";
                userId = state.initiatorId;
                roleId = null;
            }
        }
        else if ("user".equals(kind)) { userId = uuidOrNull(assignment.path("userId").asText(null)); if (userId == null) throw ApiException.conflict("RUNTIME_ASSIGNEE_USER_INVALID", "Task assignment userId is not a UUID", null); }
        else if ("initiator".equals(kind)) { userId = state.initiatorId; if (userId == null) throw ApiException.conflict("RUNTIME_INITIATOR_MISSING", "Instance has no initiator", null); }
        else throw ApiException.conflict("RUNTIME_ASSIGNMENT_INVALID", "Unsupported task assignment kind: " + kind, null);
        String title = nodeDisplayName(node);
        String formRef = node.hasNonNull("formRef") ? nonBlankOrNull(node.get("formRef").asText()) : null;
        JsonNode timer = timerFor(state.snapshot.process(), nodeId);
        LocalDateTime dueAt = timer == null ? null : addDuration(now(), timer.path("duration").asText());
        String approvalMode = node.path("approvalMode").asText(ApprovalGroupPolicy.MODE_SINGLE);
        if (ApprovalGroupPolicy.isMultiMode(approvalMode) && "role".equals(kind)) {
            List<UUID> holders = roleHolders(state.projectId, roleId);
            if (!holders.isEmpty()) {
                int configured = node.path("requiredApprovals").isIntegralNumber() ? node.path("requiredApprovals").asInt() : 1;
                int required = ApprovalGroupPolicy.requiredApprovals(approvalMode, configured, holders.size());
                UUID groupId = Ids.uuidv7();
                db.execute("insert into control.runtime_task_group (id, tenant_id, project_id, instance_id, node_id, mode, required_approvals, total_tasks, approved_count, rejected_count, status, created_at, updated_at) "
                                + "values (?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 'open', current_timestamp(6), current_timestamp(6))",
                        Ids.binary(groupId), Ids.binary(workspace.tenantId()), Ids.binary(state.projectId), Ids.binary(state.instanceId),
                        nodeId, approvalMode, required, holders.size());
                for (UUID holder : holders) {
                    insertTask(state, nodeId, "user", null, holder, groupId, title, formRef, timer, dueAt,
                            null, approvalMode, required, holders.size());
                }
                return;
            }
        }
        insertTask(state, nodeId, kind, roleId, userId, null, title, formRef, timer, dueAt, fallbackRoleId, null, null, null);
    }

    /** 插入单条待办（含 timer、通知、审计）。group_id 非空表示属于会签/或签/比例会签分组。 */
    private void insertTask(State state, String nodeId, String kind, String roleId, UUID userId, UUID groupId,
                            String title, String formRef, JsonNode timer, LocalDateTime dueAt, String fallbackRoleId,
                            String approvalMode, Integer requiredApprovals, Integer totalTasks) {
        UUID taskId = Ids.uuidv7();
        db.execute("insert into control.runtime_task (id, tenant_id, project_id, instance_id, release_id, node_id, form_ref, title, assignee_kind, assignee_role_id, assignee_user_id, status, due_at, created_at, updated_at, group_id) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'open', ?, current_timestamp(6), current_timestamp(6), ?)",
                Ids.binary(taskId), Ids.binary(workspace.tenantId()), Ids.binary(state.projectId), Ids.binary(state.instanceId),
                state.releaseId == null ? null : Ids.binary(state.releaseId),
                nodeId, formRef, title, kind, roleId, userId == null ? null : Ids.binary(userId), dueAt,
                groupId == null ? null : Ids.binary(groupId));
        if (timer != null) {
            db.execute("insert into control.runtime_timer (id, tenant_id, project_id, instance_id, task_id, node_id, timer_id, duration, due_at, status) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'scheduled')",
                    Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()), Ids.binary(state.projectId), Ids.binary(state.instanceId), Ids.binary(taskId),
                    nodeId, timer.path("id").asText(), timer.path("duration").asText(), dueAt);
        }
        insertNotification(state.projectId, state.instanceId, taskId, "task_assigned", "新的待办：" + title,
                "流程任务 " + title + " 已分配，截止时间 " + (dueAt == null ? "未设置" : dueAt.toString()), userId, roleId, "task:" + taskId + ":assigned");
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("nodeId", nodeId);
        auditDetail.put("assigneeKind", kind);
        if (fallbackRoleId != null) {
            auditDetail.put("configuredAssigneeKind", "role");
            auditDetail.put("configuredRoleId", fallbackRoleId);
            auditDetail.put("fallback", "role_unassigned_to_initiator");
        }
        if (groupId != null) {
            auditDetail.put("groupId", groupId.toString());
            auditDetail.put("approvalMode", approvalMode);
            auditDetail.put("requiredApprovals", requiredApprovals);
            auditDetail.put("totalTasks", totalTasks);
        }
        audit.record(state.projectId, "user", state.initiatorId == null ? SYSTEM_ACTOR.toString() : state.initiatorId.toString(), null,
                "runtime.task_created", "runtimeTask", taskId.toString(), null, auditDetail);
    }

    /** 项目内是否至少有一名未撤销的用户持有该应用角色。 */
    private boolean roleHasHolders(UUID projectId, String roleId) {
        return db.fetchOne("select 1 from control.application_role_assignment where tenant_id = ? and project_id = ? and role_id = ? and revoked_at is null limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), roleId) != null;
    }

    /** 项目内持有该应用角色（未撤销）的全部用户，按 user_id 排序，用于会签/或签/比例会签逐人生成待办。 */
    private List<UUID> roleHolders(UUID projectId, String roleId) {
        List<UUID> holders = new ArrayList<>();
        for (Record r : db.fetch("select distinct user_id from control.application_role_assignment where tenant_id = ? and project_id = ? and role_id = ? and revoked_at is null order by user_id",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), roleId)) {
            byte[] user = r.get("user_id", byte[].class);
            if (user != null) holders.add(Ids.fromBytes(user));
        }
        return holders;
    }

    private void validateForm(State state, RuntimeDefinitionService.Snapshot snapshot, String nodeId, String formRef, Set<String> roles) {
        if (formRef == null || formRef.isBlank()) return;
        JsonNode form = snapshot.forms().get(formRef);
        if (form == null) throw ApiException.conflict("RUNTIME_FORM_NOT_FOUND", "Task formRef is missing from pinned release: " + formRef, null);
        FormEvaluationResult result = forms.evaluateContent(form, new FormEvaluationRequest(map(state.data), map(state.variables),
                new FormEvaluationRequest.Actor(workspace.actorId().toString(), new ArrayList<>(roles))), state.projectId);
        if (!result.valid()) throw ApiException.unprocessable("FORM_VALIDATION_FAILED", "Task form has validation errors", Map.of("form", result));
    }

    private void applyRules(State state) {
        for (JsonNode rule : state.snapshot.rules().values()) {
            Map<String, Object> inputs = new LinkedHashMap<>();
            for (JsonNode input : rule.path("spec").path("inputs")) {
                String key = input.path("key").asText();
                String fieldRef = input.path("fieldRef").asText("");
                String formKey = formKeyFor(state.snapshot, fieldRef, key);
                inputs.put(key, state.data.has(formKey) ? json.convertValue(state.data.get(formKey), Object.class) : null);
            }
            RuleEvaluationResult result;
            try { result = rules.evaluate(rule, inputs); }
            catch (RuntimeException e) { throw ApiException.unprocessable("RULE_EVALUATION_ERROR", e.getMessage(), null); }
            if (result.conflict()) throw ApiException.unprocessable("RULE_CONFLICT", "A unique hit-policy rule matched multiple rows", null);
            for (Map<String, Object> outcome : result.outcomes()) {
                for (Map.Entry<String, Object> e : outcome.entrySet()) {
                    if (state.variables.has(e.getKey())) state.variables.set(e.getKey(), json.valueToTree(e.getValue()));
                }
            }
        }
    }

    private String formKeyFor(RuntimeDefinitionService.Snapshot snapshot, String fieldRef, String fallback) {
        for (JsonNode form : snapshot.forms().values()) for (JsonNode field : form.path("spec").path("fields")) {
            if (field.path("id").asText().equals(fieldRef)) return field.path("key").asText(fallback);
        }
        return fallback;
    }

    private String nextFrom(State state, JsonNode node) {
        String nodeId = node.path("id").asText();
        String defaultFlow = node.path("defaultFlow").asText("");
        List<JsonNode> outgoing = new ArrayList<>();
        for (JsonNode flow : state.snapshot.process().path("spec").path("flows")) if (nodeId.equals(flow.path("from").asText())) outgoing.add(flow);
        for (JsonNode flow : outgoing) {
            if (!flow.hasNonNull("condition")) continue;
            if (flow.path("id").asText().equals(defaultFlow)) continue;
            ObjectNode context = conditionContext(state);
            boolean matched;
            try { matched = conditions.test(flow.get("condition"), context); }
            catch (RuntimeException e) { throw ApiException.unprocessable("RUNTIME_CONDITION_ERROR", e.getMessage(), null); }
            if (matched) return flow.path("to").asText();
        }
        for (JsonNode flow : outgoing) if (flow.path("id").asText().equals(defaultFlow)) return flow.path("to").asText();
        for (JsonNode flow : outgoing) if (!flow.hasNonNull("condition")) return flow.path("to").asText();
        throw ApiException.conflict("RUNTIME_NO_MATCHING_FLOW", "No outgoing flow matched at node " + nodeId, null);
    }

    /** Condition context with declared form fields and process variables prefilled (null defaults), matching designer preview/simulation. */
    private ObjectNode conditionContext(State state) {
        ObjectNode formContext = json.createObjectNode();
        for (JsonNode form : state.snapshot.forms().values()) {
            for (JsonNode field : form.path("spec").path("fields")) {
                String key = field.path("key").asText("");
                if (!key.isBlank()) formContext.putNull(key);
            }
        }
        formContext.setAll(state.data);
        ObjectNode processContext = json.createObjectNode();
        for (JsonNode variable : state.snapshot.process().path("spec").path("variables")) {
            String key = variable.path("key").asText("");
            if (!key.isBlank()) processContext.set(key, variable.hasNonNull("initial") ? variable.get("initial") : json.nullNode());
        }
        processContext.setAll(state.variables);
        ObjectNode context = json.createObjectNode();
        context.set("form", formContext);
        context.set("process", processContext);
        return context;
    }

    static String nodeDisplayName(JsonNode node) {
        String name = node.path("name").asText("").trim();
        if (!name.isEmpty()) return name;
        String type = node.path("type").asText("");
        if ("startEvent".equals(type)) return "开始";
        if ("endEvent".equals(type)) return "结束";
        if ("exclusiveGateway".equals(type)) return "条件网关";
        return "用户任务";
    }

    private static String nonBlankOrNull(String value) { return value == null || value.isBlank() ? null : value; }

    private void persistState(State state, String status) {
        state.status = status;
        if (!"running".equals(status) && state.finishedAt == null) state.finishedAt = now();
        db.execute("update control.process_instance set data_json = ?, variables_json = ?, current_node_id = ?, status = ?, finished_at = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ?", jsonString(state.data), jsonString(state.variables), state.currentNode(), status,
                state.finishedAt, Ids.binary(workspace.tenantId()), Ids.binary(state.instanceId));
    }

    private void cancelOtherTasks(UUID instanceId, UUID exceptTaskId) {
        db.execute("update control.runtime_task set status = 'cancelled', updated_at = current_timestamp(6) where tenant_id = ? and instance_id = ? and status = 'open' and id <> ?",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId), Ids.binary(exceptTaskId));
    }
    private void cancelTimers(UUID instanceId, UUID taskId) {
        db.execute("update control.runtime_timer set status = 'cancelled' where tenant_id = ? and instance_id = ? and status = 'scheduled' "
                + (taskId == null ? "" : "and task_id = ?"), taskId == null
                ? new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(instanceId)}
                : new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(instanceId), Ids.binary(taskId)});
    }

    private void action(UUID taskId, UUID projectId, UUID instanceId, String action, String comment, JsonNode data, JsonNode variables, Map<String, Object> result) {
        db.execute("insert into control.runtime_task_action (id, tenant_id, project_id, instance_id, task_id, actor_id, action, comment, data_json, variables_json, result_json, trace_id) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(instanceId),
                taskId == null ? null : Ids.binary(taskId), Ids.binary(workspace.actorId()), action, comment,
                jsonString(data), jsonString(variables), jsonString(json.valueToTree(result)), org.slf4j.MDC.get("traceId"));
    }

    private void insertNotification(UUID projectId, UUID instanceId, UUID taskId, String kind, String title, String message,
                                    UUID recipientUser, String recipientRole, String sourceKey) {
        try {
            db.execute("insert ignore into control.runtime_notification (id, tenant_id, project_id, instance_id, task_id, recipient_user_id, recipient_role_id, kind, title, message, source_key) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()),
                    Ids.binary(projectId), Ids.binary(instanceId), taskId == null ? null : Ids.binary(taskId),
                    recipientUser == null ? null : Ids.binary(recipientUser), recipientRole, kind, title, message, sourceKey);
        } catch (RuntimeException ignored) { /* notification is a best-effort side record; the task transaction still holds */ }
    }

    private boolean notificationRecipient(Record r, Set<String> roles) {
        byte[] user = r.get("recipient_user_id", byte[].class);
        if (user != null) return workspace.actorId().equals(Ids.fromBytes(user));
        return roles.contains(r.get("recipient_role_id", String.class));
    }

    private boolean canAct(Record task, UUID actorId, Set<String> roles) {
        byte[] user = task.get("assignee_user_id", byte[].class);
        if (user != null) return actorId.equals(Ids.fromBytes(user));
        String role = task.get("assignee_role_id", String.class);
        return role != null && roles.contains(role);
    }

    private Set<String> applicationRoles(UUID projectId) {
        return new HashSet<>(db.fetch("select role_id from control.application_role_assignment where tenant_id = ? and project_id = ? and user_id = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(workspace.actorId())).map(r -> r.get("role_id", String.class)));
    }

    /** Release-pinned snapshot, or the current accepted artifacts when an instance runs without a release. */
    /** Snapshot pinned at instance start (definition_snapshot_json), falling back to legacy release/draft lookup. */
    private RuntimeDefinitionService.Snapshot snapshotForInstance(Record instance) {
        String pinnedJson = instance.get("definition_snapshot_json", String.class);
        if (pinnedJson != null && !pinnedJson.isBlank()) {
            try { return json.readValue(pinnedJson, RuntimeDefinitionService.Snapshot.class); }
            catch (JsonProcessingException ignored) { /* fall back to release/draft for corrupt legacy payloads */ }
        }
        UUID projectId = Ids.fromBytes(instance.get("project_id", byte[].class));
        return snapshot(projectId, instance.get("release_id", byte[].class), instance.get("process_key", String.class));
    }

    private RuntimeDefinitionService.Snapshot snapshot(UUID projectId, byte[] releaseIdBytes, String processKey) {
        UUID releaseId = releaseIdBytes == null ? null : Ids.fromBytes(releaseIdBytes);
        return releaseId == null
                ? definitions.loadDraft(workspace.tenantId(), projectId, processKey)
                : definitions.load(workspace.tenantId(), releaseId, processKey);
    }

    private Record task(UUID taskId) {
        Record r = db.fetchOne("select * from control.runtime_task where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(taskId));
        if (r == null) throw ApiException.notFound("TASK_NOT_FOUND", "Task not found");
        return r;
    }
    private Record instance(UUID instanceId) {
        Record r = db.fetchOne("select * from control.process_instance where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        if (r == null) throw ApiException.notFound("INSTANCE_NOT_FOUND", "Process instance not found");
        return r;
    }
    private Record requireInstance(UUID instanceId) { return instance(instanceId); }

    private TaskView mapTask(Record r) {
        LocalDateTime due = r.get("due_at", LocalDateTime.class);
        Instant dueAt = due == null ? null : due.toInstant(ZoneOffset.UTC);
        String status = r.get("status", String.class);
        boolean overdue = due != null && "open".equals(status) && due.isBefore(LocalDateTime.now());
        byte[] groupBytes = r.get("group_id", byte[].class);
        UUID groupId = groupBytes == null ? null : Ids.fromBytes(groupBytes);
        String approvalMode = null;
        Integer approvedCount = null;
        Integer totalTasks = null;
        if (groupId != null) {
            Record g = db.fetchOne("select mode, required_approvals, total_tasks, approved_count, rejected_count, status from control.runtime_task_group where tenant_id = ? and id = ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(groupId));
            if (g != null) {
                approvalMode = g.get("mode", String.class);
                approvedCount = g.get("approved_count", Integer.class);
                totalTasks = g.get("total_tasks", Integer.class);
            }
        }
        return new TaskView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                Ids.fromBytes(r.get("instance_id", byte[].class)), r.get("release_id", byte[].class) == null ? null : Ids.fromBytes(r.get("release_id", byte[].class)),
                r.get("node_id", String.class), r.get("form_ref", String.class), r.get("title", String.class), r.get("assignee_kind", String.class),
                r.get("assignee_role_id", String.class), r.get("assignee_user_id", byte[].class) == null ? null : Ids.fromBytes(r.get("assignee_user_id", byte[].class)),
                status, r.get("decision", String.class), dueAt, overdue,
                r.get("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), r.get("completed_at", LocalDateTime.class) == null ? null : r.get("completed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                groupId, approvalMode, approvedCount, totalTasks);
    }

    private ActionView mapAction(Record r) {
        return new ActionView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("instance_id", byte[].class)),
                r.get("task_id", byte[].class) == null ? null : Ids.fromBytes(r.get("task_id", byte[].class)), Ids.fromBytes(r.get("actor_id", byte[].class)),
                r.get("action", String.class), r.get("comment", String.class), parseNullable(r.get("data_json", String.class)),
                parseNullable(r.get("variables_json", String.class)), parseNullable(r.get("result_json", String.class)), r.get("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }

    private NotificationView mapNotification(Record r) {
        return new NotificationView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                Ids.fromBytes(r.get("instance_id", byte[].class)), r.get("task_id", byte[].class) == null ? null : Ids.fromBytes(r.get("task_id", byte[].class)),
                r.get("recipient_role_id", String.class), r.get("recipient_user_id", byte[].class) == null ? null : Ids.fromBytes(r.get("recipient_user_id", byte[].class)),
                r.get("kind", String.class), r.get("title", String.class), r.get("message", String.class),
                r.get("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), r.get("read_at", LocalDateTime.class) == null ? null : r.get("read_at", LocalDateTime.class).toInstant(ZoneOffset.UTC));
    }

    private void merge(ObjectNode target, JsonNode source, String label) {
        if (source == null || source.isNull()) return;
        if (!source.isObject()) throw ApiException.badRequest("TASK_PAYLOAD_INVALID", label + " must be an object");
        source.fields().forEachRemaining(e -> target.set(e.getKey(), e.getValue().deepCopy()));
    }
    private ObjectNode objectOrEmpty(String value) {
        if (value == null) return json.createObjectNode();
        try { JsonNode n = json.readTree(value); return n.isObject() ? (ObjectNode) n : json.createObjectNode(); }
        catch (JsonProcessingException e) { return json.createObjectNode(); }
    }
    private JsonNode parseNullable(String value) {
        if (value == null) return null;
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private Map<String, Object> map(JsonNode node) {
        if (node == null || !node.isObject()) return new LinkedHashMap<>();
        return json.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {});
    }
    private String jsonString(Object value) {
        if (value == null) return null;
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private JsonNode findNode(JsonNode process, String nodeId) {
        for (JsonNode n : process.path("spec").path("nodes")) if (nodeId.equals(n.path("id").asText())) return n;
        return null;
    }
    private String firstStart(JsonNode process) {
        for (JsonNode n : process.path("spec").path("nodes")) if ("startEvent".equals(n.path("type").asText())) return n.path("id").asText();
        return null;
    }
    private JsonNode timerFor(JsonNode process, String nodeId) {
        for (JsonNode t : process.path("spec").path("timers")) if (nodeId.equals(t.path("attachedTo").asText())) return t;
        return null;
    }
    private UUID uuidOrNull(String value) { if (value == null || value.isBlank()) return null; try { return UUID.fromString(value); } catch (IllegalArgumentException e) { return null; } }
    private LocalDateTime now() { return LocalDateTime.now(); }
    private LocalDateTime addDuration(LocalDateTime base, String value) {
        try {
            Instant i = value.startsWith("P") && !value.startsWith("PT")
                    ? base.toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC).plus(Period.parse(value)).toInstant()
                    : base.toInstant(ZoneOffset.UTC).plus(Duration.parse(value));
            return LocalDateTime.ofInstant(i, ZoneOffset.UTC);
        } catch (RuntimeException e) { throw ApiException.conflict("RUNTIME_TIMER_INVALID", "Timer duration is invalid: " + value, null); }
    }

    private static final class State {
        final UUID instanceId, projectId, releaseId;
        final RuntimeDefinitionService.Snapshot snapshot;
        final ObjectNode data, variables;
        final UUID initiatorId;
        String status;
        String currentNode;
        LocalDateTime finishedAt;
        State(UUID instanceId, UUID projectId, UUID releaseId, RuntimeDefinitionService.Snapshot snapshot,
              ObjectNode data, ObjectNode variables, UUID initiatorId, String currentNode) {
            this.instanceId = instanceId; this.projectId = projectId; this.releaseId = releaseId; this.snapshot = snapshot;
            this.data = data; this.variables = variables; this.initiatorId = initiatorId; this.status = "running";
            this.currentNode = currentNode;
        }
        String currentNode() { return currentNode; }
        void setCurrentNode(String node) { this.currentNode = node; }
    }
}
