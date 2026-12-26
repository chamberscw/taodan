package com.loomai.control.requirement;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** FR-01-01 / FR-01-03 analysis and at-most-three-question rounds. */
@Service
public class RequirementAnalysisService {
    private final RequirementRepository requirements;
    private final ClarificationRepository clarifications;
    private final RequirementAttachmentRepository attachments;
    private final RequirementAnalyzer analyzer;
    private final WorkspaceContext workspace;

    public RequirementAnalysisService(RequirementRepository requirements, ClarificationRepository clarifications,
                                      RequirementAttachmentRepository attachments, RequirementAnalyzer analyzer,
                                      WorkspaceContext workspace) {
        this.requirements = requirements;
        this.clarifications = clarifications;
        this.attachments = attachments;
        this.analyzer = analyzer;
        this.workspace = workspace;
    }

    @Transactional
    public RequirementAnalysisView analyze(UUID requirementId) {
        Requirement requirement = requirements.findById(workspace.tenantId(), requirementId)
                .orElseThrow(() -> ApiException.notFound("REQUIREMENT_NOT_FOUND", "Requirement not found"));
        List<Clarification> current = clarifications.findByRequirement(workspace.tenantId(), requirementId);
        Set<String> codes = new HashSet<>();
        int openCount = 0;
        for (Clarification clarification : current) {
            codes.add(clarification.code());
            if ("open".equals(clarification.status())) openCount++;
        }
        int round = current.stream().mapToInt(Clarification::roundNo).max().orElse(0) + 1;
        for (RequirementAnalyzer.Candidate candidate : analyzer.candidates(requirement.sourceText())) {
            if (openCount >= 3) break;
            if (codes.contains(candidate.code())) continue;
            clarifications.insert(Ids.uuidv7(), workspace.tenantId(), requirementId, candidate.code(),
                    candidate.question(), candidate.impactScore(), candidate.options(), candidate.reason(), round);
            openCount++;
        }
        current = clarifications.findByRequirement(workspace.tenantId(), requirementId);
        if (openCount > 0 && "draft".equals(requirement.status())) {
            requirements.updateStatus(workspace.tenantId(), requirementId, "clarifying");
        }
        return view(requirement, current);
    }

    public RequirementAnalysisView view(UUID requirementId) {
        Requirement requirement = requirements.findById(workspace.tenantId(), requirementId)
                .orElseThrow(() -> ApiException.notFound("REQUIREMENT_NOT_FOUND", "Requirement not found"));
        return view(requirement, clarifications.findByRequirement(workspace.tenantId(), requirementId));
    }

    public Clarification respond(UUID clarificationId, ClarificationResponseRequest request) {
        Clarification current = clarifications.findById(workspace.tenantId(), clarificationId)
                .orElseThrow(() -> ApiException.notFound("CLARIFICATION_NOT_FOUND", "Clarification not found"));
        if (!"open".equals(current.status())) {
            throw ApiException.conflict("CLARIFICATION_ALREADY_RESOLVED",
                    "Clarification is already resolved", null);
        }
        String mode = request.mode() == null ? "" : request.mode();
        String answer = request.answer() == null ? null : request.answer().strip();
        String assumption = request.assumption() == null ? null : request.assumption().strip();
        String status;
        switch (mode) {
            case "answer" -> {
                if (answer == null || answer.isBlank()) {
                    throw ApiException.unprocessable("ANSWER_REQUIRED", "answer is required for mode=answer", null);
                }
                status = "answered";
            }
            case "assume" -> {
                if ((assumption == null || assumption.isBlank()) && (answer == null || answer.isBlank())) {
                    throw ApiException.unprocessable("ASSUMPTION_REQUIRED",
                            "assumption is required for mode=assume", null);
                }
                if (assumption == null || assumption.isBlank()) assumption = answer;
                status = "accepted";
            }
            case "not_blocking" -> {
                status = "rejected";
            }
            default -> throw ApiException.badRequest("INVALID_CLARIFICATION_MODE",
                    "mode must be answer | assume | not_blocking");
        }
        clarifications.resolve(workspace.tenantId(), clarificationId, status, answer, assumption,
                workspace.actorId());
        return clarifications.findById(workspace.tenantId(), clarificationId).orElseThrow();
    }

    public List<Clarification> clarifications(UUID requirementId) {
        requirements.findById(workspace.tenantId(), requirementId)
                .orElseThrow(() -> ApiException.notFound("REQUIREMENT_NOT_FOUND", "Requirement not found"));
        return clarifications.findByRequirement(workspace.tenantId(), requirementId);
    }

    public long openBlockingCount(UUID requirementId) {
        return clarifications.findByRequirement(workspace.tenantId(), requirementId).stream()
                .filter(c -> "open".equals(c.status())).count();
    }

    private RequirementAnalysisView view(Requirement requirement, List<Clarification> list) {
        return new RequirementAnalysisView(
                requirement.id(), analyzer.goal(requirement.sourceText()), analyzer.roles(requirement.sourceText()),
                analyzer.forms(requirement.sourceText()), analyzer.processes(requirement.sourceText()),
                analyzer.rules(requirement.sourceText()),
                (int) attachments.countByRequirement(workspace.tenantId(), requirement.id()),
                list, Instant.now());
    }
}
