package com.loomai.control.modelgateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessDecision;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Model gateway v0: tenant routing, boundary, redaction and fallback preview (no provider SDK calls yet). */
@Service
public class ModelGatewayService {
    public record InvocationRequest(String purpose, String dataClassification, String input,
                                    List<String> unavailableProviders) {}
    public record Attempt(String providerId, String outcome) {}
    public record InvocationPreview(String policyVersion, String purpose, String dataClassification,
                                    String providerId, String providerKind, String endpoint, String maskedInput,
                                    boolean redacted, boolean fallbackUsed, boolean manualOnly, String reason,
                                    List<Attempt> attempts, String traceId) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final AccessService access;
    private final AuditTrailService audit;

    public ModelGatewayService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                               AccessService access, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.access = access; this.audit = audit;
    }

    public ModelGatewayPolicy policy() {
        Record r = db.fetchOne("select policy from control.model_gateway_policy where tenant_id = ?",
                Ids.binary(workspace.tenantId()));
        if (r == null) return defaultPolicy();
        try { return json.readValue(r.get("policy", String.class), ModelGatewayPolicy.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("Stored model gateway policy is invalid JSON", e); }
    }

    @Transactional
    public ModelGatewayPolicy updatePolicy(ModelGatewayPolicy policy) {
        AccessDecision decision = access.decide(workspace.tenantId(), workspace.actorId(), null,
                "tenant.model_gateway.manage", null);
        if (!decision.allowed()) throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
        validatePolicy(policy);
        String body = jsonString(policy);
        Record existing = db.fetchOne("select version from control.model_gateway_policy where tenant_id = ?",
                Ids.binary(workspace.tenantId()));
        if (existing == null) {
            db.execute("insert into control.model_gateway_policy (tenant_id, policy, version, updated_by, updated_at) "
                    + "values (?, ?, 1, ?, current_timestamp(6))", Ids.binary(workspace.tenantId()), body,
                    Ids.binary(workspace.actorId()));
        } else {
            db.execute("update control.model_gateway_policy set policy = ?, version = version + 1, updated_by = ?, "
                    + "updated_at = current_timestamp(6) where tenant_id = ?", body, Ids.binary(workspace.actorId()),
                    Ids.binary(workspace.tenantId()));
        }
        audit.record(null, "user", workspace.actorId().toString(), null, "model_gateway.policy.updated", "modelGatewayPolicy",
                workspace.tenantId().toString(), null, Map.of("policyVersion", String.valueOf(policy.policyVersion()),
                        "providers", policy.providers().size(), "routes", policy.routes().size()));
        return policy();
    }

    public InvocationPreview preview(InvocationRequest request) {
        ModelGatewayPolicy policy = policy();
        String purpose = request.purpose() == null ? "" : request.purpose();
        String classification = request.dataClassification() == null || request.dataClassification().isBlank()
                ? "internal" : request.dataClassification();
        String input = request.input() == null ? "" : request.input();
        DataRedactor.Result redaction = DataRedactor.redact(input, policy.redaction());
        if (request.purpose() == null || request.purpose().isBlank()) {
            return new InvocationPreview(policy.policyVersion(), purpose, classification, null, null, null,
                    redaction.text(), false, false, true, "PURPOSE_REQUIRED", List.of(), trace());
        }
        ModelGatewayPolicy.Route route = policy.routes().stream()
                .filter(r -> purpose.equals(r.purpose())).findFirst().orElse(null);
        if (route == null) return manual(policy, purpose, classification, redaction.text(), List.of(), "NO_ROUTE");
        Set<String> unavailable = new HashSet<>(request.unavailableProviders() == null ? List.of() : request.unavailableProviders());
        List<Attempt> attempts = new ArrayList<>();
        ModelGatewayPolicy.Provider selected = null;
        for (String providerId : route.providerIds()) {
            ModelGatewayPolicy.Provider provider = policy.providers().stream()
                    .filter(p -> p.id().equals(providerId)).findFirst().orElse(null);
            if (provider == null) { attempts.add(new Attempt(providerId, "NOT_CONFIGURED")); continue; }
            if (!provider.enabled()) { attempts.add(new Attempt(providerId, "DISABLED")); continue; }
            if (!provider.allowedDataClasses().contains(classification)) {
                attempts.add(new Attempt(providerId, "DATA_BOUNDARY_BLOCKED")); continue;
            }
            if (unavailable.contains(providerId)) { attempts.add(new Attempt(providerId, "UNAVAILABLE")); continue; }
            attempts.add(new Attempt(providerId, "SELECTED"));
            selected = provider;
            break;
        }
        if (selected == null) return manual(policy, purpose, classification, redaction.text(), attempts, "NO_ELIGIBLE_PROVIDER");
        boolean fallback = attempts.size() > 1;
        return new InvocationPreview(policy.policyVersion(), purpose, classification, selected.id(), selected.kind(),
                selected.endpoint(), redaction.text(), !redaction.appliedPatterns().isEmpty(), fallback, false,
                fallback ? "FALLBACK_SELECTED" : "ROUTE_SELECTED", attempts, trace());
    }

    private InvocationPreview manual(ModelGatewayPolicy policy, String purpose, String classification,
                                     String maskedInput, List<Attempt> attempts, String reason) {
        return new InvocationPreview(policy.policyVersion(), purpose, classification, null, null, null, maskedInput,
                maskedInput == null || !maskedInput.contains(policy.redaction() == null ? "\u0000" : policy.redaction().mask()),
                false, true, reason, attempts, trace());
    }

    private void validatePolicy(ModelGatewayPolicy policy) {
        if (policy == null) throw ApiException.badRequest("MODEL_POLICY_REQUIRED", "policy body is required");
        if (policy.providers() == null || policy.providers().isEmpty()) throw ApiException.unprocessable("MODEL_POLICY_NO_PROVIDERS", "providers is required", null);
        Set<String> ids = new HashSet<>();
        for (ModelGatewayPolicy.Provider p : policy.providers()) {
            if (p.id() == null || p.id().isBlank()) throw ApiException.unprocessable("MODEL_PROVIDER_INVALID", "provider id is required", null);
            if (!ids.add(p.id())) throw ApiException.unprocessable("MODEL_PROVIDER_DUPLICATE", "duplicate provider " + p.id(), null);
            if (!Set.of("local", "external").contains(p.kind())) throw ApiException.unprocessable("MODEL_PROVIDER_KIND_INVALID", "provider kind must be local or external", null);
            if (p.endpoint() == null || p.endpoint().isBlank()) throw ApiException.unprocessable("MODEL_PROVIDER_ENDPOINT_REQUIRED", "provider endpoint is required", null);
            if (p.allowedDataClasses() == null || p.allowedDataClasses().isEmpty()) throw ApiException.unprocessable("MODEL_PROVIDER_BOUNDARY_REQUIRED", "allowedDataClasses is required", null);
        }
        Set<String> purposes = new HashSet<>();
        for (ModelGatewayPolicy.Route route : policy.routes() == null ? List.<ModelGatewayPolicy.Route>of() : policy.routes()) {
            if (route.purpose() == null || route.purpose().isBlank()) throw ApiException.unprocessable("MODEL_ROUTE_PURPOSE_REQUIRED", "route purpose is required", null);
            if (!purposes.add(route.purpose())) throw ApiException.unprocessable("MODEL_ROUTE_DUPLICATE", "duplicate route " + route.purpose(), null);
            if (route.providerIds() == null || route.providerIds().isEmpty() || !ids.containsAll(route.providerIds())) {
                throw ApiException.unprocessable("MODEL_ROUTE_PROVIDER_UNKNOWN", "route providers must reference declared providers", null);
            }
        }
    }

    public static ModelGatewayPolicy defaultPolicy() {
        Set<String> all = Set.of("public", "internal", "sensitive", "restricted");
        return new ModelGatewayPolicy("default-v0",
                List.of(new ModelGatewayPolicy.Provider("local-safe", "本地私有模型", "local", "http://localhost:11434", all, true, 30000, 1),
                        new ModelGatewayPolicy.Provider("external-approved", "外部批准模型", "external", "https://models.example.invalid", Set.of("public", "internal"), true, 60000, 2)),
                List.of(new ModelGatewayPolicy.Route("requirement.analyze", List.of("external-approved", "local-safe")),
                        new ModelGatewayPolicy.Route("form.design", List.of("local-safe")),
                        new ModelGatewayPolicy.Route("copilot.chat", List.of("local-safe")),
                        new ModelGatewayPolicy.Route("validation.explain", List.of("local-safe"))),
                new ModelGatewayPolicy.RedactionPolicy(true, "[REDACTED]", List.of("email", "phone", "idNumber", "bankCard", "secret")));
    }

    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static String trace() { String id = MDC.get("traceId"); return id == null ? "" : id; }
}
