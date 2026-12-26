package com.loomai.control.appspec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.requirement.ClarificationRepository;
import com.loomai.control.requirement.Requirement;
import com.loomai.control.requirement.RequirementAnalysisService;
import com.loomai.control.requirement.RequirementRepository;
import com.loomai.control.requirement.RequirementService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** FR-01-04: draft AppSpec generation, editing, immutable versioned confirmation. */
@Service
public class AppSpecService {
    private final AppSpecRepository repository;
    private final RequirementService requirements;
    private final RequirementRepository requirementRepository;
    private final ClarificationRepository clarifications;
    private final RequirementAnalysisService analysis;
    private final AppSpecDraftFactory factory;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;

    public AppSpecService(AppSpecRepository repository, RequirementService requirements,
                          RequirementRepository requirementRepository, ClarificationRepository clarifications,
                          RequirementAnalysisService analysis, AppSpecDraftFactory factory,
                          WorkspaceContext workspace, ObjectMapper json) {
        this.repository = repository;
        this.requirements = requirements;
        this.requirementRepository = requirementRepository;
        this.clarifications = clarifications;
        this.analysis = analysis;
        this.factory = factory;
        this.workspace = workspace;
        this.json = json;
    }

    public List<AppSpec> list(UUID requirementId) {
        requirements.get(requirementId);
        return repository.findByRequirement(workspace.tenantId(), requirementId);
    }

    public AppSpec get(UUID appSpecId) {
        return repository.findById(workspace.tenantId(), appSpecId)
                .orElseThrow(() -> ApiException.notFound("APPSPEC_NOT_FOUND", "AppSpec not found"));
    }

    @Transactional
    public AppSpec generateDraft(UUID requirementId) {
        Requirement requirement = requirements.get(requirementId);
        JsonNode content = factory.build(requirement,
                clarifications.findByRequirement(workspace.tenantId(), requirementId));
        UUID id = Ids.uuidv7();
        repository.insert(id, workspace.tenantId(), requirement.projectId(), requirementId,
                repository.nextVersion(workspace.tenantId(), requirement.projectId()),
                jsonString(content), CanonicalJson.sha256(content), workspace.actorId());
        return get(id);
    }

    @Transactional
    public AppSpec updateDraft(UUID appSpecId, JsonNode content) {
        AppSpec current = get(appSpecId);
        if (!"draft".equals(current.status())) {
            throw ApiException.conflict("APPSPEC_IMMUTABLE", "Only draft AppSpecs can be edited", null);
        }
        validateEnvelope(content);
        String digest = CanonicalJson.sha256(content);
        if (!repository.updateDraft(workspace.tenantId(), appSpecId, jsonString(content), digest)) {
            throw ApiException.conflict("APPSPEC_CHANGED", "AppSpec is no longer a draft", null);
        }
        return get(appSpecId);
    }

    @Transactional
    public AppSpec confirm(UUID appSpecId) {
        AppSpec current = get(appSpecId);
        if ("confirmed".equals(current.status())) return current;
        if (!"draft".equals(current.status())) {
            throw ApiException.conflict("APPSPEC_IMMUTABLE", "Only draft AppSpecs can be confirmed", null);
        }
        long open = analysis.openBlockingCount(current.requirementId());
        if (open > 0) {
            throw ApiException.conflict("OPEN_CLARIFICATIONS",
                    "Resolve all clarification questions before confirming AppSpec",
                    java.util.Map.of("openCount", open));
        }
        JsonNode openIssues = current.content().path("spec").path("openIssues");
        if (openIssues.isArray() && !openIssues.isEmpty()) {
            throw ApiException.conflict("OPEN_ISSUES",
                    "AppSpec.openIssues still contains blocking items; regenerate the draft after resolving questions",
                    null);
        }
        if (!repository.confirm(workspace.tenantId(), appSpecId, workspace.actorId())) {
            throw ApiException.conflict("APPSPEC_CHANGED", "AppSpec is no longer a draft", null);
        }
        repository.supersedePrevious(workspace.tenantId(), current.requirementId(), appSpecId, current.versionNo());
        requirementRepository.markConfirmed(workspace.tenantId(), current.requirementId(), current.versionNo());
        return get(appSpecId);
    }

    private void validateEnvelope(JsonNode content) {
        if (content == null || !content.isObject()
                || !"loom.dev/v1".equals(content.path("apiVersion").asText())
                || !"AppSpec".equals(content.path("kind").asText())
                || !content.path("spec").isObject()) {
            throw ApiException.unprocessable("APPSPEC_ENVELOPE_INVALID",
                    "AppSpec content must be {apiVersion:'loom.dev/v1', kind:'AppSpec', spec:{...}}", null);
        }
    }

    private String jsonString(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("AppSpec content is not serializable", e);
        }
    }
}
