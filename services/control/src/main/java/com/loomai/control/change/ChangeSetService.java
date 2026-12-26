package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.JsonPatch;
import com.loomai.control.common.PageResponse;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectRepository;
import com.loomai.control.project.ProjectService;
import com.loomai.control.validation.LayeredValidationService;
import com.loomai.control.collaboration.ElementLockService;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Core low-code ChangeSet slice.
 *
 * <p>This is deliberately a small walking skeleton: apply is a single local
 * transaction with a project-row OCC lock, immutable artifact revisions and
 * an outbox row. Full G0–G4 validation, idempotency storage, authorization
 * policy and agent generation are not implemented here and stay on the
 * Phase-0 backlog described in the design docs.</p>
 */
@Service
public class ChangeSetService {
    private final ChangeSetRepository repository;
    private final ProjectRepository projects;
    private final ProjectService projectService;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;
    private final LayeredValidationService layeredValidation;
    private final ElementLockService locks;

    public ChangeSetService(ChangeSetRepository repository, ProjectRepository projects,
                            ProjectService projectService, ArtifactRepository artifacts,
                            WorkspaceContext workspace, ObjectMapper json,
                            LayeredValidationService layeredValidation, ElementLockService locks) {
        this.repository = repository;
        this.projects = projects;
        this.projectService = projectService;
        this.artifacts = artifacts;
        this.workspace = workspace;
        this.json = json;
        this.layeredValidation = layeredValidation;
        this.locks = locks;
    }

    public PageResponse<ChangeSetDetail> list(UUID projectId) {
        projectService.get(projectId);
        List<ChangeSetDetail> items = repository.findIdsByProject(workspace.tenantId(), projectId).stream()
                .map(this::get)
                .toList();
        return PageResponse.of(items);
    }

    public ChangeSetDetail get(UUID changeSetId) {
        return repository.findDetail(workspace.tenantId(), changeSetId)
                .orElseThrow(() -> ApiException.notFound("CHANGE_SET_NOT_FOUND", "ChangeSet not found"));
    }

    @Transactional
    public ChangeSetDetail create(UUID projectId, CreateChangeSetRequest request) {
        Project project = projectService.get(projectId);
        if (request.baseRevision() > project.draftRevision()) {
            throw ApiException.conflict("VERSION_CONFLICT", "baseRevision is ahead of the current draft",
                    Map.of("baseRevision", request.baseRevision(), "currentRevision", project.draftRevision()));
        }

        List<ChangeSetRepository.OperationInsert> inserts = new ArrayList<>();
        for (CreateChangeSetRequest.ChangeOperationInput op : request.operations()) {
            if (!Set.of("add", "replace", "remove").contains(op.op())) {
                throw ApiException.unprocessable("UNSUPPORTED_OPERATION",
                        "This slice supports add / replace / remove", Map.of("op", op.op()));
            }
            if (op.path() == null || !op.path().startsWith("/")) {
                throw ApiException.unprocessable("INVALID_POINTER", "path must be a JSON Pointer", null);
            }
            if (!"remove".equals(op.op()) && (op.value() == null || op.value().isMissingNode())) {
                throw ApiException.unprocessable("VALUE_REQUIRED", "add/replace requires a value", null);
            }
            ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), op.artifactId())
                    .orElseThrow(() -> ApiException.unprocessable("ARTIFACT_NOT_FOUND",
                            "Operation references an unknown artifact", Map.of("artifactId", op.artifactId())));
            if (!artifact.projectId().equals(projectId)) {
                throw ApiException.unprocessable("ARTIFACT_PROJECT_MISMATCH",
                        "Operation references an artifact from another project", null);
            }
            inserts.add(new ChangeSetRepository.OperationInsert(op.artifactId(), op.op(), op.path(),
                    op.value(), op.preconditions()));
        }

        rejectLocked(projectId, inserts.stream().map(i -> new ElementLockService.OperationTarget(i.artifactId(), i.path())).toList());
        UUID id = Ids.uuidv7();
        repository.insertChangeSet(id, workspace.tenantId(), projectId, workspace.actorId(),
                request.baseRevision(), request.intent(), inserts);
        return get(id);
    }

    @Transactional
    public ChangeSetDetail validate(UUID changeSetId) {
        ChangeSetDetail cs = get(changeSetId);
        Project project = projectService.get(cs.projectId());
        if (project.draftRevision() != cs.baseRevision()) {
            throw ApiException.conflict("VALIDATION_STALE", "ChangeSet base is no longer the current draft",
                    Map.of("baseRevision", cs.baseRevision(), "currentRevision", project.draftRevision()));
        }
        if (!Set.of("open", "in_review").contains(cs.status())) {
            throw ApiException.conflict("INVALID_STATE", "Only open / in_review ChangeSets can be validated",
                    Map.of("status", cs.status()));
        }

        Map<UUID, JsonNode> docs = new LinkedHashMap<>();
        try {
            for (ChangeSetDetail.Operation op : cs.operations()) {
                JsonNode current = docs.computeIfAbsent(op.artifactId(), id -> currentContent(id));
                docs.put(op.artifactId(), JsonPatch.apply(current, op.op(), op.path(), op.value()));
            }
        } catch (IllegalArgumentException e) {
            String digest = digestOf(cs);
            LayeredValidationService.Report report = layeredValidation.invalidPatch(e.getMessage());
            UUID runId = repository.insertValidationRun(workspace.tenantId(), cs.projectId(), changeSetId,
                    workspace.actorId(), digest, report.status(), json.valueToTree(report.gates()));
            for (LayeredValidationService.GateFinding f : report.findings()) {
                repository.insertValidationFinding(workspace.tenantId(), runId, f.gate(), f.code(), f.severity(),
                        f.path(), f.message(), f.details());
            }
            return get(changeSetId);
        }

        String candidateDigest = digestOf(cs, docs);
        LayeredValidationService.Report report = layeredValidation.evaluate(cs.projectId(), docs);
        report = withLockFindings(report, locks.conflicts(cs.projectId(), targets(cs.operations())));
        UUID runId = repository.insertValidationRun(workspace.tenantId(), cs.projectId(), changeSetId,
                workspace.actorId(), candidateDigest, report.status(), json.valueToTree(report.gates()));
        for (LayeredValidationService.GateFinding f : report.findings()) {
            repository.insertValidationFinding(workspace.tenantId(), runId, f.gate(), f.code(), f.severity(),
                    f.path(), f.message(), f.details());
        }
        repository.markValidation(workspace.tenantId(), changeSetId, candidateDigest);
        return get(changeSetId);
    }

    /**
     * Rejects (abandons) an open / in_review ChangeSet without applying any
     * operation. This is the explicit exit for candidates that can no longer be
     * validated or applied (e.g. their base revision is behind the current
     * draft), so they stop blocking release preflight.
     */
    @Transactional
    public ChangeSetDetail reject(UUID changeSetId, RejectChangeSetRequest request) {
        ChangeSetDetail cs = get(changeSetId);
        if (!Set.of("open", "in_review").contains(cs.status())) {
            throw ApiException.conflict("INVALID_STATE", "Only open / in_review ChangeSets can be rejected",
                    Map.of("status", cs.status()));
        }
        for (ChangeSetDetail.AtomicGroup group : cs.atomicGroups()) {
            repository.updateDecisionState(workspace.tenantId(), changeSetId, group.id(), "rejected");
        }
        repository.markRejected(workspace.tenantId(), changeSetId, workspace.actorId());
        String reason = request == null || request.reason() == null ? null : request.reason().trim();
        if (reason != null && reason.isEmpty()) reason = null;
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("reason", reason);
        detail.put("stale", cs.baseRevision() != cs.projectDraftRevision());
        detail.put("baseRevision", cs.baseRevision());
        detail.put("draftRevision", cs.projectDraftRevision());
        repository.insertAudit(workspace.tenantId(), cs.projectId(), workspace.actorId(),
                "changeset.rejected", changeSetId, cs.baseRevision(), MDC.get("traceId"),
                writeJson(json.valueToTree(detail)));
        return get(changeSetId);
    }

    /**
     * H2 apply. OCC is project.draft_revision; business data and outbox are in
     * the same local transaction. Fully validated by the design contract only
     * for this structural slice (see class comment).
     */
    @Transactional
    public ApplyResult apply(UUID changeSetId, ApplyRequest request, String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "PRECONDITION_REQUIRED",
                    "If-Match is required for apply", false, null);
        }
        long expected = parseRevision(ifMatch);
        if (expected != request.baseRevision()) {
            throw ApiException.badRequest("PRECONDITION_MISMATCH",
                    "If-Match does not match the request baseRevision");
        }

        ChangeSetDetail snapshot = get(changeSetId);
        Project locked = projects.lockById(workspace.tenantId(), snapshot.projectId())
                .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "Project not found"));
        if (locked.draftRevision() != expected) {
            throw ApiException.conflict("VERSION_CONFLICT", "The project draft has moved",
                    Map.of("baseRevision", expected, "currentRevision", locked.draftRevision()));
        }

        ChangeSetDetail cs = get(changeSetId);
        if (!Set.of("open", "in_review").contains(cs.status())) {
            throw ApiException.conflict("INVALID_STATE", "ChangeSet is not waiting for apply",
                    Map.of("status", cs.status()));
        }
        if (cs.baseRevision() != expected) {
            throw ApiException.conflict("VALIDATION_STALE", "ChangeSet base is not the current draft", null);
        }
        if (cs.candidateDigest() == null || cs.latestValidation() == null
                || !Set.of("warned", "passed").contains(cs.latestValidation().status())
                || !cs.candidateDigest().equals(cs.latestValidation().candidateDigest())) {
            throw ApiException.conflict("VALIDATION_STALE", "Run validate before apply", null);
        }

        Map<UUID, String> decisions = new HashMap<>();
        for (ApplyRequest.GroupDecision decision : request.groupDecisions()) {
            if (!Set.of("accepted", "rejected").contains(decision.decision())) {
                throw ApiException.unprocessable("INVALID_GROUP_DECISION",
                        "decision must be accepted or rejected", null);
            }
            if (decisions.put(decision.groupId(), decision.decision()) != null) {
                throw ApiException.badRequest("DUPLICATE_GROUP_DECISION", "A group was decided twice");
            }
        }
        Set<UUID> groupIds = new HashSet<>();
        for (ChangeSetDetail.AtomicGroup group : cs.atomicGroups()) {
            groupIds.add(group.id());
            if (!decisions.containsKey(group.id())) {
                throw ApiException.unprocessable("GROUP_DECISION_REQUIRED",
                        "Every atomic group needs a decision", Map.of("groupId", group.id()));
            }
        }
        if (!groupIds.containsAll(decisions.keySet())) {
            throw ApiException.badRequest("UNKNOWN_GROUP", "A decision references an unknown group");
        }

        List<UUID> accepted = new ArrayList<>();
        List<UUID> rejected = new ArrayList<>();
        for (ChangeSetDetail.AtomicGroup group : cs.atomicGroups()) {
            if ("accepted".equals(decisions.get(group.id()))) accepted.add(group.id());
            else rejected.add(group.id());
        }
        if (accepted.isEmpty()) {
            for (UUID group : rejected) {
                repository.updateDecisionState(workspace.tenantId(), changeSetId, group, "rejected");
            }
            repository.markRejected(workspace.tenantId(), changeSetId, workspace.actorId());
            return new ApplyResult(locked.draftRevision(), List.of(), rejected, List.of());
        }

        rejectLocked(cs.projectId(), cs.operations().stream().filter(op -> accepted.contains(op.groupId()))
                .map(op -> new ElementLockService.OperationTarget(op.artifactId(), op.path())).toList());
        Map<UUID, JsonNode> docs = new LinkedHashMap<>();
        for (ChangeSetDetail.Operation op : cs.operations()) {
            if (!accepted.contains(op.groupId())) continue;
            JsonNode current = docs.computeIfAbsent(op.artifactId(), id -> currentContent(id));
            docs.put(op.artifactId(), JsonPatch.apply(current, op.op(), op.path(), op.value()));
        }

        List<ApplyResult.ArtifactDigest> appliedArtifacts = new ArrayList<>();
        for (Map.Entry<UUID, JsonNode> entry : docs.entrySet()) {
            ArtifactDetail current = artifacts.findDetail(workspace.tenantId(), entry.getKey())
                    .orElseThrow(() -> ApiException.conflict("ARTIFACT_NOT_FOUND",
                            "Artifact disappeared during apply", null));
            int nextRevision = current.revisionNo() + 1;
            UUID revisionId = Ids.uuidv7();
            String content = writeJson(entry.getValue());
            String digest = CanonicalJson.sha256(entry.getValue());
            repository.insertArtifactRevision(workspace.tenantId(), revisionId, current.id(), nextRevision,
                    content, digest, changeSetId, workspace.actorId());
            boolean moved = repository.moveArtifactPointer(workspace.tenantId(), current.id(),
                    current.revisionId(), revisionId);
            if (!moved) {
                throw ApiException.conflict("VERSION_CONFLICT",
                        "Artifact pointer changed during apply", Map.of("artifactId", current.id()));
            }
            appliedArtifacts.add(new ApplyResult.ArtifactDigest(current.id(), revisionId, nextRevision, digest));
        }

        for (ChangeSetDetail.AtomicGroup group : cs.atomicGroups()) {
            repository.updateDecisionState(workspace.tenantId(), changeSetId, group.id(), decisions.get(group.id()));
        }
        if (!projects.bumpDraftRevision(workspace.tenantId(), cs.projectId(), expected)) {
            throw ApiException.conflict("VERSION_CONFLICT", "Project draft changed during apply", null);
        }
        repository.markApplied(workspace.tenantId(), changeSetId, workspace.actorId());
        long nextDraft = expected + 1;
        ArrayNode groupArray = json.createArrayNode();
        accepted.forEach(id -> groupArray.add(id.toString()));
        ObjectNode payload = json.createObjectNode();
        payload.put("changeSetId", changeSetId.toString());
        payload.put("revision", nextDraft);
        payload.set("appliedGroups", groupArray);
        if (MDC.get("traceId") != null) payload.put("traceId", MDC.get("traceId"));
        repository.insertOutbox(workspace.tenantId(), changeSetId, cs.projectId(), nextDraft, payload);
        repository.insertAudit(workspace.tenantId(), cs.projectId(), workspace.actorId(),
                "changeset.applied", changeSetId, nextDraft, MDC.get("traceId"));
        return new ApplyResult(nextDraft, accepted, rejected, appliedArtifacts);
    }

    private static List<ElementLockService.OperationTarget> targets(List<ChangeSetDetail.Operation> ops) {
        return ops.stream().map(op -> new ElementLockService.OperationTarget(op.artifactId(), op.path())).toList();
    }

    private void rejectLocked(UUID projectId, List<ElementLockService.OperationTarget> targets) {
        List<ElementLockService.LockView> conflicts = locks.conflicts(projectId, targets);
        if (!conflicts.isEmpty()) {
            throw ApiException.conflict("OBJECT_LOCKED", "An edited element is locked",
                    Map.of("locks", conflicts.stream().map(l -> Map.of("id", l.id().toString(), "artifactId",
                            l.artifactId().toString(), "path", l.elementPath())).toList()));
        }
    }

    private LayeredValidationService.Report withLockFindings(LayeredValidationService.Report report,
                                                              List<ElementLockService.LockView> conflicts) {
        if (conflicts.isEmpty()) return report;
        List<LayeredValidationService.GateFinding> findings = new ArrayList<>(report.findings());
        for (ElementLockService.LockView lock : conflicts) {
            findings.add(new LayeredValidationService.GateFinding("G3", "OBJECT_LOCKED", "blocker", "/operations",
                    "element is locked: " + lock.artifactId() + " " + lock.elementPath(), json.valueToTree(lock)));
        }
        Map<String, String> gates = new LinkedHashMap<>(report.gates());
        gates.put("G3", "blocked");
        return new LayeredValidationService.Report(false, "blocked", gates, findings);
    }

    private JsonNode currentContent(UUID artifactId) {
        return artifacts.findDetail(workspace.tenantId(), artifactId)
                .orElseThrow(() -> ApiException.unprocessable("ARTIFACT_NOT_FOUND",
                        "A referenced artifact does not exist", Map.of("artifactId", artifactId)))
                .content();
    }

    private String digestOf(ChangeSetDetail cs) {
        return CanonicalJson.sha256(json.valueToTree(cs.operations()));
    }

    private String digestOf(ChangeSetDetail cs, Map<UUID, JsonNode> docs) {
        ArrayNode rows = json.createArrayNode();
        docs.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getKey().toString()))
                .forEach(e -> {
                    ObjectNode row = json.createObjectNode();
                    row.put("artifactId", e.getKey().toString());
                    row.put("digest", CanonicalJson.sha256(e.getValue()));
                    rows.add(row);
                });
        ObjectNode root = json.createObjectNode();
        root.put("baseRevision", cs.baseRevision());
        root.set("documents", rows);
        return CanonicalJson.sha256(root);
    }

    private JsonNode gateJson(String status) {
        ObjectNode gates = json.createObjectNode();
        gates.put("G0", "blocked".equals(status) ? "blocked" : "passed");
        gates.put("G1", "blocked".equals(status) ? "skipped" : "passed");
        gates.put("G2", "skipped");
        gates.put("G3", "skipped");
        gates.put("G4", "skipped");
        return gates;
    }

    private long parseRevision(String ifMatch) {
        String value = ifMatch.trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() > 2) {
            value = value.substring(1, value.length() - 1);
        }
        if (!value.startsWith("rev-")) {
            throw ApiException.badRequest("INVALID_IF_MATCH", "If-Match must be a project revision quote");
        }
        try {
            return Long.parseLong(value.substring(4));
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("INVALID_IF_MATCH", "If-Match revision is not a number");
        }
    }

    private String writeJson(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize patched content", e);
        }
    }
}
