package com.loomai.control.modelgateway;

import java.util.List;
import java.util.Set;

/** Tenant-level model routing policy. Credentials/secret values are never part of this payload. */
public record ModelGatewayPolicy(
        String policyVersion,
        List<Provider> providers,
        List<Route> routes,
        RedactionPolicy redaction
) {
    public record Provider(String id, String label, String kind, String endpoint,
                           Set<String> allowedDataClasses, boolean enabled, int timeoutMs, int maxAttempts) {}
    public record Route(String purpose, List<String> providerIds) {}
    public record RedactionPolicy(boolean enabled, String mask, List<String> patterns) {}
}
