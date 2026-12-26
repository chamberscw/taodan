package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** G0–G2 designer check: graph + condition variables limited to referenced forms / declared process variables. */
@Component
public class ProcessDesignValidator {
    private final ProcessGraphValidator graphValidator;

    public ProcessDesignValidator(ProcessGraphValidator graphValidator) {
        this.graphValidator = graphValidator;
    }

    public Result validate(JsonNode content, Set<String> formFieldKeys) {
        ProcessGraphValidator.Result graph = graphValidator.validate(content);
        List<ProcessGraphValidator.Finding> findings = new ArrayList<>(graph.findings());
        JsonNode spec = content == null ? null : content.get("spec");
        if (spec == null || !spec.isObject()) return new Result(false, findings);

        Set<String> fields = formFieldKeys == null ? Set.of() : formFieldKeys;
        Set<String> processVars = new HashSet<>();
        for (JsonNode variable : spec.path("variables")) processVars.add(variable.path("key").asText(""));

        JsonNode flows = spec.get("flows");
        if (flows != null && flows.isArray()) {
            for (int i = 0; i < flows.size(); i++) {
                JsonNode condition = flows.get(i).get("condition");
                if (condition != null && !condition.isNull()) {
                    checkCondition(condition, "/spec/flows/" + i + "/condition", fields, processVars, findings);
                }
            }
        }
        return new Result(findings.isEmpty(), findings);
    }

    private void checkCondition(JsonNode node, String path, Set<String> fields, Set<String> processVars,
                                List<ProcessGraphValidator.Finding> findings) {
        if (node == null) return;
        if (node.isObject()) {
            JsonNode var = node.get("var");
            if (var != null && var.isTextual()) {
                String reference = var.asText();
                boolean form = reference.startsWith("form.") && fields.contains(reference.substring(5));
                boolean process = reference.startsWith("process.") && processVars.contains(reference.substring(8));
                if (!form && !process) {
                    findings.add(new ProcessGraphValidator.Finding("G2", "FLOW_CONDITION_VAR_UNKNOWN", path,
                            "条件变量「" + reference + "」不存在或未声明：表单字段请写 form.<字段key>，流程变量请写 process.<变量key>。"
                                    + availableHint(fields, processVars)));
                }
            }
            node.fields().forEachRemaining(entry ->
                    checkCondition(entry.getValue(), path + "/" + entry.getKey(), fields, processVars, findings));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                checkCondition(node.get(i), path + "/" + i, fields, processVars, findings);
            }
        }
    }

    private String availableHint(Set<String> fields, Set<String> processVars) {
        String formList = fields.stream().filter(k -> !k.isBlank()).sorted().limit(20)
                .map(k -> "form." + k).reduce((a, b) -> a + "、" + b).orElse("（项目暂无表单字段）");
        String varList = processVars.stream().filter(k -> !k.isBlank()).sorted().limit(20)
                .map(k -> "process." + k).reduce((a, b) -> a + "、" + b).orElse("（未声明流程变量）");
        return "可用表单字段：" + formList + "；可用流程变量：" + varList + "。";
    }

    public record Result(boolean valid, List<ProcessGraphValidator.Finding> findings) {}
}
