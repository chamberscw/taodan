package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.WorkspaceContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LowcodeProcessValidationControllerTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void projectFormFieldIsAcceptedEvenWhenNoNodeBindsFormRef() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        ArtifactRepository artifacts = mock(ArtifactRepository.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(tenantId);

        JsonNode formContent = json.readTree("""
                {"kind":"FormDef","spec":{"fields":[{"key":"amount","type":"currency"},{"key":"reason","type":"text"}]}}
                """);
        ArtifactDetail form = new ArtifactDetail(UUID.randomUUID(), projectId, "form", "form.expense",
                UUID.randomUUID(), 1, "digest", formContent, Instant.now());
        when(artifacts.findAllDetails(tenantId, projectId)).thenReturn(List.of(form));

        LowcodeRuntimeController controller = new LowcodeRuntimeController(
                artifacts, workspace, null, null, new ProcessGraphValidator(), mock(PermissionEvaluator.class),
                null, new ProcessDesignValidator(new ProcessGraphValidator()));

        // Gateway directly after startEvent (no formRef on start, no formRef on tasks): runtime conditionContext
        // still exposes form.amount from the project forms snapshot, so G2 must accept it.
        JsonNode doc = json.readTree("""
                {"kind":"ProcessDef","spec":{"processKey":"expense.flow","nodes":[
                  {"id":"start","type":"startEvent"},
                  {"id":"gate","type":"exclusiveGateway","defaultFlow":"no_gm"},
                  {"id":"gm","type":"userTask","assignment":{"kind":"role","roleId":"role.gm"}},
                  {"id":"end","type":"endEvent"}],
                 "flows":[
                  {"id":"f1","from":"start","to":"gate"},
                  {"id":"f2","from":"gate","to":"gm","condition":{"op":"gte","left":{"var":"form.amount"},"right":{"lit":"50000"}}},
                  {"id":"no_gm","from":"gate","to":"end"},
                  {"id":"f4","from":"gm","to":"end"}],
                 "variables":[]}}
                """);

        ProcessDesignValidator.Result result = controller.validateProcessContent(projectId, doc);
        assertThat(result.valid()).as(String.valueOf(result.findings())).isTrue();

        JsonNode badDoc = doc.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) badDoc.at("/spec/flows/1/condition/left")).put("var", "form.unknownField");
        ProcessDesignValidator.Result unknown = controller.validateProcessContent(projectId, badDoc);
        assertThat(unknown.valid()).isFalse();
        assertThat(unknown.findings().get(0).message()).contains("条件变量「form.unknownField」");
    }
}
