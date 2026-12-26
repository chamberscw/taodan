package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FormDesignValidatorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final FormDesignValidator validator = new FormDesignValidator();

    private String valid() {
        return """
                {"apiVersion":"loom.dev/v1","kind":"FormDef","spec":{
                 "title":"申请","dataEntity":"entity.application","fields":[
                   {"id":"field.reason","key":"reason","label":"申请说明","type":"textarea","required":true},
                   {"id":"field.kind","key":"kind","label":"类别","type":"select","required":true,
                    "options":[{"value":"a","label":"A"},{"value":"b","label":"B"}]}
                 ],"layout":{"sections":[{"id":"sec.main","title":"基本信息",
                    "fieldIds":["field.reason","field.kind"]}]},
                 "actions":[{"id":"act.submit","label":"提交","kind":"submit"}]}}""";
    }

    @Test
    void validFormPasses() throws Exception {
        assertThat(validator.validate(json.readTree(valid())).valid()).isTrue();
    }

    @Test
    void duplicatePlacementAndMissingOptionAreFindings() throws Exception {
        var doc = json.readTree(valid());
        ((com.fasterxml.jackson.databind.node.ArrayNode) doc.path("spec").path("layout").path("sections").get(0).path("fieldIds"))
                .add("field.reason");
        ((com.fasterxml.jackson.databind.node.ObjectNode) doc.path("spec").path("fields").get(1)).putArray("options");
        var result = validator.validate(doc);
        assertThat(result.findings()).extracting(FormDesignValidator.Finding::code)
                .contains("FORM_LAYOUT_FIELD_DUPLICATE", "FORM_SELECT_OPTIONS_REQUIRED");
    }
}
