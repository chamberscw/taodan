package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProcessGraphValidatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ProcessGraphValidator validator = new ProcessGraphValidator();

    private JsonNode read(String text) throws Exception { return json.readTree(text); }

    private String validProcess() {
        return """
                {"spec":{"processKey":"expense.purchase","nodes":[
                  {"id":"start","type":"startEvent"},
                  {"id":"manager","type":"userTask","assignment":{"kind":"role","roleId":"role.manager"}},
                  {"id":"gate","type":"exclusiveGateway","defaultFlow":"no_gm"},
                  {"id":"gm","type":"userTask","assignment":{"kind":"role","roleId":"role.gm"}},
                  {"id":"end","type":"endEvent"}],
                 "flows":[
                  {"id":"f1","from":"start","to":"manager"},
                  {"id":"f2","from":"manager","to":"gate"},
                  {"id":"f3","from":"gate","to":"gm","condition":{"op":"gte","left":{"var":"form.amount"},"right":{"lit":"50000.00"}}},
                  {"id":"no_gm","from":"gate","to":"end"},
                  {"id":"f5","from":"gm","to":"end"}],
                 "timers":[{"id":"sla.manager","attachedTo":"manager","duration":"PT24H"}]}}""";
    }

    @Test
    void validGraphPassesWithTimerAndDefaultBranch() throws Exception {
        var result = validator.validate(read(validProcess()));
        assertThat(result.valid()).as("findings: %s", result.findings()).isTrue();
    }

    @Test
    void unreachableNodesAndMissingConditionAreFindings() throws Exception {
        var broken = read(validProcess());
        ((com.fasterxml.jackson.databind.node.ObjectNode) broken.get("spec").get("flows").get(2)).remove("condition");
        var result = validator.validate(broken);
        assertThat(result.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("GATEWAY_BRANCH_CONDITION_MISSING");
    }

    @Test
    void missingDefaultAndUnknownTimerTargetAreFindings() throws Exception {
        var broken = read(validProcess());
        ((com.fasterxml.jackson.databind.node.ObjectNode) broken.get("spec").get("nodes").get(2)).remove("defaultFlow");
        ((com.fasterxml.jackson.databind.node.ObjectNode) broken.get("spec").get("timers").get(0)).put("attachedTo", "start");
        var result = validator.validate(broken);
        assertThat(result.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("GATEWAY_DEFAULT_MISSING", "TIMER_NOT_ON_USERTASK");
    }

    private String countersignProcess(String modeJson, String extraFields) {
        return """
                {"spec":{"processKey":"expense.purchase","nodes":[
                  {"id":"start","type":"startEvent"},
                  {"id":"manager","type":"userTask","assignment":{"kind":"role","roleId":"role.manager"}%s%s},
                  {"id":"end","type":"endEvent"}],
                 "flows":[
                  {"id":"f1","from":"start","to":"manager"},
                  {"id":"f2","from":"manager","to":"end"}]}}""".formatted(modeJson, extraFields);
    }

    @Test
    void countersignModesOnRoleAssignmentPassValidation() throws Exception {
        assertThat(validator.validate(read(countersignProcess(",\"approvalMode\":\"all\"", ""))).valid()).isTrue();
        assertThat(validator.validate(read(countersignProcess(",\"approvalMode\":\"any\"", ""))).valid()).isTrue();
        assertThat(validator.validate(read(countersignProcess(",\"approvalMode\":\"ratio\",\"requiredApprovals\":2", ""))).valid()).isTrue();
        assertThat(validator.validate(read(countersignProcess(",\"approvalMode\":\"single\"", ""))).valid()).isTrue();
    }

    @Test
    void invalidApprovalModeAndRatioAreFindings() throws Exception {
        var badMode = validator.validate(read(countersignProcess(",\"approvalMode\":\"majority\"", "")));
        assertThat(badMode.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("TASK_APPROVAL_MODE_INVALID");

        var missingRatio = validator.validate(read(countersignProcess(",\"approvalMode\":\"ratio\"", "")));
        assertThat(missingRatio.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("TASK_APPROVAL_RATIO_INVALID");

        var zeroRatio = validator.validate(read(countersignProcess(",\"approvalMode\":\"ratio\",\"requiredApprovals\":0", "")));
        assertThat(zeroRatio.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("TASK_APPROVAL_RATIO_INVALID");
    }

    @Test
    void multiApprovalModesRequireRoleAssignment() throws Exception {
        String initiator = """
                {"spec":{"processKey":"expense.purchase","nodes":[
                  {"id":"start","type":"startEvent"},
                  {"id":"manager","type":"userTask","approvalMode":"all","assignment":{"kind":"initiator"}},
                  {"id":"end","type":"endEvent"}],
                 "flows":[{"id":"f1","from":"start","to":"manager"},{"id":"f2","from":"manager","to":"end"}]}}""";
        var initiatorResult = validator.validate(read(initiator));
        assertThat(initiatorResult.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE");

        String user = """
                {"spec":{"processKey":"expense.purchase","nodes":[
                  {"id":"start","type":"startEvent"},
                  {"id":"manager","type":"userTask","approvalMode":"any","assignment":{"kind":"user","userId":"019b0000-0000-7000-8000-000000000003"}},
                  {"id":"end","type":"endEvent"}],
                 "flows":[{"id":"f1","from":"start","to":"manager"},{"id":"f2","from":"manager","to":"end"}]}}""";
        var userResult = validator.validate(read(user));
        assertThat(userResult.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE");
    }
}
