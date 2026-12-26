package com.loomai.control.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.appspec.AppSpec;
import com.loomai.control.appspec.AppSpecDraftFactory;
import com.loomai.control.lowcode.FormDesignValidator;
import com.loomai.control.lowcode.ProcessGraphValidator;
import com.loomai.control.lowcode.RuleDesignValidator;
import com.loomai.control.requirement.Clarification;
import com.loomai.control.requirement.Requirement;
import com.loomai.control.requirement.RequirementAnalyzer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ArtifactSynthesizerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ArtifactSynthesizer synthesizer = new ArtifactSynthesizer(json);
    private final UUID projectId = UUID.randomUUID();

    private AppSpec confirmedSpec() {
        Requirement requirement = new Requirement(UUID.randomUUID(), projectId,
                "采购付款需要在线申请与分级审批。金额超过五万元需总经理审批，部门经理先审。",
                List.of(), "clarifying", null, Instant.now());
        List<Clarification> answers = List.of(
                new Clarification(UUID.randomUUID(), requirement.id(), "approval_chain", "q", 90,
                        List.of(), "r", 1, "answered", "部门经理 → 总经理（按金额）", null,
                        UUID.randomUUID(), Instant.now(), Instant.now()),
                new Clarification(UUID.randomUUID(), requirement.id(), "approval_threshold", "q", 80,
                        List.of(), "r", 1, "answered", "50,000.00", null,
                        UUID.randomUUID(), Instant.now(), Instant.now()),
                new Clarification(UUID.randomUUID(), requirement.id(), "attachment_required", "q", 60,
                        List.of(), "r", 1, "accepted", null, "发票附件必须上传",
                        UUID.randomUUID(), Instant.now(), Instant.now()));
        JsonNode content = new AppSpecDraftFactory(json, new RequirementAnalyzer()).build(requirement, answers);
        return new AppSpec(UUID.randomUUID(), projectId, requirement.id(), 1, "confirmed", content,
                "digest", UUID.randomUUID(), Instant.now(), null, UUID.randomUUID(), Instant.now());
    }

    @Test
    void taskGraphIsTopologicallyOrdered() {
        Map<String, List<String>> deps = new HashMap<>();
        for (var task : ArtifactSynthesizer.TASKS) deps.put(task.taskKey(), task.dependsOn());
        for (int i = 0; i < ArtifactSynthesizer.TASKS.size(); i++) {
            String key = ArtifactSynthesizer.TASKS.get(i).taskKey();
            for (String dep : deps.get(key)) {
                assertThat(deps).containsKey(dep);
                assertThat(ArtifactSynthesizer.TASKS.stream().map(ArtifactSynthesizer.TaskDef::taskKey).toList().indexOf(dep))
                        .isLessThan(i);
            }
        }
        assertThat(deps.get("form")).contains("rule", "permission");
        assertThat(deps.get("process")).contains("form", "rule");
        assertThat(deps.get("view_todo")).contains("form", "permission");
    }

    @Test
    void formRuleProcessAndPermissionsCarryProvenance() {
        AppSpec spec = confirmedSpec();
        JsonNode form = synthesizer.synthesize("form", spec);
        JsonNode rule = synthesizer.synthesize("rule", spec);
        JsonNode process = synthesizer.synthesize("process", spec);
        JsonNode permissions = synthesizer.synthesize("permission", spec);
        JsonNode viewTodo = synthesizer.synthesize("view_todo", spec);

        assertThat(form.path("kind").asText()).isEqualTo("FormDef");
        assertThat(form.path("appSpecRef").asText()).startsWith("appspec.");
        assertThat(form.path("spec").path("layout").path("sections").get(0).path("fieldIds").size())
                .isEqualTo(form.path("spec").path("fields").size());
        assertThat(form.path("provenance").path("requirementRefs").get(0).asText()).isEqualTo("REQ-001");
        assertThat(form.path("spec").path("fields").get(0).path("provenance").has("requirementRefs")).isTrue();

        assertThat(rule.path("spec").path("hitPolicy").asText()).isEqualTo("unique");
        assertThat(rule.path("spec").path("rows")).hasSize(2);
        assertThat(rule.toString()).contains("50000.00");

        assertThat(process.path("spec").path("nodes").size()).isGreaterThanOrEqualTo(5);
        assertThat(new ProcessGraphValidator().validate(process).valid()).isTrue();
        assertThat(process.path("spec").path("timers").get(0).path("duration").asText()).isEqualTo("PT24H");

        assertThat(permissions.path("spec").path("roles").toString()).doesNotContain("platform_admin");
        assertThat(permissions.path("spec").path("grants").size()).isGreaterThan(0);
        assertThat(permissions.toString()).contains("fieldRules", "provenance");
        assertThat(viewTodo.path("spec").path("title").asText()).isEqualTo("待我审批");
        assertThat(viewTodo.path("spec").path("columns").get(0).path("provenance").has("requirementRefs")).isTrue();
    }

    @Test
    void formUsesPromptFieldsTitleAndEntitySuffix() {
        Requirement requirement = new Requirement(UUID.randomUUID(), projectId,
                "做一个供应商信息管理，包含供应商编号、供应商名称和联系电话", List.of(), "draft", null, Instant.now());
        JsonNode content = new AppSpecDraftFactory(json, new RequirementAnalyzer()).build(requirement, List.of());
        AppSpec spec = new AppSpec(UUID.randomUUID(), projectId, requirement.id(), 1, "confirmed", content,
                "digest", UUID.randomUUID(), Instant.now(), null, UUID.randomUUID(), Instant.now());

        JsonNode form = synthesizer.synthesize("form", spec);
        JsonNode rule = synthesizer.synthesize("rule", spec);
        JsonNode process = synthesizer.synthesize("process", spec);
        JsonNode permissions = synthesizer.synthesize("permission", spec);
        JsonNode view = synthesizer.synthesize("view_my", spec);

        assertThat(synthesizer.artifactKey("form", spec)).isEqualTo("form.supplier");
        assertThat(form.path("spec").path("title").asText()).isEqualTo("供应商信息表");
        assertThat(form.path("spec").path("dataEntity").asText()).isEqualTo("entity.supplier");
        List<String> keys = new ArrayList<>();
        for (JsonNode field : form.path("spec").path("fields")) keys.add(field.path("key").asText());
        assertThat(keys).containsExactly("supplierCode", "supplierName", "contactPhone");
        assertThat(new FormDesignValidator().validate(form).valid()).isTrue();
        assertThat(new RuleDesignValidator().validate(rule).valid()).isTrue();
        assertThat(rule.path("spec").path("inputs").get(0).path("label").asText()).isEqualTo("供应商编号");
        assertThat(new ProcessGraphValidator().validate(process).valid()).isTrue();
        assertThat(process.path("spec").path("nodes").toString()).doesNotContain("审批人审批");
        assertThat(permissions.path("spec").path("grants").get(0).path("fieldRules").toString())
                .contains("field.supplierCode", "field.supplierName", "field.contactPhone");
        assertThat(view.path("spec").path("columns").size()).isEqualTo(3);
    }
}
