package com.loomai.control.modelgateway;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DataRedactorTest {
    @Test
    void masksCommonSensitivePatternsBeforeModelRouting() {
        String input = "联系amy@example.com 或 13800138000，身份证11010519491231002X，卡号6222021234567890123";
        var policy = new ModelGatewayPolicy.RedactionPolicy(true, "[REDACTED]", java.util.List.of("email", "phone", "idNumber", "bankCard"));
        var result = DataRedactor.redact(input, policy);
        assertThat(result.text()).doesNotContain("amy@example.com", "13800138000", "11010519491231002X", "6222021234567890123");
        assertThat(result.text()).contains("[REDACTED]_EMAIL", "[REDACTED]_PHONE");
        assertThat(result.appliedPatterns()).contains("email", "phone", "idNumber", "bankCard");
    }

    @Test
    void disabledRedactionIsANoOp() {
        var result = DataRedactor.redact("amy@example.com", new ModelGatewayPolicy.RedactionPolicy(false, "X", java.util.List.of("email")));
        assertThat(result.text()).isEqualTo("amy@example.com");
        assertThat(result.appliedPatterns()).isEmpty();
    }
}
