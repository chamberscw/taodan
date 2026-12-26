package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RuleDesignValidatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final RuleDesignValidator validator = new RuleDesignValidator();

    private ObjectNode seedRule() throws Exception {
        return (ObjectNode) json.readTree(Files.readString(Path.of("../..", "contracts", "fixtures", "v0.1", "ruleset.json")));
    }

    @Test
    void seedRuleIsValid() throws Exception {
        assertThat(validator.validate(seedRule()).valid()).isTrue();
    }

    @Test
    void duplicateInputColumnAndDuplicateRowAreFinding() throws Exception {
        var doc = seedRule();
        ((ObjectNode) doc.path("spec").path("inputs").get(0)).put("key", "amount");
        ((com.fasterxml.jackson.databind.node.ArrayNode) doc.path("spec").path("inputs")).add(
                ((ObjectNode) doc.path("spec").path("inputs").get(0)).deepCopy().put("key", "amount"));
        var result = validator.validate(doc);
        assertThat(result.findings()).extracting(RuleDesignValidator.Finding::code)
                .contains("RULE_INPUT_KEY_DUPLICATE");
    }

    @Test
    void emptyConditionsAndContradictoryBoundsAreFlagged() throws Exception {
        var doc = seedRule();
        ((com.fasterxml.jackson.databind.node.ArrayNode) doc.path("spec").path("rows").get(0).path("conditions"))
                .addObject().put("input", "amount").put("op", "lt").put("value", "10000");
        var result = validator.validate(doc);
        assertThat(result.findings()).extracting(RuleDesignValidator.Finding::code)
                .contains("RULE_ROW_UNREACHABLE");
        var empty = seedRule();
        empty.withArray("/spec/rows/0/conditions").removeAll();
        assertThat(validator.validate(empty).findings()).extracting(RuleDesignValidator.Finding::code)
                .contains("RULE_ROW_CONDITION_EMPTY");
    }
}
