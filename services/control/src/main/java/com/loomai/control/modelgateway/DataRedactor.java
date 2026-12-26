package com.loomai.control.modelgateway;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Deterministic pre-model redaction. No original sensitive value leaves this class. */
public final class DataRedactor {
    public record Result(String text, List<String> appliedPatterns) {}

    private DataRedactor() {}

    public static Result redact(String text, ModelGatewayPolicy.RedactionPolicy policy) {
        if (text == null || policy == null || !policy.enabled()) return new Result(text, List.of());
        String mask = policy.mask() == null || policy.mask().isBlank() ? "[REDACTED]" : policy.mask();
        List<String> patterns = policy.patterns() == null ? List.of() : policy.patterns();
        String out = text;
        List<String> applied = new ArrayList<>();
        for (String pattern : patterns) {
            String next = switch (pattern) {
                case "email" -> out.replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", mask + "_EMAIL");
                case "phone" -> out.replaceAll("(?<!\\d)1[3-9]\\d{9}(?!\\d)", mask + "_PHONE");
                case "idNumber" -> out.replaceAll("(?<!\\d)\\d{17}[\\dXx](?!\\d)", mask + "_ID");
                case "bankCard" -> out.replaceAll("(?<!\\d)\\d{16,19}(?!\\d)", mask + "_BANK_CARD");
                case "secret" -> out.replaceAll("(?i)(password|passwd|token|secret)\\s*[:=]\\s*\\S+", "$1=" + mask);
                default -> out;
            };
            if (!next.equals(out)) applied.add(pattern);
            out = next;
        }
        return new Result(out, applied);
    }
}
