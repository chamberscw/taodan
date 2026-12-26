package com.loomai.control.validation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.loomai.control.lowcode.ConditionEvaluator;
import com.loomai.control.lowcode.RuleSetEvaluator;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProcessSimulationServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ProcessSimulationService service = new ProcessSimulationService(json,
            new RuleSetEvaluator(json, new ConditionEvaluator(json)), new ConditionEvaluator(json));

    private List<ProcessSimulationService.Document> seedDocs() throws Exception {
        Path root = Path.of("../..", "contracts", "fixtures", "v0.1");
        return List.of(
                new ProcessSimulationService.Document("form", "form.expense.purchase",
                        json.readTree(Files.readString(root.resolve("formdef.json")))),
                new ProcessSimulationService.Document("rule", "rule.threshold",
                        json.readTree(Files.readString(root.resolve("ruleset.json")))),
                new ProcessSimulationService.Document("process", "process.expense.purchase",
                        json.readTree(Files.readString(root.resolve("processdef.json")))));
    }

    @Test
    void seededBoundaryCaseRunsDryWithClockAndIdentity() throws Exception {
        JsonNode test = json.readTree(Files.readString(Path.of("../..", "contracts", "fixtures", "v0.1", "testcase.json")));
        var docs = new java.util.ArrayList<>(seedDocs());
        var result = service.simulate(test, docs);
        assertThat(result.status()).isEqualTo("passed");
        assertThat(result.dryRun()).isTrue();
        assertThat(result.variables()).containsEntry("requiresGm", true);
        assertThat(result.tasks()).extracting(ProcessSimulationService.Task::nodeId).containsExactly("manager_approval");
        assertThat(result.tasks().get(0).dueAt()).isEqualTo("2026-01-02T00:00:00Z");
        assertThat(result.clockStart()).isEqualTo("2026-01-01T00:00:00Z");
        assertThat(result.steps()).allMatch(s -> "passed".equals(s.status()));
        assertThat(service.simulate(test, docs).runId()).isEqualTo(result.runId());
    }

    @Test
    void unauthorizedIdentityCannotApproveTask() throws Exception {
        JsonNode test = json.readTree(Files.readString(Path.of("../..", "contracts", "fixtures", "v0.1", "testcase.json")));
        ((com.fasterxml.jackson.databind.node.ObjectNode) test.path("spec").path("identity")).putArray("roleIds");
        ((ArrayNode) test.path("spec").path("steps")).add(json.createObjectNode().put("action", "approveTask").put("nodeId", "manager_approval"));
        var result = service.simulate(test, seedDocs());
        assertThat(result.status()).isEqualTo("failed");
        assertThat(result.findings()).extracting(ProcessSimulationService.SimFinding::code)
                .contains("TEST_ACTOR_UNAUTHORIZED");
    }
}
