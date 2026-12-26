package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** G0/G1 structural gate for the form designer (FR-03-01). */
@Component
public class FormDesignValidator {
    private static final Set<String> TYPES = Set.of(
            "text", "textarea", "number", "currency", "date", "select", "user", "department", "attachment");
    private static final Set<String> ACTIONS = Set.of("submit", "save", "withdraw");

    public Result validate(JsonNode content) {
        List<Finding> findings = new ArrayList<>();
        if (content == null || !content.isObject()) {
            findings.add(new Finding("G0", "FORM_CONTENT_INVALID", "/", "FormDef content must be an object"));
            return new Result(false, findings);
        }
        if (!"FormDef".equals(content.path("kind").asText())) {
            findings.add(new Finding("G0", "FORM_KIND_INVALID", "/kind", "kind must be FormDef"));
        }
        if (!"loom.dev/v1".equals(content.path("apiVersion").asText())) {
            findings.add(new Finding("G0", "FORM_APIVERSION_INVALID", "/apiVersion", "apiVersion must be loom.dev/v1"));
        }
        JsonNode spec = content.get("spec");
        if (spec == null || !spec.isObject()) {
            findings.add(new Finding("G0", "FORM_SPEC_MISSING", "/spec", "spec must be an object"));
            return new Result(false, findings);
        }
        if (spec.path("title").asText("").isBlank()) {
            findings.add(new Finding("G0", "FORM_TITLE_REQUIRED", "/spec/title", "title is required"));
        }
        if (spec.path("dataEntity").asText("").isBlank()) {
            findings.add(new Finding("G0", "FORM_DATA_ENTITY_REQUIRED", "/spec/dataEntity", "dataEntity is required"));
        }
        JsonNode fields = spec.get("fields");
        Set<String> fieldIds = new HashSet<>();
        Set<String> fieldKeys = new HashSet<>();
        if (fields == null || !fields.isArray() || fields.isEmpty()) {
            findings.add(new Finding("G0", "FORM_FIELDS_REQUIRED", "/spec/fields", "at least one field is required"));
        } else {
            for (int i = 0; i < fields.size(); i++) {
                JsonNode field = fields.get(i);
                String path = "/spec/fields/" + i;
                String id = field.path("id").asText("");
                String key = field.path("key").asText("");
                String label = field.path("label").asText("");
                String type = field.path("type").asText("");
                if (id.isBlank()) findings.add(new Finding("G0", "FORM_FIELD_ID_REQUIRED", path + "/id", "field id is required"));
                else if (!fieldIds.add(id)) findings.add(new Finding("G0", "FORM_FIELD_ID_DUPLICATE", path + "/id", "duplicate field id " + id));
                if (!key.matches("^[a-z][a-zA-Z0-9_]*$")) findings.add(new Finding("G0", "FORM_FIELD_KEY_INVALID", path + "/key", "key must match ^[a-z][a-zA-Z0-9_]*$"));
                else if (!fieldKeys.add(key)) findings.add(new Finding("G0", "FORM_FIELD_KEY_DUPLICATE", path + "/key", "duplicate field key " + key));
                if (label.isBlank()) findings.add(new Finding("G0", "FORM_FIELD_LABEL_REQUIRED", path + "/label", "field label is required"));
                if (!TYPES.contains(type)) findings.add(new Finding("G0", "FORM_FIELD_TYPE_UNKNOWN", path + "/type", "unknown field type " + type));
                if ("select".equals(type)) validateOptions(field, path, findings);
            }
        }
        validateLayout(spec.get("layout"), fieldIds, findings);
        JsonNode actions = spec.get("actions");
        Set<String> actionKinds = new HashSet<>();
        if (actions == null || !actions.isArray() || actions.isEmpty()) {
            findings.add(new Finding("G0", "FORM_ACTIONS_REQUIRED", "/spec/actions", "at least one action is required"));
        } else {
            for (int i = 0; i < actions.size(); i++) {
                JsonNode action = actions.get(i);
                String kind = action.path("kind").asText("");
                if (action.path("id").asText("").isBlank()) findings.add(new Finding("G0", "FORM_ACTION_ID_REQUIRED", "/spec/actions/" + i + "/id", "action id is required"));
                if (action.path("label").asText("").isBlank()) findings.add(new Finding("G0", "FORM_ACTION_LABEL_REQUIRED", "/spec/actions/" + i + "/label", "action label is required"));
                if (!ACTIONS.contains(kind)) findings.add(new Finding("G0", "FORM_ACTION_KIND_UNKNOWN", "/spec/actions/" + i + "/kind", "unknown action kind " + kind));
                else if (!actionKinds.add(kind)) findings.add(new Finding("G0", "FORM_ACTION_KIND_DUPLICATE", "/spec/actions/" + i + "/kind", "action kinds must be unique"));
            }
        }
        return new Result(findings.isEmpty(), findings);
    }

    private void validateOptions(JsonNode field, String path, List<Finding> findings) {
        JsonNode options = field.get("options");
        if (options == null || !options.isArray() || options.isEmpty()) {
            findings.add(new Finding("G0", "FORM_SELECT_OPTIONS_REQUIRED", path + "/options", "select needs at least one option"));
            return;
        }
        Set<String> values = new HashSet<>();
        for (int i = 0; i < options.size(); i++) {
            JsonNode option = options.get(i);
            String value = option.path("value").asText("");
            if (value.isBlank()) findings.add(new Finding("G0", "FORM_OPTION_VALUE_REQUIRED", path + "/options/" + i, "option value is required"));
            else if (!values.add(value)) findings.add(new Finding("G0", "FORM_OPTION_VALUE_DUPLICATE", path + "/options/" + i + "/value", "duplicate option value " + value));
            if (option.path("label").asText("").isBlank()) findings.add(new Finding("G0", "FORM_OPTION_LABEL_REQUIRED", path + "/options/" + i + "/label", "option label is required"));
        }
    }

    private void validateLayout(JsonNode layout, Set<String> fieldIds, List<Finding> findings) {
        JsonNode sections = layout == null ? null : layout.get("sections");
        if (sections == null || !sections.isArray() || sections.isEmpty()) {
            findings.add(new Finding("G0", "FORM_LAYOUT_REQUIRED", "/spec/layout/sections", "at least one section is required"));
            return;
        }
        Set<String> sectionIds = new HashSet<>();
        Set<String> placed = new HashSet<>();
        for (int i = 0; i < sections.size(); i++) {
            JsonNode section = sections.get(i);
            String path = "/spec/layout/sections/" + i;
            if (section.path("title").asText("").isBlank()) findings.add(new Finding("G0", "FORM_SECTION_TITLE_REQUIRED", path + "/title", "section title is required"));
            String sid = section.path("id").asText("");
            if (sid.isBlank()) findings.add(new Finding("G0", "FORM_SECTION_ID_REQUIRED", path + "/id", "section id is required"));
            else if (!sectionIds.add(sid)) findings.add(new Finding("G0", "FORM_SECTION_ID_DUPLICATE", path + "/id", "duplicate section id " + sid));
            for (JsonNode fieldIdNode : section.path("fieldIds")) {
                String fieldId = fieldIdNode.asText();
                if (!fieldIds.contains(fieldId)) findings.add(new Finding("G1", "FORM_LAYOUT_FIELD_UNKNOWN", path + "/fieldIds", "unknown field " + fieldId));
                else if (!placed.add(fieldId)) findings.add(new Finding("G1", "FORM_LAYOUT_FIELD_DUPLICATE", path + "/fieldIds", "field placed more than once: " + fieldId));
            }
        }
        for (String id : fieldIds) {
            if (!placed.contains(id)) findings.add(new Finding("G1", "FORM_LAYOUT_FIELD_MISSING", "/spec/layout/sections", "field not placed in layout: " + id));
        }
    }

    public record Finding(String gate, String code, String path, String message) {}
    public record Result(boolean valid, List<Finding> findings) {}
}
