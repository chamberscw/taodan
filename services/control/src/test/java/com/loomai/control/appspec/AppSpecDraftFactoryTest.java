package com.loomai.control.appspec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.requirement.Clarification;
import com.loomai.control.requirement.Requirement;
import com.loomai.control.requirement.RequirementAnalyzer;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AppSpecDraftFactoryTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AppSpecDraftFactory factory = new AppSpecDraftFactory(json, new RequirementAnalyzer());
    private final Requirement requirement = new Requirement(UUID.randomUUID(), UUID.randomUUID(),
            "采购付款需要在线申请与分级审批。", List.of(), "clarifying", null, Instant.now());

    private static List<String> values(JsonNode array, String field) {
        List<String> values = new ArrayList<>();
        for (JsonNode node : array) values.add(node.path(field).asText());
        return values;
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode node : array) values.add(node.asText());
        return values;
    }

    private Clarification clarification(String code, String status, String answer,
                                         String assumption) {
        return new Clarification(UUID.randomUUID(), requirement.id(), code, "Q?" + code, 90,
                List.of("A", "B"), "reason", 1, status, answer, assumption,
                UUID.randomUUID(), Instant.now(), Instant.now());
    }

    @Test
    void buildsStructuredDraftFromAnswersAndAssumptions() {
        JsonNode content = factory.build(requirement, List.of(
                clarification("approval_chain", "answered", "部门经理 → 总经理（按金额）", null),
                clarification("approval_threshold", "answered", "50,000.00", null),
                clarification("attachment_required", "accepted", "不确定，按假设处理", "发票附件必须上传")));
        JsonNode spec = content.path("spec");

        assertThat(content.path("kind").asText()).isEqualTo("AppSpec");
        assertThat(spec.path("outcome").path("goal").asText()).isNotBlank();
        assertThat(spec.path("scope").path("in").toString()).contains("在线申请与提交");
        assertThat(spec.path("scope").path("out").toString()).contains("ERP 自动付款或外部写回");
        assertThat(spec.path("actors").toString()).contains("总经理");
        assertThat(spec.path("data").path("entities").get(0).path("fields").toString())
                .contains("field.amount", "field.attachment");
        assertThat(spec.path("process").get(0).path("summary").asText()).contains("50,000.00");
        assertThat(spec.path("assumptions")).hasSize(1);
        assertThat(spec.path("assumptions").get(0).path("status").asText()).isEqualTo("accepted");
        assertThat(spec.path("assumptions").get(0).path("question").asText()).contains("attachment_required");
        assertThat(spec.path("clarifications")).hasSize(3);
        assertThat(spec.path("clarifications").get(0).path("question").asText()).contains("approval_chain");
        assertThat(spec.path("clarifications").get(0).path("status").asText()).isEqualTo("answered");
        assertThat(spec.path("clarifications").get(0).path("answer").asText()).isEqualTo("部门经理 → 总经理（按金额）");
        assertThat(spec.path("clarifications").get(2).path("status").asText()).isEqualTo("accepted");
        assertThat(spec.path("clarifications").get(2).path("blocking").asBoolean()).isFalse();
        assertThat(spec.path("openIssues")).isEmpty();
        assertThat(spec.path("acceptance")).isNotEmpty();
        assertThat(spec.path("requirementId").asText()).isEqualTo(requirement.id().toString());
    }

    @Test
    void answeredClarificationKeepsQuestionAndAnswerEvenWithoutAssumptionEntry() {
        Clarification chain = clarification("approval_chain", "answered", "仅部门经理审批", null);

        JsonNode spec = factory.build(requirement, List.of(chain)).path("spec");

        assertThat(spec.path("assumptions")).isEmpty();
        assertThat(spec.path("clarifications")).hasSize(1);
        JsonNode entry = spec.path("clarifications").get(0);
        assertThat(entry.path("code").asText()).isEqualTo("approval_chain");
        assertThat(entry.path("question").asText()).contains("approval_chain");
        assertThat(entry.path("answer").asText()).isEqualTo("仅部门经理审批");
        assertThat(entry.path("options").toString()).contains("\"A\"", "\"B\"");
        assertThat(entry.path("blocking").asBoolean()).isFalse();
    }

    @Test
    void unresolvedQuestionsBecomeBlockingOpenIssues() {
        JsonNode content = factory.build(requirement, List.of(
                clarification("approval_chain", "open", null, null),
                clarification("approval_threshold", "open", null, null)));
        JsonNode spec = content.path("spec");
        assertThat(spec.path("openIssues")).hasSize(2);
        assertThat(spec.path("openIssues").get(0).path("blocking").asBoolean()).isTrue();
        assertThat(spec.path("openIssues").get(0).path("question").asText()).contains("approval_chain");
        assertThat(spec.path("assumptions")).isEmpty();
        assertThat(spec.path("clarifications")).hasSize(2);
        assertThat(spec.path("clarifications").get(0).path("status").asText()).isEqualTo("open");
        assertThat(spec.path("clarifications").get(0).path("blocking").asBoolean()).isTrue();
        assertThat(spec.path("clarifications").get(0).path("question").asText()).contains("approval_chain");
    }

    @Test
    void answeredDomainClarificationsAreKeptAsDecisionsInAppSpec() {
        Requirement supplier = new Requirement(UUID.randomUUID(), UUID.randomUUID(),
                "做一个供应商信息管理，包含供应商编号、供应商名称和联系电话", List.of(), "draft", null, Instant.now());
        Clarification numberRule = new Clarification(UUID.randomUUID(), supplier.id(), "number_rule",
                "供应商编号是否需要系统自动生成？", 80, List.of("系统自动生成流水号", "不确定，按假设处理"),
                "编号规则", 1, "answered", "系统自动生成流水号", null, UUID.randomUUID(), Instant.now(), Instant.now());

        JsonNode spec = factory.build(supplier, List.of(numberRule)).path("spec");

        assertThat(spec.path("assumptions")).hasSize(1);
        assertThat(spec.path("assumptions").get(0).path("text").asText()).isEqualTo("系统自动生成流水号");
        assertThat(spec.path("assumptions").get(0).path("status").asText()).isEqualTo("accepted");
        assertThat(spec.path("assumptions").get(0).path("decision").asText()).isEqualTo("answered");
    }

    @Test
    void promptFieldsDriveEntityNameSlugAndPermissionRefs() {
        Requirement supplier = new Requirement(UUID.randomUUID(), UUID.randomUUID(),
                "做一个供应商信息管理，包含供应商编号、供应商名称和联系电话", List.of(), "draft", null, Instant.now());

        JsonNode spec = factory.build(supplier, List.of()).path("spec");
        JsonNode entity = spec.path("data").path("entities").get(0);

        assertThat(entity.path("id").asText()).isEqualTo("entity.supplier");
        assertThat(entity.path("name").asText()).isEqualTo("供应商信息表");
        assertThat(spec.path("scope").path("in").toString())
                .contains("供应商信息登记与维护", "供应商编号", "供应商名称");
        assertThat(spec.path("scope").path("out").toString())
                .contains("外部系统的自动同步或写回", "未确认的自由脚本与自定义组件")
                .doesNotContain("ERP 自动付款");
        assertThat(values(entity.path("fields"), "id"))
                .containsExactly("field.supplierCode", "field.supplierName", "field.contactPhone");
        assertThat(values(entity.path("fields"), "label"))
                .containsExactly("供应商编号", "供应商名称", "联系电话");
        assertThat(texts(spec.path("permissions").get(0).path("fieldRefs")))
                .containsExactly("field.supplierCode", "field.supplierName", "field.contactPhone");
        assertThat(spec.path("permissions").get(0).path("fieldRefs").toString()).doesNotContain("field.amount");
    }
}
