package com.loomai.control.change;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SemanticDiffEngineTest {
    private final ObjectMapper json = new ObjectMapper();
    private final SemanticDiffEngine engine = new SemanticDiffEngine();

    private String form(String label, String extra) throws Exception {
        return "{\"apiVersion\":\"loom.dev/v1\",\"kind\":\"FormDef\",\"spec\":{\"title\":\"申請\",\"fields\":[" +
                "{\"id\":\"field.amount\",\"key\":\"amount\",\"label\":\"" + label + "\",\"type\":\"currency\"}" +
                (extra.isEmpty() ? "" : "," + extra) + "]}}";
    }

    @Test
    void renameKeepsIdentityAsModifiedNotAddRemove() throws Exception {
        var before = json.readTree(form("金额", ""));
        var after = json.readTree(form("付款金额", "{\"id\":\"field.reason\",\"key\":\"reason\",\"label\":\"说明\",\"type\":\"text\"}"));
        var diff = engine.diff("form", before, after);
        assertThat(diff.changes()).anySatisfy(c -> {
            assertThat(c.entityId()).isEqualTo("field.amount");
            assertThat(c.changeType()).isEqualTo("modified");
            assertThat(c.changedFields()).containsExactly("label");
        });
        assertThat(diff.changes()).anySatisfy(c -> {
            assertThat(c.entityId()).isEqualTo("field.reason");
            assertThat(c.changeType()).isEqualTo("added");
        });
        assertThat(diff.changes()).noneMatch(c -> "removed".equals(c.changeType()));
    }
}
