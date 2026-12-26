package com.loomai.control.validation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** FR-04-02: simulate a stored TestCase against the current project IR; no side effects. */
@Service
public class TestSimulationService {
    public record SimulationResponse(UUID runId, UUID artifactId, UUID revisionId, String traceId,
                                     ProcessSimulationService.SimulationResult result) {}

    private final ProcessSimulationService simulation;
    private final ArtifactRepository artifacts;
    private final WorkspaceContext workspace;
    private final DSLContext db;
    private final ObjectMapper json;

    public TestSimulationService(ProcessSimulationService simulation, ArtifactRepository artifacts,
                                 WorkspaceContext workspace, DSLContext db, ObjectMapper json) {
        this.simulation = simulation; this.artifacts = artifacts; this.workspace = workspace; this.db = db; this.json = json;
    }

    @Transactional
    public SimulationResponse simulate(UUID testCaseArtifactId) {
        ArtifactDetail testCase = artifacts.findDetail(workspace.tenantId(), testCaseArtifactId)
                .orElseThrow(() -> ApiException.notFound("TEST_CASE_NOT_FOUND", "Test case artifact not found"));
        if (!"testcase".equals(testCase.kind())) throw ApiException.unprocessable("NOT_A_TEST_CASE", "Artifact is not a TestCase", null);
        List<ProcessSimulationService.Document> docs = artifacts.findAll(workspace.tenantId(), testCase.projectId()).stream()
                .map(s -> artifacts.findDetail(workspace.tenantId(), s.id()).orElseThrow())
                .map(d -> new ProcessSimulationService.Document(d.kind(), d.artifactKey(), d.content()))
                .toList();
        ProcessSimulationService.SimulationResult result = simulation.simulate(testCase.content(), docs);
        String trace = MDC.get("traceId");
        db.execute("insert ignore into control.test_simulation_run (id, tenant_id, project_id, test_case_artifact_id, "
                        + "test_case_revision_id, test_case_digest, ir_digest, status, clock_start, clock_end, dry_run, "
                        + "result, trace_id, created_by, created_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, current_timestamp(6))",
                Ids.binary(result.runId()), Ids.binary(workspace.tenantId()), Ids.binary(testCase.projectId()),
                Ids.binary(testCase.id()), Ids.binary(testCase.revisionId()), result.testCaseDigest(), result.irDigest(),
                result.status(), result.clockStart(), result.clockEnd(), jsonString(result), trace,
                Ids.binary(workspace.actorId()));
        return new SimulationResponse(result.runId(), testCase.id(), testCase.revisionId(), trace, result);
    }

    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
}
