package com.loomai.control.modelgateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.aigovernance.AiCostService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Real OpenAI-compatible HTTP provider call, guarded by the tenant's routing/redaction policy. */
@Service
public class ModelGatewayInvocationService {
    public record CompletionRequest(String purpose, String dataClassification, String input, UUID projectId,
                                    List<String> unavailableProviders, String model, Integer maxTokens, Double temperature) {}
    public record CompletionResult(String policyVersion, String purpose, String dataClassification, String providerId,
                                   String model, String content, String finishReason, Integer promptTokens,
                                   Integer completionTokens, boolean redacted, boolean fallbackUsed, boolean manualOnly,
                                   String reason, List<ModelGatewayService.Attempt> attempts, List<String> failedProviders,
                                   String traceId, long durationMs) {}

    private final ModelGatewayService gateway;
    private final ObjectMapper json;
    private final AuditTrailService audit;
    private final WorkspaceContext workspace;
    private final AiCostService aiCost;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public ModelGatewayInvocationService(ModelGatewayService gateway, ObjectMapper json, AuditTrailService audit,
                                         WorkspaceContext workspace, AiCostService aiCost) {
        this.gateway = gateway; this.json = json; this.audit = audit; this.workspace = workspace; this.aiCost = aiCost;
    }

    public CompletionResult complete(CompletionRequest request) {
        if (request == null || request.purpose() == null || request.purpose().isBlank())
            throw ApiException.badRequest("PURPOSE_REQUIRED", "purpose is required");
        if (request.input() == null) throw ApiException.badRequest("MODEL_INPUT_REQUIRED", "input is required");
        aiCost.assertCanSpend(request.projectId());
        long started = System.currentTimeMillis();
        List<String> unavailable = new ArrayList<>(request.unavailableProviders() == null ? List.of() : request.unavailableProviders());
        List<String> failed = new ArrayList<>();
        ModelGatewayPolicy policy = gateway.policy();
        for (int round = 0; round < Math.max(1, policy.providers().size()); round++) {
            ModelGatewayService.InvocationPreview preview = gateway.preview(
                    new ModelGatewayService.InvocationRequest(request.purpose(), request.dataClassification(), request.input(), unavailable));
            if (preview.manualOnly() || preview.providerId() == null) {
                return new CompletionResult(preview.policyVersion(), preview.purpose(), preview.dataClassification(), null, null, null,
                        null, null, null, preview.redacted(), preview.fallbackUsed(), true, preview.reason(), preview.attempts(), failed, trace(),
                        System.currentTimeMillis() - started);
            }
            ModelGatewayPolicy.Provider provider = policy.providers().stream().filter(p -> p.id().equals(preview.providerId())).findFirst().orElse(null);
            if (provider == null) { unavailable.add(preview.providerId()); continue; }
            try {
                CompletionResult success = callProvider(provider, preview, request, failed, started);
                long costMicros = aiCost.recordModelInvocation(request.projectId(), provider.id(), success.model(),
                        success.promptTokens(), success.completionTokens());
                audit.record(request.projectId(), "user", workspace.actorId().toString(), null, "model_gateway.invoked", "modelProvider",
                        provider.id(), null, Map.ofEntries(
                                Map.entry("outcome", "ok"), Map.entry("purpose", preview.purpose()),
                                Map.entry("model", success.model() == null ? "" : success.model()), Map.entry("fallbackUsed", success.fallbackUsed()),
                                Map.entry("redacted", success.redacted()), Map.entry("durationMs", success.durationMs()),
                                Map.entry("costMicros", costMicros), Map.entry("promptTokens", success.promptTokens() == null ? 0 : success.promptTokens()),
                                Map.entry("completionTokens", success.completionTokens() == null ? 0 : success.completionTokens()),
                                Map.entry("inputDigest", CanonicalJson.sha256(json.getNodeFactory().textNode(preview.maskedInput()))),
                                Map.entry("outputDigest", CanonicalJson.sha256(json.getNodeFactory().textNode(success.content() == null ? "" : success.content())))));
                return success;
            } catch (RuntimeException e) {
                failed.add(provider.id()); unavailable.add(provider.id());
                audit.record(null, "user", workspace.actorId().toString(), null, "model_gateway.invoked", "modelProvider", provider.id(), null,
                        Map.of("outcome", "error", "purpose", preview.purpose(), "error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        audit.record(null, "user", workspace.actorId().toString(), null, "model_gateway.invoked", "modelProvider", "none", null,
                Map.of("outcome", "manual_only", "purpose", request.purpose(), "failedProviders", failed));
        return new CompletionResult(policy.policyVersion(), request.purpose(), request.dataClassification(), null, null, null, null,
                null, null, true, true, true, "NO_ELIGIBLE_PROVIDER", List.of(), failed, trace(), System.currentTimeMillis() - started);
    }

    private CompletionResult callProvider(ModelGatewayPolicy.Provider provider, ModelGatewayService.InvocationPreview preview,
                                          CompletionRequest request, List<String> failed, long started) {
        String endpoint = provider.endpoint();
        if (endpoint == null || !(endpoint.startsWith("http://") || endpoint.startsWith("https://")))
            throw new IllegalArgumentException("provider endpoint is not an http URL");
        String url = endpoint.endsWith("/chat/completions") ? endpoint
                : endpoint.endsWith("/v1") ? endpoint + "/chat/completions" : endpoint.replaceAll("/+$", "") + "/v1/chat/completions";
        ObjectNode body = json.createObjectNode();
        String model = request.model() == null || request.model().isBlank() ? provider.id() : request.model();
        body.put("model", model);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "user").put("content", preview.maskedInput());
        body.put("max_tokens", request.maxTokens() == null ? 256 : Math.max(1, Math.min(request.maxTokens(), 4096)));
        body.put("temperature", request.temperature() == null ? 0.0 : Math.max(0.0, Math.min(request.temperature(), 2.0)));
        String payload;
        try { payload = json.writeValueAsString(body); } catch (Exception e) { throw new IllegalStateException(e); }
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(Math.max(500, Math.min(provider.timeoutMs(), 60000))))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
        String token = credential(provider.id());
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);
        HttpResponse<String> response;
        try { response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString()); }
        catch (Exception e) { throw new IllegalStateException("provider request failed: " + e.getClass().getSimpleName(), e); }
        if (response.statusCode() < 200 || response.statusCode() >= 300)
            throw new IllegalStateException("provider HTTP " + response.statusCode());
        JsonNode root;
        try { root = json.readTree(response.body()); } catch (Exception e) { throw new IllegalStateException("provider response is not JSON"); }
        JsonNode message = root.path("choices").path(0).path("message").path("content");
        if (message.isMissingNode() || message.isNull()) message = root.path("choices").path(0).path("text");
        if (message.isMissingNode() || message.isNull()) throw new IllegalStateException("provider response has no choices[0] text");
        JsonNode usage = root.path("usage");
        return new CompletionResult(preview.policyVersion(), preview.purpose(), preview.dataClassification(), provider.id(),
                model, message.asText(), root.path("choices").path(0).path("finish_reason").asText(null),
                usage.has("prompt_tokens") ? usage.get("prompt_tokens").asInt() : null,
                usage.has("completion_tokens") ? usage.get("completion_tokens").asInt() : null,
                preview.redacted(), preview.fallbackUsed() || !failed.isEmpty(), false, preview.reason(), preview.attempts(), failed,
                trace(), System.currentTimeMillis() - started);
    }

    private String credential(String providerId) {
        String suffix = providerId.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_");
        String value = System.getenv("LOOM_MODEL_PROVIDER_" + suffix + "_KEY");
        return value == null || value.isBlank() ? System.getenv("LOOM_MODEL_PROVIDER_KEY") : value;
    }
    private static String trace() { String id = MDC.get("traceId"); return id == null ? "" : id; }
}
