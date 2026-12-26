package com.loomai.control.requirement;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequirementAnalyzerTest {
    private final RequirementAnalyzer analyzer = new RequirementAnalyzer();
    private final String text = "采购付款需要在线申请与分级审批。金额超过五万元需总经理审批，部门经理先审。";

    @Test
    void recognizesGoalRolesFormsAndProcess() {
        assertThat(analyzer.goal(text)).startsWith("采购付款需要在线申请与分级审批");
        assertThat(analyzer.roles(text)).contains("申请人", "采购专员", "部门经理", "总经理");
        assertThat(analyzer.forms(text)).containsExactly("采购付款申请");
        assertThat(analyzer.processes(text)).containsExactly("提交 → 条件审批");
    }

    @Test
    void clarificationRoundIsAtMostThreeSortedByImpact() {
        var candidates = analyzer.candidates("采购付款需要在线申请与审批");
        assertThat(candidates).hasSize(3);
        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::code)
                .containsExactly("approval_chain", "approval_threshold", "attachment_required");
        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::impactScore)
                .containsExactly(90, 80, 60);
        assertThat(candidates).allSatisfy(c -> assertThat(c.options()).contains("不确定，按假设处理"));
    }

    @Test
    void clarificationQuestionsFollowSupplierPromptContent() {
        var candidates = analyzer.candidates("做一个供应商信息管理，包含供应商编号、供应商名称、联系电话和备注");

        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::code)
                .containsExactly("approval_required", "number_rule", "required_fields");
        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::impactScore)
                .containsExactly(90, 80, 70);
        assertThat(candidates.get(0).question()).contains("供应商信息").contains("审批");
        assertThat(candidates.get(1).question()).contains("供应商编号").contains("自动生成");
        assertThat(candidates.get(2).options()).anySatisfy(option ->
                assertThat(option).contains("供应商编号").contains("供应商名称").contains("联系电话").contains("备注可选"));
        assertThat(candidates).allSatisfy(c -> {
            assertThat(c.question()).doesNotContain("金额").doesNotContain("发票");
            assertThat(c.options()).contains("不确定，按假设处理");
        });
    }

    @Test
    void clarificationQuestionsFollowLeavePromptContent() {
        var candidates = analyzer.candidates("员工请假申请：请假类型、开始日期、结束日期、请假天数、请假事由");

        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::code)
                .containsExactly("approval_chain", "leave_unit", "attachment_required");
        assertThat(candidates.get(0).options()).contains("部门经理 → 总经理（按请假天数）");
        assertThat(candidates.get(1).question()).contains("半天");
        assertThat(candidates.get(2).question()).contains("请假").contains("证明附件");
        assertThat(candidates).noneSatisfy(c -> assertThat(c.question()).contains("金额达到多少"));
    }

    @Test
    void clarificationSkipsAnswersAlreadyStatedInPrompt() {
        var candidates = analyzer.candidates("采购付款需要在线申请与分级审批。金额超过五万元需总经理审批，部门经理先审。");

        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::code)
                .containsExactly("approval_fallback", "threshold_boundary", "attachment_required");
        assertThat(candidates.get(0).question()).contains("驳回");
        assertThat(candidates.get(1).question()).contains("阈值");
        assertThat(candidates.get(1).options()).contains("达到阈值即需上级审批（含等于）");
    }

    @Test
    void clarificationQuestionsForGenericPromptStayGeneric() {
        var candidates = analyzer.candidates("做一个简单的信息登记入口");

        assertThat(candidates).extracting(RequirementAnalyzer.Candidate::code)
                .containsExactly("form_fields", "approval_required", "permission_scope");
        assertThat(candidates).allSatisfy(c -> assertThat(c.options()).contains("不确定，按假设处理"));
    }

    @Test
    void unknownDomainFallsBackToGenericApplicantAndApprover() {
        assertThat(analyzer.roles("做一个简单的信息登记入口")).containsExactly("申请人", "审批人");
        assertThat(analyzer.forms("做一个简单的信息登记入口")).containsExactly("申请表单");
        assertThat(analyzer.rules("做一个简单的信息登记入口")).containsExactly("具体规则需在澄清后确认");
        assertThat(analyzer.entitySlug("做一个简单的信息登记入口")).isEqualTo("application");
    }

    @Test
    void extractsFormTitleFieldsAndSlugFromSupplierPrompt() {
        String prompt = "做一个供应商信息管理表单，包含供应商编号、供应商名称、联系人和联系电话";

        assertThat(analyzer.forms(prompt)).containsExactly("供应商信息表");
        assertThat(analyzer.entitySlug(prompt)).isEqualTo("supplier");
        var fields = analyzer.fields(prompt);
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::label)
                .containsExactly("供应商编号", "供应商名称", "联系人", "联系电话");
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::key)
                .containsExactly("supplierCode", "supplierName", "contact", "contactPhone");
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::type)
                .containsExactly("text", "text", "text", "text");
    }

    @Test
    void extractsNumberAndNameFieldsFromShortPrompt() {
        String prompt = "创建商品管理，包含编号和名称";

        assertThat(analyzer.forms(prompt)).containsExactly("商品信息表");
        assertThat(analyzer.entitySlug(prompt)).isEqualTo("product");
        var fields = analyzer.fields(prompt);
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::label)
                .containsExactly("编号", "名称");
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::key)
                .containsExactly("code", "name");
    }

    @Test
    void recognizesTypedFieldsFromLeavePrompt() {
        String prompt = "员工请假申请：请假类型、开始日期、结束日期、请假天数、请假事由";

        assertThat(analyzer.forms(prompt)).containsExactly("请假申请");
        assertThat(analyzer.entitySlug(prompt)).isEqualTo("leave");
        var fields = analyzer.fields(prompt);
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::key)
                .containsExactly("leaveType", "startDate", "endDate", "leaveDays", "reason");
        assertThat(fields).extracting(RequirementAnalyzer.FieldCandidate::type)
                .containsExactly("text", "date", "date", "number", "textarea");
    }

    @Test
    void scopeFollowsPromptDomainInsteadOfHardcodedErpPayment() {
        String supplier = "做一个供应商信息管理，包含供应商编号、供应商名称、联系电话和备注";
        assertThat(analyzer.scopeIn(supplier))
                .anySatisfy(item -> assertThat(item).contains("供应商信息登记与维护").contains("供应商编号"));
        assertThat(analyzer.scopeOut(supplier))
                .contains("外部系统的自动同步或写回", "未确认的自由脚本与自定义组件")
                .noneSatisfy(item -> assertThat(item).contains("ERP 自动付款"));

        String leave = "员工请假申请：请假类型、开始日期、结束日期、请假天数、请假事由";
        assertThat(analyzer.scopeIn(leave)).contains("请假申请与提交", "请假记录查询");
        assertThat(analyzer.scopeOut(leave))
                .contains("考勤系统自动销假与外部同步")
                .noneSatisfy(item -> assertThat(item).contains("ERP"));

        String payment = "采购付款需要在线申请与审批";
        assertThat(analyzer.scopeOut(payment)).contains("ERP 自动付款或外部写回");
    }

    @Test
    void scopeOutKeepsExplicitExclusionsFromThePrompt() {
        String prompt = "供应商管理，包含编号和名称，不包含财务结算和外部同步";

        assertThat(analyzer.scopeOut(prompt))
                .containsExactly("财务结算", "外部同步", "未确认的自由脚本与自定义组件");
        assertThat(analyzer.scopeIn(prompt))
                .anySatisfy(item -> assertThat(item).contains("供应商信息登记与维护").contains("编号").contains("名称"));
    }
}
