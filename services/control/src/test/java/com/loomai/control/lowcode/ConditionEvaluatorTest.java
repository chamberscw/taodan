package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConditionEvaluatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ConditionEvaluator evaluator = new ConditionEvaluator(json);

    private JsonNode read(String text) throws Exception { return json.readTree(text); }

    @Test
    void evaluatesBooleanCompositionAndAbsentAsNull() throws Exception {
        var ctx = read("{\"form\":{\"amount\":\"48000.00\",\"missing\":null},\"actor\":{\"roleIds\":[\"role.a\"]}}");
        assertThat(evaluator.test(read("""
                {"op":"and","args":[
                  {"op":"notNull","value":{"var":"form.amount"}},
                  {"op":"lt","left":{"var":"form.amount"},"right":{"lit":"50000.00"}}
                ]}"""), ctx)).isTrue();
        assertThat(evaluator.test(read("""
                {"op":"isNull","value":{"var":"form.missing"}}"""), ctx)).isTrue();
        assertThat(evaluator.test(read("""
                {"op":"not","arg":{"op":"isNull","value":{"var":"form.amount"}}}"""), ctx)).isTrue();
        assertThatThrownBy(() -> evaluator.test(read("""
                {"op":"isNull","value":{"var":"form.never_declared"}}"""), ctx))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void numericStringsUseDecimalOrderAndInUsesEquality() throws Exception {
        var ctx = read("{\"form\":{\"amount\":\"9000.00\"}}");
        assertThat(evaluator.test(read("""
                {"op":"lt","left":{"var":"form.amount"},"right":{"lit":"50000.00"}}"""), ctx)).isTrue();
        assertThat(evaluator.test(read("""
                {"op":"in","left":{"var":"form.amount"},"values":["9000", "10000.00"]}"""), ctx)).isTrue();
    }

    @Test
    void mixesJsonNumbersAndNumericStringLiteralsForEqualAndOrder() throws Exception {
        var ctx = read("{\"form\":{\"amount\":60000,\"flag\":true}}");
        // Rule conditions store threshold values as strings (e.g. \"50000.00\"), while callers pass JSON numbers.
        assertThat(evaluator.test(read("{\"op\":\"gte\",\"left\":{\"var\":\"form.amount\"},\"right\":{\"lit\":\"50000.00\"}}"), ctx)).isTrue();
        assertThat(evaluator.test(read("{\"op\":\"lt\",\"left\":{\"var\":\"form.amount\"},\"right\":{\"lit\":\"50000.00\"}}"), ctx)).isFalse();
        assertThat(evaluator.test(read("{\"op\":\"lt\",\"left\":{\"lit\":\"48000\"},\"right\":{\"var\":\"form.amount\"}}"), ctx)).isTrue();
        assertThat(evaluator.test(read("{\"op\":\"eq\",\"left\":{\"var\":\"form.amount\"},\"right\":{\"lit\":\"60000\"}}"), ctx)).isTrue();
        assertThat(evaluator.test(read("{\"op\":\"eq\",\"left\":{\"var\":\"form.flag\"},\"right\":{\"lit\":\"true\"}}"), ctx)).isTrue();
        assertThat(evaluator.test(read("{\"op\":\"eq\",\"left\":{\"var\":\"form.amount\"},\"right\":{\"lit\":\"abc\"}}"), ctx)).isFalse();
        assertThatThrownBy(() -> evaluator.test(read("{\"op\":\"gt\",\"left\":{\"var\":\"form.amount\"},\"right\":{\"lit\":\"abc\"}}"), ctx))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Incompatible comparison types");
    }

    @Test
    void unknownOperatorIsRejected() throws Exception {
        assertThatThrownBy(() -> evaluator.test(read("{\"op\":\"eval\",\"left\":{\"var\":\"x\"}}"), read("{}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
