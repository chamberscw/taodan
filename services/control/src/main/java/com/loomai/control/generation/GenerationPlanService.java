package com.loomai.control.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.appspec.AppSpec;
import com.loomai.control.appspec.AppSpecService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** FR-02: dependency-ordered generation plan, deterministic run and coverage. */
@Service
public class GenerationPlanService {
    private final GenerationPlanRepository repository;
    private final AppSpecService appSpecs;
    private final ProjectService projects;
    private final ArtifactRepository artifacts;
    private final ArtifactSynthesizer synthesizer;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;

    public GenerationPlanService(GenerationPlanRepository repository, AppSpecService appSpecs,
                                 ProjectService projects, ArtifactRepository artifacts,
                                 ArtifactSynthesizer synthesizer, WorkspaceContext workspace,
                                 ObjectMapper json) {
        this.repository = repository;
        this.appSpecs = appSpecs;
        this.projects = projects;
        this.artifacts = artifacts;
        this.synthesizer = synthesizer;
        this.workspace = workspace;
        this.json = json;
    }

    public List<GenerationPlan> listByProject(UUID projectId) {
        projects.get(projectId);
        return repository.findByProject(workspace.tenantId(), projectId);
    }

    public List<GenerationPlan> listByAppSpec(UUID appSpecId) {
        appSpecs.get(appSpecId);
        return repository.findByAppSpec(workspace.tenantId(), appSpecId);
    }

    public GenerationPlan get(UUID planId) {
        return repository.findById(workspace.tenantId(), planId)
                .orElseThrow(() -> ApiException.notFound("GENERATION_PLAN_NOT_FOUND", "Generation plan not found"));
    }

    public GenerationPlan create(UUID appSpecId) {
        AppSpec appSpec = appSpecs.get(appSpecId);
        if (!"confirmed".equals(appSpec.status())) {
            throw ApiException.conflict("APPSPEC_NOT_CONFIRMED",
                    "AppSpec must be confirmed before generating artifacts", null);
        }
        UUID planId = Ids.uuidv7();
        repository.insertPlan(planId, workspace.tenantId(), appSpec.projectId(), appSpecId,
                appSpec.versionNo(), workspace.actorId());
        int i = 0;
        for (ArtifactSynthesizer.TaskDef task : ArtifactSynthesizer.TASKS) {
            i++;
            repository.insertTask(Ids.uuidv7(), workspace.tenantId(), planId, task.taskKey(), i,
                    task.artifactKind(), task.dependsOn(), synthesizer.inputRefs(appSpec),
                    synthesizer.artifactKey(task.taskKey(), appSpec));
        }
        return get(planId);
    }

    public GenerationPlan run(UUID planId) {
        GenerationPlan plan = get(planId);
        if ("cancelled".equals(plan.status())) {
            throw ApiException.conflict("PLAN_CANCELLED", "Cancelled generation plans cannot run", null);
        }
        if ("completed".equals(plan.status())) return plan;
        AppSpec appSpec = appSpecs.get(plan.appSpecId());
        if (!"confirmed".equals(appSpec.status())) {
            throw ApiException.conflict("APPSPEC_NOT_CONFIRMED", "AppSpec is no longer confirmed", null);
        }
        repository.markPlanStatus(workspace.tenantId(), planId, "running");

        List<GenerationTask> tasks = repository.listTasks(workspace.tenantId(), planId);
        Map<String, String> statusByKey = new LinkedHashMap<>();
        for (GenerationTask task : tasks) statusByKey.put(task.taskKey(), task.status());

        for (GenerationTask task : tasks) {
            if (!"pending".equals(statusByKey.get(task.taskKey()))) continue;
            boolean dependenciesMet = task.dependsOn().stream()
                    .allMatch(dep -> "complete".equals(statusByKey.get(dep)));
            if (!dependenciesMet) {
                repository.markTaskBlocked(workspace.tenantId(), task.id(), "A dependency has not completed");
                statusByKey.put(task.taskKey(), "blocked");
                continue;
            }
            repository.markTaskRunning(workspace.tenantId(), task.id());
            try {
                JsonNode content = synthesizer.synthesize(task.taskKey(), appSpec);
                String digest = CanonicalJson.sha256(content);
                ArtifactDetail existing = artifacts.findByKey(workspace.tenantId(), appSpec.projectId(),
                        task.artifactKind(), task.expectedArtifactKey()).orElse(null);
                if (existing != null) {
                    if (!digest.equals(existing.digest())) {
                        throw new IllegalStateException("Artifact key already exists with different content: "
                                + task.expectedArtifactKey() + " — use ChangeSet review instead of overwrite");
                    }
                    repository.markTaskComplete(workspace.tenantId(), task.id(), existing.id(), existing.revisionId());
                } else {
                    ArtifactDetail created = artifacts.createGeneratedArtifact(workspace.tenantId(),
                            appSpec.projectId(), workspace.actorId(), task.artifactKind(),
                            task.expectedArtifactKey(), content, digest);
                    repository.markTaskComplete(workspace.tenantId(), task.id(), created.id(), created.revisionId());
                }
                statusByKey.put(task.taskKey(), "complete");
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                repository.markTaskFailed(workspace.tenantId(), task.id(), message);
                statusByKey.put(task.taskKey(), "failed");
            }
        }
        List<GenerationTask> done = repository.listTasks(workspace.tenantId(), planId);
        boolean allComplete = done.stream().allMatch(t -> "complete".equals(t.status()));
        repository.markPlanStatus(workspace.tenantId(), planId, allComplete ? "completed" : "failed");
        return get(planId);
    }

    public GenerationPlan cancel(UUID planId) {
        GenerationPlan plan = get(planId);
        if ("completed".equals(plan.status()) || "cancelled".equals(plan.status())) return plan;
        repository.cancelPendingTasks(workspace.tenantId(), planId);
        repository.markPlanStatus(workspace.tenantId(), planId, "cancelled");
        return get(planId);
    }

    public CoverageView coverage(UUID planId) {
        GenerationPlan plan = get(planId);
        AppSpec appSpec = appSpecs.get(plan.appSpecId());
        JsonNode spec = appSpec.content().path("spec");
        List<CoverageView.RequirementCoverage> rows = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<String> refs = new ArrayList<>();
        for (JsonNode acceptance : spec.path("acceptance")) {
            String ref = acceptance.path("requirementRef").asText("");
            if (!ref.isBlank() && seen.add(ref)) refs.add(ref);
        }
        boolean hasRows = false;
        for (String ref : refs) {
            JsonNode acceptanceNode = null;
            for (JsonNode a : spec.path("acceptance")) {
                if (ref.equals(a.path("requirementRef").asText())) { acceptanceNode = a; break; }
            }
            hasRows = true;
            rows.add(coverageFor(plan, ref, acceptanceNode));
        }
        if (!hasRows) {
            String ref = spec.path("requirementRef").asText("REQ-001");
            rows.add(coverageFor(plan, ref, null));
        }

        int covered = (int) rows.stream().filter(r -> "covered".equals(r.status())).count();
        int assumptionOnly = (int) rows.stream().filter(r -> "assumption_only".equals(r.status())).count();
        int uncovered = (int) rows.stream().filter(r -> "uncovered".equals(r.status())).count();
        return new CoverageView(plan.id(), plan.appSpecId(), plan.appSpecVersionNo(),
                rows.size(), covered, assumptionOnly, uncovered, rows);
    }

    private CoverageView.RequirementCoverage coverageFor(GenerationPlan plan, String ref, JsonNode acceptance) {
        List<CoverageView.Evidence> evidence = new ArrayList<>();
        List<GenerationTask> tasks = repository.listTasks(workspace.tenantId(), plan.id());
        for (GenerationTask task : tasks) {
            if (task.artifactId() == null) continue;
            ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), task.artifactId()).orElse(null);
            if (artifact == null) continue;
            collect(artifact.content(), "/spec", artifact, ref, evidence);
        }
        String status;
        if (evidence.isEmpty()) status = "uncovered";
        else if (evidence.stream().allMatch(e -> "assumption".equals(e.basis()))) status = "assumption_only";
        else status = "covered";
        String statement = acceptance == null ? "已确认需求" : acceptance.path("statement").asText("已确认需求");
        String priority = acceptance == null ? "P0" : acceptance.path("priority").asText("P0");
        return new CoverageView.RequirementCoverage(ref, statement, priority, status, evidence);
    }

    private void collect(JsonNode node, String pointer, ArtifactDetail artifact, String ref,
                         List<CoverageView.Evidence> evidence) {
        if (node.isObject()) {
            JsonNode prov = node.get("provenance");
            if (prov != null && prov.isObject()) {
                for (JsonNode r : prov.path("requirementRefs")) {
                    if (ref.equals(r.asText())) {
                        evidence.add(new CoverageView.Evidence(artifact.kind(), artifact.artifactKey(),
                                pointer, prov.path("basis").asText("inferred")));
                        break;
                    }
                }
            }
            node.fields().forEachRemaining(e -> collect(e.getValue(), pointer + "/" + e.getKey(),
                    artifact, ref, evidence));
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) collect(node.get(i), pointer + "/" + i, artifact, ref, evidence);
        }
    }
}
