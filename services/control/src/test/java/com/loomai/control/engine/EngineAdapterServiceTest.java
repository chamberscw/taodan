package com.loomai.control.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.lowcode.FormDesignValidator;
import com.loomai.control.lowcode.ProcessGraphValidator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EngineAdapterServiceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final EngineCapabilityRegistry registry = new EngineCapabilityRegistry();
    private final EngineAdapterService service = new EngineAdapterService(registry, json,
            new FormDesignValidator(), new ProcessGraphValidator(), null, null, null, null, null);

    private String validForm() {
        return """
                {"apiVersion":"loom.dev/v1","kind":"FormDef","spec":{
                  "title":"申请","dataEntity":"entity.application","fields":[
                    {"id":"field.reason","key":"reason","label":"申请说明","type":"textarea","required":true},
                    {"id":"field.kind","key":"kind","label":"类别","type":"select","required":true,
                     "options":[{"value":"a","label":"A"}]}
                  ],"layout":{"sections":[{"id":"sec.main","title":"基本信息",
                  "fieldIds":["field.reason","field.kind"]}]},
                  "actions":[{"id":"act.submit","label":"提交","kind":"submit"}]}}""";
    }

    @Test
    void registryDeclaresCapabilitiesInsteadOfGuessing() {
        assertThat(registry.list()).extracting(EngineCapabilityRegistry.Capability::engine)
                .containsExactly("form", "rule", "process", "view", "permission", "testcase");
        assertThat(registry.require("process").operations()).contains("validate", "compile")
                .doesNotContain("simulate");
    }

    @Test
    void compileIsDeterministic() throws Exception {
        var content = json.readTree(validForm());
        var first = service.compile("form", content);
        var second = service.compile("form", content);
        assertThat(first.bundleDigest()).isEqualTo(second.bundleDigest());
        assertThat(first.sourceDigest()).isEqualTo(second.sourceDigest());
        assertThat(first.bundle().at("/compiled/fields").size()).isEqualTo(2);
    }

    @Test
    void validationFindsUnknownFieldType() throws Exception {
        var content = json.readTree(validForm());
        ((com.fasterxml.jackson.databind.node.ObjectNode) content.path("spec").path("fields").get(0)).put("type", "boomerang");
        var result = service.validate("form", content);
        assertThat(result.valid()).isFalse();
        assertThat(result.findings()).extracting(EngineAdapterService.Finding::code)
                .contains("FORM_FIELD_TYPE_UNKNOWN");
        assertThat(result.sourceDigest()).hasSize(64);
    }

    @Test
    void unsupportedCapabilityIsAnExplicitStructuredError() {
        assertThatThrownBy(() -> service.validate("nope", json.createObjectNode()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException api = (ApiException) error;
                    assertThat(api.code()).isEqualTo("ENGINE_NOT_SUPPORTED");
                    assertThat(api.status().value()).isEqualTo(422);
                });
    }
}
