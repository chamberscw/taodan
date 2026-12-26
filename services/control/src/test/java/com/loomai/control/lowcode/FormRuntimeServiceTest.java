package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.WorkspaceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FormRuntimeServiceTest {
    private static final UUID TENANT = UUID.fromString("019b0000-0000-7000-8000-000000000001");
    private static final UUID ARTIFACT = UUID.fromString("019b1000-0000-7000-8000-000000000010");
    private final ObjectMapper json = new ObjectMapper();
    private FormRuntimeService runtime;

    @BeforeEach
    void setUp() throws Exception {
        ArtifactRepository repository = mock(ArtifactRepository.class);
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.tenantId()).thenReturn(TENANT);
        JsonNode content = json.readTree("""
                {"apiVersion":"loom.dev/v1","kind":"FormDef","spec":{"title":"T","dataEntity":"entity.x","fields":[
                  {"id":"f.amount","key":"amount","label":"Amount","type":"currency","required":true,
                   "validators":[{"expr":{"op":"gt","left":{"var":"form.amount"},"right":{"lit":"0.00"}},"message":"positive"}]},
                  {"id":"f.type","key":"type","label":"Type","type":"select","required":true,
                   "options":[{"value":"a","label":"A"},{"value":"b","label":"B"}]},
                  {"id":"f.note","key":"note","label":"Note","type":"text",
                   "requiredWhen":{"op":"gte","left":{"var":"form.amount"},"right":{"lit":"100000.00"}}}
                ]}}""");
        ArtifactDetail artifact = new ArtifactDetail(ARTIFACT, UUID.randomUUID(), "form", "form.t",
                UUID.randomUUID(), 1, "digest", content, Instant.now());
        when(repository.findDetail(any(), any())).thenReturn(Optional.of(artifact));
        runtime = new FormRuntimeService(repository, workspace, json,
                new ConditionEvaluator(json), new RuleSetEvaluator(json, new ConditionEvaluator(json)));
    }

    @Test
    void returnsValidStateAndRequiredWhen() {
        var valid = runtime.evaluate(ARTIFACT, new FormEvaluationRequest(
                Map.of("amount", "100.00", "type", "a"), Map.of(), null));
        assertThat(valid.valid()).isTrue();

        var conditional = runtime.evaluate(ARTIFACT, new FormEvaluationRequest(
                Map.of("amount", "100000.00", "type", "a"), Map.of(), null));
        assertThat(conditional.valid()).isFalse();
        assertThat(conditional.fields()).anySatisfy(field ->
                assertThat(field.errors()).contains("REQUIRED:note"));
    }

    @Test
    void reportsMissingRequiredFieldsAndOptionErrors() {
        var missing = runtime.evaluate(ARTIFACT, new FormEvaluationRequest(Map.of(), Map.of(), null));
        assertThat(missing.valid()).isFalse();
        var errors = missing.fields().stream().flatMap(field -> field.errors().stream()).toList();
        assertThat(errors).contains("REQUIRED:amount", "REQUIRED:type");

        var bad = runtime.evaluate(ARTIFACT, new FormEvaluationRequest(
                Map.of("amount", "100.00", "type", "z"), Map.of(), null));
        assertThat(bad.valid()).isFalse();
        assertThat(bad.fields()).anySatisfy(field -> assertThat(field.errors()).contains("OPTION_UNKNOWN:type"));
    }
}
