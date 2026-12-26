package com.loomai.control.assist;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.lowcode.FormEvaluationRequest;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.lowcode.FormEvaluationResult;
import com.loomai.control.lowcode.PermissionCheckRequest;
import com.loomai.control.lowcode.PermissionEvaluationResult;
import com.loomai.control.lowcode.PermissionEvaluator;
import com.loomai.control.memory.ProjectMemoryService;
import com.loomai.control.modelgateway.ModelGatewayService;
import com.loomai.control.runtime.ProcessInstanceService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** FR-05 deterministic runtime assistance. Suggestions never mutate form/workflow state. */
@Service
public class RuntimeAssistService {
    public record AssistRequest(String kind, String taskId, Integer taskRevision, UUID formArtifactId, UUID instanceId,
                                Map<String, Object> values, List<String> roleIds, String actorId, String departmentId,
                                String question, String dataClassification, List<String> unavailableProviders) {}
    public record AssistantResponse(UUID suggestionId, String kind, String status, boolean degraded, String message,
                                    JsonNode content, JsonNode citations, Integer taskRevision, String traceId,
                                    Instant createdAt) {}
    public record FeedbackRequest(String result, String reasonCode, String note) {}
    public record FeedbackView(UUID id, UUID suggestionId, String result, String reasonCode, String note,
                               String actorId, Instant createdAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ArtifactRepository artifacts;
    private final FormRuntimeService forms;
    private final PermissionEvaluator permissions;
    private final ProcessInstanceService instances;
    private final ModelGatewayService gateway;
    private final ProjectMemoryService memories;

    public RuntimeAssistService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                                ArtifactRepository artifacts, FormRuntimeService forms,
                                PermissionEvaluator permissions, ProcessInstanceService instances,
                                ModelGatewayService gateway, ProjectMemoryService memories) {
        this.db = db; this.json = json; this.workspace = workspace; this.artifacts = artifacts;
        this.forms = forms; this.permissions = permissions; this.instances = instances; this.gateway = gateway; this.memories = memories;
    }

    @Transactional
    public AssistantResponse create(UUID projectId, AssistRequest request) {
        if (request == null || request.kind() == null) throw ApiException.badRequest("ASSIST_KIND_REQUIRED", "kind is required");
        String kind = request.kind();
        if (!Set.of("field_suggestion", "task_summary", "answer", "next_action").contains(kind))
            throw ApiException.badRequest("ASSIST_KIND_UNKNOWN", "kind must be field_suggestion/task_summary/answer/next_action");
        String classification = request.dataClassification() == null || request.dataClassification().isBlank() ? "internal" : request.dataClassification();
        var preview = gateway.preview(new ModelGatewayService.InvocationRequest("copilot.chat", classification,
                request.question() == null ? kind : request.question(), request.unavailableProviders()));
        if (preview.manualOnly()) {
            ObjectNode content = json.createObjectNode();
            content.put("fallback", "manual"); content.put("degraded", true);
            return new AssistantResponse(null, kind, "degraded", true,
                    "辅助暂不可用，仍可手工办理", content, json.createArrayNode(), request.taskRevision(), traceId(), Instant.now());
        }
        Built built = switch (kind) {
            case "field_suggestion" -> fieldSuggestions(projectId, request);
            case "task_summary" -> approvalSummary(projectId, request);
            case "answer" -> answer(projectId, request);
            case "next_action" -> nextActions(projectId, request);
            default -> throw new IllegalStateException();
        };
        UUID id = Ids.uuidv7();
        String taskId = request.taskId() == null || request.taskId().isBlank() ? "task-" + id : request.taskId();
        db.execute("insert into assist.assistant_suggestion (id, tenant_id, project_id, task_id, task_revision, kind, status, content, citations, missing_info, trace_id, created_at, expires_at) "
                        + "values (?, ?, ?, ?, ?, ?, 'shown', ?, ?, null, ?, current_timestamp(6), date_add(current_timestamp(6), interval 1 hour))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), taskId,
                request.taskRevision() == null ? 0 : request.taskRevision(), kind, jsonString(built.content()),
                jsonString(built.citations()), traceId());
        return new AssistantResponse(id, kind, "shown", false, "建议仅供确认，不自动写入或提交", built.content(),
                built.citations(), request.taskRevision(), traceId(), Instant.now());
    }

    public AssistantResponse get(UUID suggestionId) {
        Record r = db.fetchOne("select id, kind, status, content, citations, task_revision, trace_id, created_at from assist.assistant_suggestion where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(suggestionId));
        if (r == null) throw ApiException.notFound("ASSIST_SUGGESTION_NOT_FOUND", "Assistant suggestion not found");
        return new AssistantResponse(suggestionId, r.get("kind", String.class), r.get("status", String.class), false,
                "建议仅供确认，不自动写入或提交", parse(r.get("content", String.class)), parse(r.get("citations", String.class)),
                r.get("task_revision", Integer.class), r.get("trace_id", String.class), instant(r.get("created_at", LocalDateTime.class)));
    }

    @Transactional
    public FeedbackView feedback(UUID suggestionId, FeedbackRequest request) {
        AssistantResponse suggestion = get(suggestionId);
        String result = request == null ? null : request.result();
        if (!Set.of("helpful", "inaccurate", "missing_evidence", "other").contains(result))
            throw ApiException.badRequest("FEEDBACK_RESULT_INVALID", "result must be helpful/inaccurate/missing_evidence/other");
        Record existing = db.fetchOne("select id from assist.feedback where tenant_id = ? and suggestion_id = ? and actor_id = ? order by created_at desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(suggestionId), Ids.binary(workspace.actorId()));
        if (existing == null) {
            UUID id = Ids.uuidv7();
            db.execute("insert into assist.feedback (id, tenant_id, suggestion_id, actor_id, result, reason_code, note, created_at) values (?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                    Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(suggestionId), Ids.binary(workspace.actorId()),
                    result, request.reasonCode(), request.note());
            return new FeedbackView(id, suggestionId, result, request.reasonCode(), request.note(), workspace.actorId().toString(), Instant.now());
        }
        UUID id = Ids.fromBytes(existing.get("id", byte[].class));
        db.execute("update assist.feedback set result = ?, reason_code = ?, note = ? where tenant_id = ? and id = ?",
                result, request.reasonCode(), request.note(), Ids.binary(workspace.tenantId()), Ids.binary(id));
        return new FeedbackView(id, suggestionId, result, request.reasonCode(), request.note(), workspace.actorId().toString(), Instant.now());
    }

    public void deleteFeedback(UUID id) {
        db.execute("delete from assist.feedback where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
    }

    private Built fieldSuggestions(UUID projectId, AssistRequest request) {
        if (request.formArtifactId() == null) throw ApiException.badRequest("FORM_ARTIFACT_REQUIRED", "formArtifactId is required");
        ArtifactDetail form = artifacts.findDetail(workspace.tenantId(), request.formArtifactId())
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Form artifact not found"));
        if (!"form".equals(form.kind())) throw ApiException.unprocessable("NOT_A_FORM", "artifact is not a FormDef", null);
        Map<String, Object> values = request.values() == null ? Map.of() : request.values();
        List<String> roleIds = request.roleIds() == null ? List.of() : request.roleIds();
        // Permission filtering is applied before looking at any field.
        Map<String, String> fieldAccess = new HashMap<>();
        boolean anyPermission = false, anyAllow = false;
        for (ArtifactDetail doc : projectArtifacts(projectId, "permission")) {
            anyPermission = true;
            PermissionEvaluationResult result = permissions.evaluate(doc.content(), new PermissionCheckRequest("read", "entity",
                    form.content().path("spec").path("dataEntity").asText(), roleIds, request.actorId(), request.departmentId(), values));
            if (result.allowed()) { anyAllow = true; fieldAccess.putAll(result.fieldAccess()); }
        }
        var eval = forms.evaluate(form.id(), new FormEvaluationRequest(values, Map.of(),
                new FormEvaluationRequest.Actor(request.actorId(), roleIds)));
        Map<String, FormEvaluationResult.FieldState> states = new HashMap<>();
        for (var state : eval.fields()) states.put(state.fieldId(), state);
        ArrayNode suggestions = json.createArrayNode();
        ArrayNode citations = json.createArrayNode();
        int index = 0;
        for (JsonNode field : form.content().path("spec").path("fields")) {
            String fieldId = field.path("id").asText();
            var state = states.get(fieldId);
            Object current = values.get(field.path("key").asText());
            boolean empty = current == null || (current instanceof String s && s.isBlank());
            boolean visible = state != null && state.visible() && !state.readOnly() && empty;
            boolean denied = anyPermission && (!anyAllow || "none".equals(fieldAccess.get(fieldId)));
            if (visible && !denied && "select".equals(field.path("type").asText())) {
                JsonNode option = null;
                for (JsonNode candidate : field.path("options")) if (!candidate.path("disabled").asBoolean(false)) { option = candidate; break; }
                if (option != null) {
                    ObjectNode s = suggestions.addObject();
                    s.put("fieldId", fieldId); s.put("fieldKey", field.path("key").asText()); s.put("label", field.path("label").asText());
                    s.set("suggestedValue", option.get("value"));
                    s.put("suggestionText", "建议填写：" + option.path("label").asText());
                    s.put("basis", "字段可见、为空，候选值来自该字段首个启用选项");
                    s.put("needsConfirmation", true);
                    s.put("sourcePath", "/spec/fields/" + index + "/options");
                    ObjectNode c = citations.addObject();
                    c.put("artifactId", form.id().toString()); c.put("title", "FormDef: " + field.path("label").asText());
                    c.put("path", "/spec/fields/" + index + "/options");
                }
            }
            index++;
        }
        ObjectNode content = json.createObjectNode(); content.set("suggestions", suggestions);
        if (suggestions.isEmpty()) content.put("message", anyPermission && !anyAllow ? "当前没有可访问的字段建议" : "当前没有可确定性生成的字段建议");
        content.put("aiGenerated", false); content.put("needsConfirmation", true);
        return new Built(content, citations);
    }

    private Built approvalSummary(UUID projectId, AssistRequest request) {
        if (request.instanceId() == null) throw ApiException.badRequest("INSTANCE_REQUIRED", "instanceId is required for task_summary");
        var inst = instances.get(request.instanceId());
        if (!inst.projectId().equals(projectId)) throw ApiException.unprocessable("INSTANCE_PROJECT_MISMATCH", "instance is outside project", null);
        ArrayNode facts = json.createArrayNode();
        ObjectNode f1 = facts.addObject(); f1.put("label", "流程"); f1.put("value", inst.processKey()); f1.put("source", "/instances/" + inst.id() + "/processKey");
        ObjectNode f2 = facts.addObject(); f2.put("label", "当前节点"); f2.put("value", inst.currentNodeId() == null ? "未设置" : inst.currentNodeId()); f2.put("source", "/instances/" + inst.id() + "/currentNodeId");
        ObjectNode f3 = facts.addObject(); f3.put("label", "发布版本"); f3.put("value", inst.releaseVersion() == null ? "未绑定" : "v" + inst.releaseVersion()); f3.put("source", "/instances/" + inst.id() + "/releaseVersion");
        ArrayNode timeline = json.createArrayNode();
        ObjectNode t1 = timeline.addObject(); t1.put("at", String.valueOf(inst.startedAt())); t1.put("event", "实例启动");
        ObjectNode t2 = timeline.addObject(); t2.put("at", String.valueOf(inst.updatedAt())); t2.put("event", "最近一次数据变更");
        ArrayNode missing = json.createArrayNode();
        ObjectNode content = json.createObjectNode();
        content.put("summaryText", "流程 " + inst.processKey() + " 当前停留在 " + inst.currentNodeId() + "，发布版本 v" + inst.releaseVersion() + "。");
        content.set("facts", facts); content.set("inferences", json.createArrayNode());
        content.set("timeline", timeline); content.set("missingMaterials", missing);
        content.set("ruleConflicts", json.createArrayNode());
        content.put("hasAnomaly", false); content.put("noAnomalyStatement", "未发现异常");
        content.put("aiGenerated", true); content.put("generatedAt", Instant.now().toString());
        content.put("snapshotDigest", CanonicalJson.sha256(json.valueToTree(inst)));
        content.put("snapshotVersion", "process_instance:" + inst.id());
        ArrayNode citations = json.createArrayNode();
        ObjectNode c = citations.addObject(); c.put("title", "ProcessInstance"); c.put("path", "/instances/" + inst.id()); c.put("effectiveDate", String.valueOf(inst.startedAt()));
        return new Built(content, citations);
    }

    private Built answer(UUID projectId, AssistRequest request) {
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty()) throw ApiException.badRequest("QUESTION_REQUIRED", "question is required for answer");
        List<Policy> matches = POLICIES.stream().filter(p -> p.keywords().stream().anyMatch(question::contains)).toList();
        ArrayNode citations = json.createArrayNode();
        ObjectNode content = json.createObjectNode();
        List<ProjectMemoryService.MemoryView> confirmedMemories = memories.context(projectId, null).stream().limit(5).toList();
        if (matches.isEmpty() && confirmedMemories.isEmpty()) {
            content.put("answer", "未找到可引用依据");
            content.put("insufficientEvidence", true);
            content.put("nextAction", "提交问题或申请补充制度");
            content.put("aiGenerated", true);
        } else {
            StringBuilder text = new StringBuilder();
            for (Policy p : matches) {
                if (!text.isEmpty()) text.append("\n");
                text.append(p.title()).append(" ").append(p.section()).append("：").append(p.text());
                ObjectNode c = citations.addObject(); c.put("title", p.title()); c.put("section", p.section());
                c.put("effectiveDate", p.effectiveDate()); c.put("text", p.text());
            }
            for (ProjectMemoryService.MemoryView m : confirmedMemories) {
                if (!text.isEmpty()) text.append("\n");
                text.append("项目记忆[").append(m.kind()).append("] ").append(m.title()).append("：").append(m.content());
                ObjectNode c = citations.addObject(); c.put("kind", "project_memory"); c.put("memoryId", m.id().toString());
                c.put("title", m.title()); c.put("sourceRef", m.sourceRef()); c.put("text", m.content());
            }
            content.put("answer", text.toString());
            content.put("insufficientEvidence", false);
            content.put("ruleExplanationOnly", true);
            content.put("aiGenerated", true);
            if (!confirmedMemories.isEmpty()) content.put("memoryContextUsed", true);
            content.put("missingNote", "仅解释现行规则，不替用户作出审批决定或承诺审批结果");
        }
        return new Built(content, citations);
    }

    private Built nextActions(UUID projectId, AssistRequest request) {
        if (request.instanceId() == null) throw ApiException.badRequest("INSTANCE_REQUIRED", "instanceId is required for next_action");
        var inst = instances.get(request.instanceId());
        List<String> roles = request.roleIds() == null ? List.of() : request.roleIds();
        ArrayNode actions = json.createArrayNode();
        if (roles.isEmpty()) throw ApiException.forbidden("ASSIST_NO_ROLE", "no role context for next-action planning");
        boolean roleAllowed = false;
        if ("running".equals(inst.status()) && inst.currentNodeId() != null) {
            for (ArtifactDetail proc : projectArtifacts(projectId, "process")) for (JsonNode node : proc.content().path("spec").path("nodes")) {
                if (!inst.currentNodeId().equals(node.path("id").asText())) continue;
                String kind = node.path("assignment").path("kind").asText("");
                if ("role".equals(kind) && roles.contains(node.path("assignment").path("roleId").asText())) roleAllowed = true;
                if ("user".equals(kind) && request.actorId() != null && request.actorId().equals(node.path("assignment").path("userId").asText())) roleAllowed = true;
                if ("initiator".equals(kind) && !roles.isEmpty()) roleAllowed = true;
            }
            if (roleAllowed) {
                ObjectNode a = actions.addObject(); a.put("code", "open_current_task"); a.put("label", "打开当前节点任务");
                a.put("reason", "实例运行中，当前节点 " + inst.currentNodeId() + " 的分配与当前角色匹配"); a.put("requiresConfirmation", true);
                a.put("enabled", true);
            }
        }
        ObjectNode c = json.createObjectNode(); c.set("actions", actions); c.put("aiGenerated", false);
        if (actions.isEmpty()) c.put("message", "没有可依据当前任务状态与角色给出的下一步建议");
        return new Built(c, json.createArrayNode());
    }

    private List<ArtifactDetail> projectArtifacts(UUID projectId, String kind) {
        return artifacts.findAll(workspace.tenantId(), projectId).stream()
                .filter(s -> kind.equals(s.kind()))
                .map(s -> artifacts.findDetail(workspace.tenantId(), s.id()).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
    }

    private record Built(JsonNode content, JsonNode citations) {}
    private record Policy(String title, String section, String effectiveDate, String text, List<String> keywords) {}
    private static final List<Policy> POLICIES = List.of(
            new Policy("采购付款管理办法", "第五章 5.2 条", "2026-01-01", "采购付款金额达到人民币50000元时，须增加总经理审批。", List.of("采购", "付款", "50000", "五万", "总经理")),
            new Policy("费用报销制度", "第七章 7.1 条", "2026-01-01", "费用报销应当提交合法有效的原始凭证，缺少凭证的申请应要求申请人补充。", List.of("报销", "凭证", "发票", "材料")),
            new Policy("请假管理制度", "第四章 4.3 条", "2026-01-01", "连续请假三天及以上的，须增加总监审批。", List.of("请假", "三天", "总监", "年假")));

    private String traceId() { return MDC.get("traceId") == null ? "" : MDC.get("traceId"); }
    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private JsonNode parse(String value) {
        try { return value == null ? json.nullNode() : json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
