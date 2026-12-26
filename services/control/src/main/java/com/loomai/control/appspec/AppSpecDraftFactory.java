package com.loomai.control.appspec;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.requirement.Clarification;
import com.loomai.control.requirement.Requirement;
import com.loomai.control.requirement.RequirementAnalyzer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Deterministic AppSpec scaffold for the FR-01 first milestone. A planner can
 * later replace this pure builder; the important invariants are stable IDs,
 * traceability to the requirement, explicit assumptions and blocking issues.
 */
@Component
public class AppSpecDraftFactory {
    private final ObjectMapper json;
    private final RequirementAnalyzer analyzer;

    public AppSpecDraftFactory(ObjectMapper json, RequirementAnalyzer analyzer) {
        this.json = json;
        this.analyzer = analyzer;
    }

    public ObjectNode build(Requirement requirement, List<Clarification> clarifications) {
        ObjectNode root = json.createObjectNode();
        root.put("apiVersion", "loom.dev/v1");
        root.put("kind", "AppSpec");
        ObjectNode spec = root.putObject("spec");
        String text = requirement.sourceText();
        String goal = analyzer.goal(text);

        ObjectNode outcome = spec.putObject("outcome");
        outcome.put("goal", goal);
        ObjectNode kpi = outcome.putArray("kpis").addObject();
        kpi.put("id", "kpi.cycle");
        kpi.put("statement", "申请从提交到审批完成可追踪");
        kpi.put("measure", "平均完成时长");

        ObjectNode scope = spec.putObject("scope");
        ArrayNode scopeIn = scope.putArray("in");
        for (String item : analyzer.scopeIn(text)) scopeIn.add(item);
        ArrayNode scopeOut = scope.putArray("out");
        for (String item : analyzer.scopeOut(text)) scopeOut.add(item);

        List<String> roleNames = new ArrayList<>(new LinkedHashSet<>(analyzer.roles(text)));
        if (clarification(clarifications, "approval_chain").map(this::answerText).orElse("").contains("总经理")
                && !roleNames.contains("总经理")) roleNames.add("总经理");
        if (!roleNames.contains("审批人")) roleNames.add("审批人");
        ArrayNode actors = spec.putArray("actors");
        for (String name : roleNames) {
            ObjectNode actor = actors.addObject();
            actor.put("id", roleId(name));
            actor.put("name", name);
            actor.put("kind", "internal");
        }

        List<FieldDraft> fields = new ArrayList<>();
        Set<String> usedKeys = new LinkedHashSet<>();
        for (RequirementAnalyzer.FieldCandidate candidate : analyzer.fields(text)) {
            if (!usedKeys.add(candidate.key())) continue;
            fields.add(new FieldDraft("field." + candidate.key(), candidate.key(), candidate.label(),
                    candidate.type(), candidate.required(), "字段"));
        }
        Optional<Clarification> attachment = clarification(clarifications, "attachment_required");
        if (attachment.map(this::answerText).orElse("").contains("必须上传")
                && fields.stream().noneMatch(field -> "attachment".equals(field.type()))) {
            String key = usedKeys.contains("attachment") ? "attachment2" : "attachment";
            usedKeys.add(key);
            fields.add(new FieldDraft("field." + key, key, "发票等附件", "attachment", true, "附件"));
        }
        ObjectNode data = spec.putObject("data");
        ObjectNode entity = data.putArray("entities").addObject();
        entity.put("id", "entity." + analyzer.entitySlug(text));
        entity.put("name", analyzer.forms(text).get(0));
        ArrayNode fieldArray = entity.putArray("fields");
        for (FieldDraft field : fields) {
            ObjectNode f = fieldArray.addObject();
            f.put("id", field.id());
            f.put("key", field.key());
            f.put("label", field.label());
            f.put("type", field.type());
            f.put("required", field.required());
            if ("currency".equals(field.type())) f.put("currency", "CNY");
        }

        Optional<Clarification> chain = clarification(clarifications, "approval_chain");
        Optional<Clarification> threshold = clarification(clarifications, "approval_threshold");
        ArrayNode process = spec.putArray("process");
        ObjectNode p = process.addObject();
        p.put("id", "process.main");
        p.put("name", "申请审批");
        p.put("summary", "申请人提交后" + chain.map(this::answerText).orElse("，按澄清答案进入审批")
                + (threshold.isPresent() ? "；金额阈值：" + answerText(threshold.get()) : ""));
        p.putArray("roleRefs").add("role.applicant").add("role.approver");
        p.putArray("steps").add("提交申请").add("审批处理");

        ArrayNode rules = spec.putArray("rules");
        ObjectNode thresholdRule = rules.addObject();
        thresholdRule.put("id", "rule.amount.threshold");
        thresholdRule.put("text", "审批阈值：" + threshold.map(this::answerText).orElse("待澄清确认"));
        thresholdRule.put("source", "requirement:" + requirement.id());
        thresholdRule.put("clarificationRef", threshold.map(c -> c.id().toString()).orElse(""));

        ArrayNode views = spec.putArray("views");
        views.addObject().put("id", "view.my").put("name", "我的申请").put("kind", "list")
                .put("purpose", "查看本人提交的申请");
        views.addObject().put("id", "view.todo").put("name", "待我审批").put("kind", "workbench")
                .put("purpose", "处理分配给自己的审批任务");

        ArrayNode permissions = spec.putArray("permissions");
        ArrayNode fieldRefs = json.createArrayNode();
        for (FieldDraft field : fields) fieldRefs.add(field.id());
        ObjectNode applicantPerm = permissions.addObject();
        applicantPerm.put("id", "perm.applicant");
        applicantPerm.put("roleId", "role.applicant");
        applicantPerm.set("actions", json.createArrayNode().add("read").add("create").add("submit"));
        applicantPerm.put("rowScope", "own");
        applicantPerm.set("fieldRefs", fieldRefs.deepCopy());
        ObjectNode approverPerm = permissions.addObject();
        approverPerm.put("id", "perm.approver");
        approverPerm.put("roleId", "role.approver");
        approverPerm.set("actions", json.createArrayNode().add("read").add("approve"));
        approverPerm.put("rowScope", "assigned");
        approverPerm.set("fieldRefs", fieldRefs.deepCopy());

        spec.putArray("integrations");

        ArrayNode acceptance = spec.putArray("acceptance");
        ObjectNode ac1 = acceptance.addObject();
        ac1.put("id", "AC-01");
        ac1.put("statement", "申请人可在线提交申请，原始需求与提交内容可追踪");
        ac1.put("priority", "P0");
        ac1.put("requirementRef", "REQ-001");
        if (chain.isPresent()) {
            ObjectNode ac2 = acceptance.addObject();
            ac2.put("id", "AC-02");
            ac2.put("statement", "审批路径按澄清答案执行：" + answerText(chain.get()));
            ac2.put("priority", "P0");
            ac2.put("requirementRef", "REQ-001");
        }

        ArrayNode assumptions = spec.putArray("assumptions");
        ArrayNode openIssues = spec.putArray("openIssues");
        // Full clarification trail: every question (open, answered, accepted, rejected)
        // stays in the AppSpec so 需求规格书 never loses the questions that shaped it.
        ArrayNode clarificationTrail = spec.putArray("clarifications");
        for (Clarification c : clarifications) {
            ObjectNode entry = clarificationTrail.addObject();
            entry.put("id", c.id().toString());
            entry.put("code", c.code());
            entry.put("question", c.question());
            entry.put("impactScore", c.impactScore());
            entry.put("status", c.status());
            entry.put("reason", c.reason());
            ArrayNode opts = entry.putArray("options");
            if (c.options() != null) for (String option : c.options()) opts.add(option);
            entry.put("answer", c.answer());
            entry.put("assumption", c.assumption());
            entry.put("blocking", "open".equals(c.status()));
            entry.put("answeredBy", c.answeredBy() == null ? null : c.answeredBy().toString());
            entry.put("answeredAt", c.answeredAt() == null ? null : c.answeredAt().toString());
        }
        Set<String> consumedBySections = Set.of("approval_chain", "approval_threshold", "attachment_required");
        int assumptionNo = 0;
        int issueNo = 0;
        for (Clarification c : clarifications) {
            boolean accepted = "accepted".equals(c.status());
            boolean answeredDecision = "answered".equals(c.status()) && !consumedBySections.contains(c.code());
            if (accepted || answeredDecision) {
                assumptionNo++;
                ObjectNode a = assumptions.addObject();
                a.put("id", String.format("AS-%02d", assumptionNo));
                String decisionText = c.assumption() != null ? c.assumption() : c.answer();
                a.put("text", decisionText == null || decisionText.isBlank() ? c.question() : decisionText);
                a.put("question", c.question());
                a.put("code", c.code());
                a.put("status", "accepted");
                a.put("acceptedBy", c.answeredBy() == null ? null : c.answeredBy().toString());
                a.put("acceptedAt", c.answeredAt() == null ? null : c.answeredAt().toString());
                a.put("clarificationRef", c.id().toString());
                if (answeredDecision) a.put("decision", "answered");
            } else if ("open".equals(c.status())) {
                issueNo++;
                ObjectNode issue = openIssues.addObject();
                issue.put("id", String.format("OI-%02d", issueNo));
                issue.put("question", c.question());
                issue.put("code", c.code());
                issue.put("impactScore", c.impactScore());
                issue.put("clarificationId", c.id().toString());
                issue.put("blocking", true);
            }
        }

        spec.put("requirementRef", "REQ-001");
        spec.put("requirementId", requirement.id().toString());
        return root;
    }

    private Optional<Clarification> clarification(List<Clarification> list, String code) {
        return list.stream().filter(c -> code.equals(c.code())).findFirst();
    }

    private String answerText(Clarification c) {
        if ("accepted".equals(c.status())) return c.assumption() == null ? "按假设处理" : c.assumption();
        if ("answered".equals(c.status()) && c.answer() != null) return c.answer();
        if ("rejected".equals(c.status())) return "标记为不阻断";
        return "待澄清";
    }

    private String roleId(String name) {
        return switch (name) {
            case "申请人" -> "role.applicant";
            case "采购专员" -> "role.purchase_specialist";
            case "部门经理" -> "role.department_manager";
            case "总经理" -> "role.general_manager";
            case "财务专员" -> "role.finance_specialist";
            case "法务" -> "role.legal";
            default -> "role.approver";
        };
    }

    private record FieldDraft(String id, String key, String label, String type, boolean required, String group) {}
}
