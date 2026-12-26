package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PermissionEvaluatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final PermissionEvaluator evaluator = new PermissionEvaluator(new ConditionEvaluator(json), json);

    private String policy() {
        return """
                {"spec":{"roles":[{"id":"role.specialist","name":"采购专员"}],"grants":[
                  {"id":"g.owner","roleId":"role.specialist","resource":{"kind":"entity","id":"entity.claim"},
                   "actions":["read","submit"],
                   "fieldRules":[{"fieldRef":"field.amount","access":"read","mask":"none"},
                                 {"fieldRef":"field.bank","access":"none"}],
                   "rowFilter":{"op":"eq","left":{"var":"record.submitter"},"right":{"var":"actor.id"}}},
                  {"id":"g.finance","roleId":"role.specialist","resource":{"kind":"entity","id":"entity.claim"},
                   "actions":["read"],"fieldRules":[{"fieldRef":"field.amount","access":"write"}],
                   "rowFilter":{"op":"eq","left":{"var":"record.submitter"},"right":{"var":"actor.id"}}}
                ]}}""";
    }

    @Test
    void ownerGrantPassesRowFilterAndMergesFieldRulesMostRestrictively() throws Exception {
        var result = evaluator.evaluate(json.readTree(policy()), new PermissionCheckRequest(
                "read", "entity", "entity.claim", List.of("role.specialist"), "user.1", "dept.1",
                Map.of("submitter", "user.1")));
        assertThat(result.allowed()).isTrue();
        assertThat(result.matchedGrantIds()).contains("g.owner");
        assertThat(result.fieldAccess().get("field.amount")).isEqualTo("write");
        assertThat(result.fieldAccess().get("field.bank")).isEqualTo("none");
    }

    @Test
    void foreignRecordFailsRowFilterAndRoleWithoutGrantIsDenied() throws Exception {
        var foreign = evaluator.evaluate(json.readTree(policy()), new PermissionCheckRequest(
                "read", "entity", "entity.claim", List.of("role.specialist"), "user.2", "dept.1",
                Map.of("submitter", "user.1")));
        assertThat(foreign.allowed()).isFalse();
        assertThat(foreign.fieldAccess()).isEmpty();
        var nobody = evaluator.evaluate(json.readTree(policy()), new PermissionCheckRequest(
                "read", "entity", "entity.claim", List.of("role.unknown"), "user.1", "dept.1",
                Map.of("submitter", "user.1")));
        assertThat(nobody.allowed()).isFalse();
    }
}
