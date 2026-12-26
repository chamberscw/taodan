package com.loomai.control.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.appspec.AppSpec;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic FR-02 artifact generation from a confirmed AppSpec. No model is
 * called: the output is reproducible, carries provenance, and the dependency
 * plan ensures rule/permission outputs exist before form/process/view tasks.
 */
@Component
public class ArtifactSynthesizer {
    public record TaskDef(String taskKey, String artifactKind, List<String> dependsOn) {}

    public static final List<TaskDef> TASKS = List.of(
            new TaskDef("permission", "permission", List.of()),
            new TaskDef("rule", "rule", List.of()),
            new TaskDef("form", "form", List.of("permission", "rule")),
            new TaskDef("process", "process", List.of("form", "rule")),
            new TaskDef("view_my", "view", List.of("form", "permission")),
            new TaskDef("view_todo", "view", List.of("form", "permission"))
    );

    private final ObjectMapper json;

    public ArtifactSynthesizer(ObjectMapper json) {
        this.json = json;
    }

    public ObjectNode synthesize(String taskKey, AppSpec appSpec) {
        return switch (taskKey) {
            case "permission" -> permission(appSpec);
            case "rule" -> rule(appSpec);
            case "form" -> form(appSpec);
            case "process" -> process(appSpec);
            case "view_my" -> view(appSpec, false);
            case "view_todo" -> view(appSpec, true);
            default -> throw new IllegalArgumentException("Unknown generation task: " + taskKey);
        };
    }

    public String artifactKey(String taskKey, AppSpec appSpec) {
        String suffix = suffix(appSpec);
        return switch (taskKey) {
            case "permission" -> "perm." + suffix;
            case "rule" -> "rule." + suffix;
            case "form" -> "form." + suffix;
            case "process" -> "process." + suffix;
            case "view_my" -> "view." + suffix + ".my";
            case "view_todo" -> "view." + suffix + ".todo";
            default -> throw new IllegalArgumentException("Unknown generation task: " + taskKey);
        };
    }

    public List<String> inputRefs(AppSpec appSpec) {
        return List.of("requirement:" + appSpec.requirementId(), "appSpec:" + appSpec.id() + "@" + appSpec.versionNo());
    }

    public String appSpecRef(AppSpec appSpec) {
        return "appspec." + appSpec.id() + "@" + appSpec.versionNo();
    }

    public long nextThreshold(AppSpec appSpec) {
        return threshold(appSpec).value().longValue();
    }

    private ObjectNode form(AppSpec appSpec) {
        JsonNode spec = spec(appSpec);
        JsonNode entity = entity(spec);
        ObjectNode root = document("FormDef", appSpec);
        ObjectNode out = root.putObject("spec");
        out.put("title", entity.path("name").asText("申请表单"));
        out.put("dataEntity", entity.path("id").asText("entity.application"));
        ArrayNode fields = out.putArray("fields");
        ArrayNode sectionIds = json.createArrayNode();
        int ordinal = 0;
        for (JsonNode field : entity.path("fields")) {
            ordinal++;
            ObjectNode f = field.deepCopy();
            f.put("required", field.path("required").asBoolean(false));
            String type = field.path("type").asText("text");
            if ("currency".equals(type) && !f.has("currency")) f.put("currency", "CNY");
            if ("attachment".equals(type)) { f.put("maxFiles", 5); f.put("maxSizeMb", 10); }
            if ("currency".equals(type)) {
                f.put("min", "0.01");
                ArrayNode validators = f.has("validators") && f.get("validators").isArray()
                        ? (ArrayNode) f.get("validators") : f.putArray("validators");
                ObjectNode validator = validators.addObject();
                validator.put("id", "v." + field.path("key").asText() + ".positive");
                ObjectNode expr = validator.putObject("expr");
                expr.put("op", "gt");
                expr.putObject("left").put("var", "form." + field.path("key").asText());
                expr.putObject("right").put("lit", "0.00");
                validator.put("message", "金额必须大于 0");
                verify(validator, spec, "inferred");
            }
            verify(f, spec, "inferred");
            fields.add(f);
            sectionIds.add(field.path("id").asText());
        }
        out.putObject("layout").putArray("sections").addObject()
                .put("id", "sec.main").put("title", "基本信息").set("fieldIds", sectionIds);
        out.putArray("actions").addObject().put("id", "act.submit").put("label", "提交申请").put("kind", "submit");
        out.putArray("permissionPolicyRefs").add(artifactKey("permission", appSpec));
        verify(root, spec, "inferred");
        return root;
    }

    private ObjectNode rule(AppSpec appSpec) {
        JsonNode spec = spec(appSpec);
        JsonNode amount = amountField(spec);
        JsonNode fallbackField = amount == null ? firstUsableField(spec) : null;
        Threshold threshold = threshold(appSpec);
        ObjectNode root = document("RuleSet", appSpec);
        ObjectNode out = root.putObject("spec");
        out.put("name", amount == null ? "基础审批规则" : "金额阈值规则");
        out.put("hitPolicy", "unique");
        ArrayNode inputs = out.putArray("inputs");
        ObjectNode input = inputs.addObject();
        input.put("key", amount != null ? amount.path("key").asText("amount")
                : fallbackField != null ? fallbackField.path("key").asText("reason") : "reason");
        input.put("label", amount != null ? amount.path("label").asText("金额")
                : fallbackField != null ? fallbackField.path("label").asText("申请说明") : "申请说明");
        input.put("type", amount != null ? "currency"
                : fallbackField != null ? fallbackField.path("type").asText("text") : "text");
        input.put("fieldRef", amount != null ? amount.path("id").asText()
                : fallbackField != null ? fallbackField.path("id").asText(firstFieldId(spec)) : firstFieldId(spec));
        verify(input, spec, "inferred");
        ObjectNode output = out.putArray("outputs").addObject();
        output.put("key", "requiresGm"); output.put("label", "需总经理审批"); output.put("type", "boolean");
        verify(output, spec, "inferred");
        ArrayNode rows = out.putArray("rows");
        if (amount == null) {
            ObjectNode row = rows.addObject();
            row.put("id", "row.fallback");
            row.putArray("conditions");
            row.putObject("outcomes").put("requiresGm", false);
            verify(row, spec, "assumption");
        } else {
            String key = amount.path("key").asText("amount");
            ObjectNode high = rows.addObject();
            high.put("id", "row.amount.gte");
            high.putArray("conditions").addObject().put("input", key).put("op", "gte")
                    .put("value", threshold.value().toPlainString());
            high.putObject("outcomes").put("requiresGm", true);
            verify(high, spec, threshold.assumed() ? "assumption" : "inferred");
            ObjectNode low = rows.addObject();
            low.put("id", "row.amount.lt");
            low.putArray("conditions").addObject().put("input", key).put("op", "lt")
                    .put("value", threshold.value().toPlainString());
            low.putObject("outcomes").put("requiresGm", false);
            verify(low, spec, threshold.assumed() ? "assumption" : "inferred");
        }
        verify(root, spec, threshold.assumed() ? "assumption" : "inferred");
        return root;
    }

    private ObjectNode process(AppSpec appSpec) {
        JsonNode spec = spec(appSpec);
        JsonNode amount = amountField(spec);
        Threshold threshold = threshold(appSpec);
        List<JsonNode> actors = actors(spec);
        JsonNode manager = actor(actors, "部门经理", "department_manager");
        JsonNode gm = actor(actors, "总经理", "general_manager");
        if (manager == null) manager = firstNonApplicant(actors);
        if (manager == null) manager = actor(actors, "申请人", "applicant");
        String managerRole = manager == null ? "role.applicant" : manager.path("id").asText();
        String managerName = manager == null ? "审批人" : manager.path("name").asText("审批人");
        String approvalLabel = "审批人".equals(managerName) || "审批处理".equals(managerName)
                ? "审批处理"
                : (managerName.endsWith("审批") ? managerName : managerName + "审批");
        boolean branch = gm != null && amount != null;

        ObjectNode root = document("ProcessDef", appSpec);
        ObjectNode out = root.putObject("spec");
        out.put("processKey", suffix(appSpec) + ".approval");
        ArrayNode nodes = out.putArray("nodes");
        ObjectNode start = nodes.addObject();
        start.put("id", "start"); start.put("type", "startEvent");
        verify(start, spec, "inferred");
        ObjectNode approval = nodes.addObject();
        approval.put("id", "manager_approval"); approval.put("type", "userTask");
        approval.put("name", approvalLabel);
        approval.putObject("assignment").put("kind", "role").put("roleId", managerRole);
        approval.put("formRef", artifactKey("form", appSpec));
        verify(approval, spec, "inferred");
        if (branch) {
            ObjectNode gateway = nodes.addObject();
            gateway.put("id", "amount_gateway"); gateway.put("type", "exclusiveGateway");
            gateway.put("defaultFlow", "flow.no_gm");
            verify(gateway, spec, "inferred");
            ObjectNode gmTask = nodes.addObject();
            gmTask.put("id", "gm_approval"); gmTask.put("type", "userTask");
            gmTask.put("name", gm.path("name").asText("总经理") + "审批");
            gmTask.putObject("assignment").put("kind", "role").put("roleId", gm.path("id").asText());
            gmTask.put("formRef", artifactKey("form", appSpec));
            verify(gmTask, spec, "inferred");
        }
        ObjectNode end = nodes.addObject();
        end.put("id", "end"); end.put("type", "endEvent");
        verify(end, spec, "inferred");

        ArrayNode flows = out.putArray("flows");
        addFlow(flows, "flow.start", "start", "manager_approval", null);
        if (branch) {
            addFlow(flows, "flow.manager_to_gateway", "manager_approval", "amount_gateway", null);
            ObjectNode condition = json.createObjectNode();
            condition.put("op", "gte");
            condition.putObject("left").put("var", "form." + amount.path("key").asText());
            condition.putObject("right").put("lit", threshold.value().toPlainString());
            addFlow(flows, "flow.amount_gte", "amount_gateway", "gm_approval", condition);
            addFlow(flows, "flow.no_gm", "amount_gateway", "end", null);
            addFlow(flows, "flow.gm_end", "gm_approval", "end", null);
        } else {
            addFlow(flows, "flow.manager_end", "manager_approval", "end", null);
        }
        out.putArray("timers").addObject().put("id", "timer.manager").put("attachedTo", "manager_approval")
                .put("duration", "PT24H");
        out.putArray("variables").addObject().put("key", "requiresGm").put("type", "boolean");
        verify(root, spec, "inferred");
        return root;
    }

    private ObjectNode view(AppSpec appSpec, boolean todo) {
        JsonNode spec = spec(appSpec);
        JsonNode entity = entity(spec);
        ObjectNode root = document("ViewDef", appSpec);
        ObjectNode out = root.putObject("spec");
        out.put("title", todo ? "待我审批" : "我的申请");
        out.put("kind", todo ? "workbench" : "list");
        out.putObject("dataSource").put("entityId", entity.path("id").asText("entity.application"));
        ArrayNode columns = out.putArray("columns");
        boolean amountAdded = false;
        for (JsonNode field : entity.path("fields")) {
            ObjectNode column = columns.addObject();
            column.put("fieldRef", field.path("id").asText());
            column.put("label", field.path("label").asText(field.path("key").asText()));
            column.put("format", format(field.path("type").asText()));
            column.put("sortable", "currency".equals(field.path("type").asText()) || "date".equals(field.path("type").asText()));
            verify(column, spec, "inferred");
            if ("currency".equals(field.path("type").asText())) amountAdded = true;
        }
        ArrayNode filters = out.putArray("filters");
        JsonNode select = firstFieldOfType(spec, "select");
        if (select != null) {
            ObjectNode filter = filters.addObject();
            filter.put("id", "filter." + select.path("key").asText()); filter.put("fieldRef", select.path("id").asText());
            filter.put("label", select.path("label").asText()); filter.put("control", "select");
            verify(filter, spec, "inferred");
        }
        ArrayNode sort = out.putArray("sort");
        if (amountAdded) sort.addObject().put("fieldRef", amountField(spec).path("id").asText()).put("direction", "desc");
        out.putArray("rowActions").addObject().put("id", "act.open").put("label", todo ? "处理待办" : "打开申请").put("kind", "openDetail");
        ArrayNode bindings = out.putArray("roleBindings");
        List<JsonNode> actors = actors(spec);
        JsonNode role = todo ? actor(actors, "审批", "approver") : actor(actors, "申请人", "applicant");
        if (role == null) role = actors.isEmpty() ? null : actors.get(0);
        if (role != null) bindings.addObject().put("roleId", role.path("id").asText()).put("isDefault", true);
        verify(root, spec, "inferred");
        return root;
    }

    private ObjectNode permission(AppSpec appSpec) {
        JsonNode spec = spec(appSpec);
        JsonNode entity = entity(spec);
        ObjectNode root = document("PermissionPolicy", appSpec);
        ObjectNode out = root.putObject("spec");
        ArrayNode roles = out.putArray("roles");
        for (JsonNode actor : actors(spec)) {
            ObjectNode role = roles.addObject();
            role.put("id", actor.path("id").asText()); role.put("name", actor.path("name").asText());
            verify(role, spec, "inferred");
        }
        ArrayNode grants = out.putArray("grants");
        int n = 0;
        for (JsonNode p : spec.path("permissions")) {
            n++;
            ArrayNode actions = p.path("actions").isArray() ? (ArrayNode) p.get("actions") : json.createArrayNode();
            ObjectNode grant = grants.addObject();
            grant.put("id", "grant." + p.path("roleId").asText() + "." + n);
            grant.put("roleId", p.path("roleId").asText());
            grant.putObject("resource").put("kind", "entity").put("id", entity.path("id").asText("entity.application"));
            grant.set("actions", actions.deepCopy());
            boolean write = actions.toString().contains("create") || actions.toString().contains("update");
            ArrayNode fieldRules = grant.putArray("fieldRules");
            for (JsonNode ref : p.path("fieldRefs")) {
                ObjectNode fr = fieldRules.addObject();
                fr.put("fieldRef", ref.asText()); fr.put("access", write ? "write" : "read");
            }
            if ("own".equals(p.path("rowScope").asText())) {
                ObjectNode filter = grant.putObject("rowFilter");
                filter.put("op", "eq");
                filter.putObject("left").put("var", "record.submitter");
                filter.putObject("right").put("var", "actor.id");
            }
            verify(grant, spec, "inferred");
        }
        if (grants.isEmpty()) {
            for (JsonNode actor : actors(spec)) {
                ArrayNode actions = json.createArrayNode().add("read");
                ObjectNode grant = grants.addObject();
                grant.put("id", "grant." + actor.path("id").asText());
                grant.put("roleId", actor.path("id").asText());
                grant.putObject("resource").put("kind", "entity").put("id", entity.path("id").asText());
                grant.set("actions", actions); grant.putArray("fieldRules");
                verify(grant, spec, "assumption");
            }
        }
        verify(root, spec, "inferred");
        return root;
    }

    private ObjectNode document(String kind, AppSpec appSpec) {
        ObjectNode root = json.createObjectNode();
        root.put("apiVersion", "loom.dev/v1");
        root.put("kind", kind);
        root.put("appSpecRef", appSpecRef(appSpec));
        return root;
    }

    private void verify(ObjectNode element, JsonNode spec, String basis) {
        ObjectNode provenance = element.putObject("provenance");
        ArrayNode refs = provenance.putArray("requirementRefs");
        for (String ref : requirementRefs(spec)) refs.add(ref);
        provenance.put("basis", basis);
        if ("assumption".equals(basis)) {
            String aid = spec.path("assumptions").isArray() && spec.path("assumptions").size() > 0
                    ? spec.path("assumptions").get(0).path("id").asText() : "AS-01";
            provenance.putArray("assumptionRefs").add(aid);
        }
        provenance.put("sourceAppSpec", spec.path("requirementId").asText(""));
    }

    private JsonNode spec(AppSpec appSpec) {
        JsonNode spec = appSpec.content().path("spec");
        if (!spec.isObject()) throw new IllegalStateException("AppSpec has no spec object");
        return spec;
    }

    private JsonNode entity(JsonNode spec) {
        JsonNode e = spec.path("data").path("entities").get(0);
        if (e == null || !e.isObject()) throw new IllegalStateException("AppSpec.data.entities[0] is required");
        return e;
    }

    private JsonNode amountField(JsonNode spec) { return firstFieldOfType(spec, "currency"); }

    private JsonNode firstFieldOfType(JsonNode spec, String type) {
        for (JsonNode f : entity(spec).path("fields")) if (type.equals(f.path("type").asText())) return f;
        return null;
    }

    /** First field that can feed a decision table; attachments are skipped because they are not comparable. */
    private JsonNode firstUsableField(JsonNode spec) {
        for (JsonNode f : entity(spec).path("fields")) if (!"attachment".equals(f.path("type").asText())) return f;
        return null;
    }

    private String firstFieldId(JsonNode spec) {
        JsonNode f = entity(spec).path("fields").get(0);
        return f == null ? "field.reason" : f.path("id").asText("field.reason");
    }

    private List<JsonNode> actors(JsonNode spec) {
        List<JsonNode> list = new ArrayList<>();
        for (JsonNode a : spec.path("actors")) list.add(a);
        return list;
    }

    private JsonNode actor(List<JsonNode> actors, String nameToken, String idToken) {
        for (JsonNode a : actors) if (a.path("name").asText().contains(nameToken) || a.path("id").asText().contains(idToken)) return a;
        return null;
    }

    private JsonNode firstNonApplicant(List<JsonNode> actors) {
        for (JsonNode a : actors) if (!a.path("id").asText().contains("applicant")) return a;
        return null;
    }

    private void addFlow(ArrayNode flows, String id, String from, String to, JsonNode condition) {
        ObjectNode flow = flows.addObject();
        flow.put("id", id); flow.put("from", from); flow.put("to", to);
        if (condition != null) flow.set("condition", condition);
        ObjectNode provenance = flow.putObject("provenance");
        provenance.putArray("requirementRefs").add("REQ-001");
        provenance.put("basis", "inferred");
    }

    private String format(String type) {
        return switch (type) { case "currency" -> "amount"; case "date" -> "date"; case "select" -> "badge"; default -> "text"; };
    }

    private String suffix(AppSpec appSpec) {
        String id = entity(spec(appSpec)).path("id").asText("application");
        String suffix = id.contains(".") ? id.substring(id.lastIndexOf('.') + 1) : id;
        suffix = suffix.replaceAll("[^a-zA-Z0-9_]", "_").toLowerCase();
        return suffix.isBlank() ? "application" : (suffix.length() > 60 ? suffix.substring(0, 60) : suffix);
    }

    private List<String> requirementRefs(JsonNode spec) {
        Set<String> refs = new LinkedHashSet<>();
        for (JsonNode a : spec.path("acceptance")) if (a.hasNonNull("requirementRef")) refs.add(a.get("requirementRef").asText());
        if (refs.isEmpty() && spec.hasNonNull("requirementRef")) refs.add(spec.get("requirementRef").asText());
        if (refs.isEmpty()) refs.add("REQ-001");
        return List.copyOf(refs);
    }

    private Threshold threshold(AppSpec appSpec) {
        JsonNode spec = spec(appSpec);
        String text = spec.path("rules").isArray() && spec.path("rules").size() > 0 ? spec.path("rules").get(0).path("text").asText() : "";
        Matcher matcher = Pattern.compile("[0-9][0-9,]*(?:\\.[0-9]+)?").matcher(text);
        if (matcher.find()) {
            try { return new Threshold(new BigDecimal(matcher.group().replace(",", "")), false); } catch (NumberFormatException ignored) {}
        }
        return new Threshold(new BigDecimal("50000.00"), true);
    }

    private record Threshold(BigDecimal value, boolean assumed) {}
}
