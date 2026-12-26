package com.loomai.control.dataprotection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactSummary;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.modelgateway.DataRedactor;
import com.loomai.control.modelgateway.ModelGatewayPolicy;
import com.loomai.control.modelgateway.ModelGatewayService;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Deterministic data classification and masking preview. No raw sensitive values are returned unmasked. */
@Service
public class DataProtectionService {
    public record FieldClassification(String artifactKey, String fieldId, String fieldKey, String label,
                                      String classification, String reason) {}
    public record ClassificationView(UUID projectId, int fieldCount, Map<String, Integer> counts,
                                     List<FieldClassification> fields) {}
    public record MaskPreviewRequest(JsonNode values) {}
    public record MaskedField(String fieldKey, String classification, boolean masked) {}
    public record MaskPreviewView(UUID projectId, String originalDigest, JsonNode maskedValues,
                                  List<MaskedField> maskedFields) {}

    private final ArtifactRepository artifacts;
    private final ProjectService projects;
    private final ModelGatewayService modelGateway;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;
    public DataProtectionService(ArtifactRepository artifacts, ProjectService projects, ModelGatewayService modelGateway,
                                 WorkspaceContext workspace, ObjectMapper json) {
        this.artifacts = artifacts; this.projects = projects; this.modelGateway = modelGateway; this.workspace = workspace; this.json = json;
    }

    public ClassificationView classify(UUID projectId) {
        projects.get(projectId);
        List<FieldClassification> fields = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("public", 0); counts.put("internal", 0); counts.put("sensitive", 0); counts.put("restricted", 0);
        for (ArtifactSummary form : artifacts.findAll(workspace.tenantId(), projectId)) {
            if (!"form".equals(form.kind())) continue;
            ArtifactDetail detail = artifacts.findDetail(workspace.tenantId(), form.id()).orElse(null);
            if (detail == null) continue;
            for (JsonNode f : detail.content().path("spec").path("fields")) {
                String key = f.path("key").asText(), label = f.path("label").asText();
                Rule rule = classify(key, label);
                fields.add(new FieldClassification(detail.artifactKey(), f.path("id").asText(), key, label, rule.classification(), rule.reason()));
                counts.merge(rule.classification(), 1, Integer::sum);
            }
        }
        return new ClassificationView(projectId, fields.size(), counts, fields);
    }

    public MaskPreviewView mask(UUID projectId, MaskPreviewRequest request) {
        projects.get(projectId);
        if (request == null || request.values() == null || !request.values().isObject())
            throw ApiException.badRequest("MASK_VALUES_REQUIRED", "values must be an object");
        JsonNode original = request.values();
        ObjectNode masked = json.createObjectNode();
        List<MaskedField> flags = new ArrayList<>();
        Map<String, FieldClassification> byKey = new LinkedHashMap<>();
        for (FieldClassification f : classify(projectId).fields()) byKey.put(f.fieldKey(), f);
        ModelGatewayPolicy.RedactionPolicy redaction = modelGateway.policy().redaction();
        original.fields().forEachRemaining(e -> {
            String key = e.getKey();
            FieldClassification c = byKey.get(key);
            String classification = c == null ? classify(key, key).classification() : c.classification();
            JsonNode value = e.getValue();
            if (isSensitive(classification)) {
                if ("restricted".equals(classification)) {
                    masked.put(key, "[REDACTED]");
                    flags.add(new MaskedField(key, classification, true));
                } else {
                    DataRedactor.Result r = DataRedactor.redact(value.isTextual() ? value.asText() : value.toString(), redaction);
                    if (r.appliedPatterns().isEmpty()) { masked.put(key, "[REDACTED]"); flags.add(new MaskedField(key, classification, true)); }
                    else { masked.put(key, r.text()); flags.add(new MaskedField(key, classification, true)); }
                }
            } else {
                masked.set(key, value.deepCopy());
            }
        });
        return new MaskPreviewView(projectId, CanonicalJson.sha256(original), masked, flags);
    }

    private boolean isSensitive(String classification) { return "sensitive".equals(classification) || "restricted".equals(classification); }

    private Rule classify(String key, String label) {
        String s = (key + " " + label).toLowerCase(Locale.ROOT);
        if (s.matches(".*(password|passwd|secret|token|api[_-]?key|bank.?card|card.?number|id.?number|身份证|银行卡|密码|证件号|信用卡).*")) return new Rule("restricted", "credential or identity number field");
        if (s.matches(".*(email|mail|phone|mobile|address|手机|电话|邮箱|地址|住址).*")) return new Rule("sensitive", "contact field");
        return new Rule("internal", "default internal classification");
    }
    private record Rule(String classification, String reason) {}
}
