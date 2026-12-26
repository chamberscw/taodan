package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ProcessDesignValidatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ProcessDesignValidator validator = new ProcessDesignValidator(new ProcessGraphValidator());

    private String process() {
        return """
                {"spec":{"processKey":"x.approval","nodes":[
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
                 "variables":[{"key":"requiresGm","type":"boolean"}]}}""";
    }

    @Test
    void conditionVariablesMustComeFromFormFieldsOrDeclaredVariables() throws Exception {
        var valid = validator.validate(json.readTree(process()), Set.of("amount"));
        assertThat(valid.valid()).isTrue();
        var unknown = validator.validate(json.readTree(process()), Set.of("other"));
        assertThat(unknown.valid()).isFalse();
        assertThat(unknown.findings()).extracting(ProcessGraphValidator.Finding::code)
                .contains("FLOW_CONDITION_VAR_UNKNOWN");
    }

    @Test
    void declaredProcessVariableIsAllowed() throws Exception {
        var node = json.readTree(process());
        ((com.fasterxml.jackson.databind.node.ObjectNode) node.path("spec").path("flows").get(2).path("condition").path("left"))
                .put("var", "process.requiresGm");
        assertThat(validator.validate(node, Set.of("amount")).valid()).isTrue();
    }
}
