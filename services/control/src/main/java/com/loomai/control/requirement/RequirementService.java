package com.loomai.control.requirement;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.PageResponse;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class RequirementService {
    private final RequirementRepository repository;
    private final ProjectService projects;
    private final WorkspaceContext workspace;
    private final RequirementAnalysisService analysis;

    public RequirementService(RequirementRepository repository, ProjectService projects,
                              WorkspaceContext workspace, RequirementAnalysisService analysis) {
        this.repository = repository;
        this.projects = projects;
        this.workspace = workspace;
        this.analysis = analysis;
    }

    public PageResponse<Requirement> list(UUID projectId) {
        projects.get(projectId);
        return PageResponse.of(repository.findAll(workspace.tenantId(), projectId));
    }

    public Requirement get(UUID id) {
        return repository.findById(workspace.tenantId(), id)
                .orElseThrow(() -> ApiException.notFound("REQUIREMENT_NOT_FOUND", "Requirement not found"));
    }

    @Transactional
    public Requirement create(UUID projectId, CreateRequirementRequest request) {
        projects.get(projectId);
        String text = request.sourceText().strip();
        validateSource(text);
        UUID id = Ids.uuidv7();
        repository.insert(id, workspace.tenantId(), projectId, workspace.actorId(),
                text, request.sourceAttachments());
        // FR-01-01: analysis is synchronous, so the summary is available immediately.
        analysis.analyze(id);
        return get(id);
    }

    private void validateSource(String text) {
        if (text.length() < 10 || text.length() > 2000) {
            throw ApiException.unprocessable("REQUIREMENT_LENGTH",
                    "Requirement source text must be 10–2000 characters", null);
        }
        if (text.codePoints().noneMatch(Character::isLetterOrDigit)) {
            throw ApiException.unprocessable("REQUIREMENT_MEANINGLESS",
                    "Requirement source text must contain meaningful content", null);
        }
    }
}
