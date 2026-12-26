package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RuleSetEvaluatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final RuleSetEvaluator evaluator = new RuleSetEvaluator(json, new ConditionEvaluator(json));

    private String doc(String policy) {
        return """
                {"spec":{"name":"threshold","hitPolicy":"%s",
                 "rows":[
                  {"id":"r1","conditions":[{"input":"amount","op":"gte","value":"50000.00"}],"outcomes":{"requiresGm":true}},
                  {"id":"r2","conditions":[{"input":"amount","op":"lt","value":"50000.00"}],"outcomes":{"requiresGm":false}}
                 ]}}""".formatted(policy);
    }

    @Test
    void uniqueMatchesExactlyOneRow() throws Exception {
        var result = evaluator.evaluate(json.readTree(doc("unique")), Map.of("amount", "50000.00"));
        assertThat(result.matchedRowIds()).containsExactly("r1");
        assertThat(result.outcomes()).containsExactly(Map.of("requiresGm", true));
        assertThat(result.conflict()).isFalse();
    }

    @Test
    void firstUsesArrayOrderAndCollectReturnsAll() throws Exception {
        var first = evaluator.evaluate(json.readTree(doc("first")), Map.of("amount", "100.00"));
        assertThat(first.matchedRowIds()).containsExactly("r2");

        var collect = evaluator.evaluate(json.readTree("""
                {"spec":{"hitPolicy":"collect","rows":[
                  {"id":"any","conditions":[],"outcomes":{"tag":"always"}},
                  {"id":"small","conditions":[{"input":"amount","op":"lt","value":"50000"}],"outcomes":{"tag":"small"}}
                 ]}}"""), Map.of("amount", "100.00"));
        assertThat(collect.matchedRowIds()).containsExactly("any", "small");
        assertThat(collect.outcomes()).hasSize(2);
    }

    @Test
    void uniqueOverlapIsReportedAsConflict() throws Exception {
        var result = evaluator.evaluate(json.readTree("""
                {"spec":{"hitPolicy":"unique","rows":[
                  {"id":"a","conditions":[],"outcomes":{"x":1}},
                  {"id":"b","conditions":[{"input":"k","op":"eq","value":"v"}],"outcomes":{"x":2}}
                 ]}}"""), Map.of("k", "v"));
        assertThat(result.conflict()).isTrue();
        assertThat(result.matchedRowIds()).containsExactly("a", "b");
    }

    @Test
    void acceptsNumericInputsWithStringThresholdsAndCommaSeparatedInValues() throws Exception {
        var docNode = json.readTree(doc("unique"));
        var result = evaluator.evaluate(docNode, Map.of("amount", 60000));
        assertThat(result.matchedRowIds()).containsExactly("r1");
        assertThat(result.conflict()).isFalse();

        String inDoc = """
                {"spec":{"name":"types","hitPolicy":"unique","rows":[
                  {"id":"in.hit","conditions":[{"input":"leaveType","op":"in","value":"事假, 病假"}],"outcomes":{"requiresGm":true}},
                  {"id":"in.other","conditions":[{"input":"leaveType","op":"eq","value":"事假"}],"outcomes":{"requiresGm":false}}
                ]}}""";
        var conflict = evaluator.evaluate(json.readTree(inDoc), Map.of("leaveType", "事假"));
        assertThat(conflict.conflict()).isTrue();
        assertThat(conflict.matchedRowIds()).containsExactlyInAnyOrder("in.hit", "in.other");
        var single = evaluator.evaluate(json.readTree(inDoc), Map.of("leaveType", "病假"));
        assertThat(single.matchedRowIds()).containsExactly("in.hit");
        assertThat(single.outcomes()).containsExactly(Map.of("requiresGm", true));
    }

    @Test
    void omittedInputsNormalizedByCallerAsNullSurviveNonNullMapperInclusion() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper nonNullMapper = new com.fasterxml.jackson.databind.ObjectMapper();
        nonNullMapper.setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL);
        var ev = new RuleSetEvaluator(nonNullMapper, new ConditionEvaluator(nonNullMapper));
        String spec = """
                {"spec":{"name":"t","hitPolicy":"unique","rows":[
                  {"id":"filled","conditions":[{"input":"leaveType","op":"eq","value":"事假"}],"outcomes":{"requiresGm":true}},
                  {"id":"empty","conditions":[{"input":"leaveType","op":"isNull"}],"outcomes":{"requiresGm":false}}
                ]}}""";
        java.util.Map<String, Object> inputs = new java.util.LinkedHashMap<>();
        inputs.put("leaveType", null);
        var r = ev.evaluate(nonNullMapper.readTree(spec), inputs);
        assertThat(r.matchedRowIds()).containsExactly("empty");
    }
}
