package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * LMA-LC-011 transactional projection. Source of truth remains
 * control.artifact_revision.content; this service only rebuilds the
 * lowcode.* read model for a particular accepted revision. It is idempotent
 * by deleting the previous projection for that revision_id and reinserting
 * the complete tree in one transaction.
 */
@Service
public class LowcodeProjector {
    private final DSLContext db;
    private final ObjectMapper json;

    public LowcodeProjector(DSLContext db, ObjectMapper json) { this.db = db; this.json = json; }

    @Transactional
    public boolean projectRevision(UUID tenantId, UUID revisionId) {
        Record r = db.fetchOne("select r.id, r.artifact_id, r.revision_no, r.content, r.digest, a.project_id, a.kind, a.artifact_key "
                + "from control.artifact_revision r join control.artifact a on a.id = r.artifact_id and a.tenant_id = r.tenant_id "
                + "where r.tenant_id = ? and r.id = ?", Ids.binary(tenantId), Ids.binary(revisionId));
        if (r == null) return false;
        JsonNode content = parse(r.get("content", String.class));
        String kind = r.get("kind", String.class);
        UUID artifactId = Ids.fromBytes(r.get("artifact_id", byte[].class));
        UUID projectId = Ids.fromBytes(r.get("project_id", byte[].class));
        db.execute("delete from lowcode.lc_projection where tenant_id = ? and revision_id = ?", Ids.binary(tenantId), Ids.binary(revisionId));
        db.execute("insert into lowcode.lc_projection (revision_id, tenant_id, project_id, artifact_id, artifact_key, "
                        + "artifact_revision_no, kind, digest, schema_version, status, built_at) values (?, ?, ?, ?, ?, ?, ?, ?, 'lc-v1', 'ready', current_timestamp(6))",
                Ids.binary(revisionId), Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(artifactId),
                r.get("artifact_key", String.class), r.get("revision_no", Integer.class), kind, r.get("digest", String.class));
        JsonNode spec = content.path("spec");
        switch (kind) {
            case "form" -> form(tenantId, revisionId, spec);
            case "process" -> process(tenantId, revisionId, spec);
            case "rule" -> rule(tenantId, revisionId, spec);
            case "view" -> view(tenantId, revisionId, spec);
            case "permission" -> permission(tenantId, revisionId, spec);
            case "testcase" -> testcase(tenantId, revisionId, spec);
            default -> throw new IllegalStateException("Unknown artifact kind " + kind);
        }
        return true;
    }

    private void form(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_form (revision_id, tenant_id, title, data_entity_ref, permission_policy_refs) values (?, ?, ?, ?, ?)",
                Ids.binary(rev), Ids.binary(tenant), required(spec, "title"), required(spec, "dataEntity"), jsonOrNull(spec.get("permissionPolicyRefs")));
        JsonNode sections = spec.path("layout").path("sections");
        int ordinal = 0;
        List<Object[]> sectionRows = new ArrayList<>();
        for (JsonNode section : sections) {
            ordinal++;
            sectionRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), required(section, "id"), ordinal, required(section, "title"),
                    json(section.path("fieldIds"))});
        }
        batch("insert into lowcode.lc_form_section (revision_id, tenant_id, section_id, ordinal, title, field_ids) values (?, ?, ?, ?, ?, ?)", sectionRows);
        int i = 0;
        List<Object[]> fieldRows = new ArrayList<>(), validatorRows = new ArrayList<>();
        for (JsonNode field : spec.path("fields")) {
            i++;
            String fieldId = required(field, "id");
            fieldRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), fieldId, required(field, "key"), i, required(field, "label"),
                    required(field, "type"), bool(field, "required"), bool(field, "multiple"),
                    jsonOrNull(field.has("defaultValue") ? field.get("defaultValue") : field.get("default")),
                    text(field, "placeholder"), text(field, "helpText"), text(field, "min"), text(field, "max"),
                    intOrNull(field, "minLength"), intOrNull(field, "maxLength"), text(field, "pattern"), text(field, "currency"),
                    jsonOrNull(field.get("options")), jsonOrNull(field.get("accept")), intOrNull(field, "maxFiles"),
                    intOrNull(field, "maxSizeMb"), jsonOrNull(field.get("visibleWhen")), jsonOrNull(field.get("readOnlyWhen")),
                    jsonOrNull(field.get("requiredWhen")), jsonOrNull(field.get("provenance"))});
            int v = 0;
            for (JsonNode validator : field.path("validators")) {
                v++;
                String expr = jsonOrNull(validator.get("expr"));
                String ruleRef = text(validator, "ruleRef");
                String id = text(validator, "id");
                if (expr == null && ruleRef == null) continue; // malformed accepted extra; the DB check protects this invariant
                validatorRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), fieldId,
                        id == null || id.isBlank() ? fieldId + ".validator." + v : id, v, ruleRef, expr,
                        textOrDefault(validator, "message", "校验失败"), text(validator, "code")});
            }
        }
        batch("insert into lowcode.lc_form_field (revision_id, tenant_id, field_id, field_key, ordinal, label, field_type, "
                + "required, multiple, default_value, placeholder, help_text, min_value, max_value, min_length, max_length, "
                + "pattern, currency, options, accept, max_files, max_size_mb, visible_when, read_only_when, required_when, provenance) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", fieldRows);
        batch("insert into lowcode.lc_form_field_validator (revision_id, tenant_id, field_id, validator_id, ordinal, rule_ref, expr, message, code) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)", validatorRows);
        int a = 0;
        List<Object[]> actionRows = new ArrayList<>();
        for (JsonNode action : spec.path("actions")) {
            a++;
            actionRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), required(action, "id"), a,
                    required(action, "label"), required(action, "kind"), jsonOrNull(action.get("visibleWhen")), text(action, "confirmText")});
        }
        batch("insert into lowcode.lc_form_action (revision_id, tenant_id, action_id, ordinal, label, action_kind, visible_when, confirm_text) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?)", actionRows);
    }

    private void process(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_process (revision_id, tenant_id, process_key, variables) values (?, ?, ?, ?)",
                Ids.binary(rev), Ids.binary(tenant), required(spec, "processKey"), jsonOrNull(spec.get("variables")));
        int i = 0;
        List<Object[]> nodeRows = new ArrayList<>(), flowRows = new ArrayList<>(), timerRows = new ArrayList<>();
        for (JsonNode node : spec.path("nodes")) {
            i++;
            JsonNode assignment = node.path("assignment");
            String kind = text(assignment, "kind");
            UUID user = uuidOrNull(text(assignment, "userId"));
            nodeRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), required(node, "id"), i, required(node, "type"), text(node, "name"),
                    kind, user == null ? null : Ids.binary(user), text(assignment, "roleId"), text(node, "formRef"), text(node, "defaultFlow")});
        }
        batch("insert into lowcode.lc_process_node (revision_id, tenant_id, node_id, ordinal, node_type, name, assignment_kind, "
                + "assignment_user_id, assignment_role_id, form_ref, default_flow_id) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", nodeRows);
        i = 0;
        for (JsonNode flow : spec.path("flows")) {
            i++;
            flowRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), required(flow, "id"), i, required(flow, "from"), required(flow, "to"), jsonOrNull(flow.get("condition"))});
        }
        batch("insert into lowcode.lc_process_flow (revision_id, tenant_id, flow_id, ordinal, from_node_id, to_node_id, `condition`) values (?, ?, ?, ?, ?, ?, ?)", flowRows);
        i = 0;
        for (JsonNode timer : spec.path("timers")) {
            i++;
            timerRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), required(timer, "id"), i, required(timer, "attachedTo"), required(timer, "duration")});
        }
        batch("insert into lowcode.lc_process_timer (revision_id, tenant_id, timer_id, ordinal, attached_to_node_id, duration) values (?, ?, ?, ?, ?, ?)", timerRows);
    }

    private void rule(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_rule_set (revision_id, tenant_id, name, hit_policy, expression) values (?, ?, ?, ?, ?)",
                Ids.binary(rev), Ids.binary(tenant), required(spec, "name"), required(spec, "hitPolicy"), jsonOrNull(spec.get("expression")));
        int i = 0;
        List<Object[]> inputRows = new ArrayList<>(), outputRows = new ArrayList<>(), rowRows = new ArrayList<>(), conditionRows = new ArrayList<>();
        for (JsonNode input : spec.path("inputs")) {
            i++;
            String key = required(input, "key");
            inputRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), key, i, textOrDefault(input, "label", key), required(input, "type"), textOrDefault(input, "fieldRef", key)});
        }
        batch("insert into lowcode.lc_rule_input (revision_id, tenant_id, input_key, ordinal, label, value_type, field_ref) values (?, ?, ?, ?, ?, ?, ?)", inputRows);
        i = 0;
        for (JsonNode output : spec.path("outputs")) {
            i++;
            String key = required(output, "key");
            outputRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), key, i, textOrDefault(output, "label", key), required(output, "type")});
        }
        batch("insert into lowcode.lc_rule_output (revision_id, tenant_id, output_key, ordinal, label, value_type) values (?, ?, ?, ?, ?, ?)", outputRows);
        i = 0;
        for (JsonNode row : spec.path("rows")) {
            i++;
            String rowId = required(row, "id");
            rowRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), rowId, i, text(row, "note"), json(row.path("outcomes"))});
            for (JsonNode condition : row.path("conditions")) {
                conditionRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), rowId, required(condition, "input"), required(condition, "op"), jsonOrNull(condition.get("value"))});
            }
        }
        batch("insert into lowcode.lc_rule_row (revision_id, tenant_id, row_id, ordinal, note, outcomes) values (?, ?, ?, ?, ?, ?)", rowRows);
        batch("insert into lowcode.lc_rule_condition (revision_id, tenant_id, row_id, input_key, op, value) values (?, ?, ?, ?, ?, ?)", conditionRows);
    }

    private void view(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_view (revision_id, tenant_id, title, view_kind, data_entity_ref, filters, sorts, row_actions, role_bindings) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)", Ids.binary(rev), Ids.binary(tenant), required(spec, "title"), required(spec, "kind"),
                required(spec.path("dataSource"), "entityId"), jsonOrNull(spec.get("filters")), jsonOrNull(spec.get("sort")),
                jsonOrNull(spec.get("rowActions")), jsonOrNull(spec.get("roleBindings")));
        int i = 0;
        List<Object[]> columnRows = new ArrayList<>();
        for (JsonNode column : spec.path("columns")) {
            i++;
            columnRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), i, required(column, "fieldRef"), text(column, "label"), intOrNull(column, "width"),
                    text(column, "format"), bool(column, "sortable"), text(column, "mask")});
        }
        batch("insert into lowcode.lc_view_column (revision_id, tenant_id, ordinal, field_ref, label, width, format, sortable, mask) values (?, ?, ?, ?, ?, ?, ?, ?, ?)", columnRows);
    }

    private void permission(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_permission_policy (revision_id, tenant_id, roles, grants) values (?, ?, ?, ?)",
                Ids.binary(rev), Ids.binary(tenant), json(spec.path("roles")), json(spec.path("grants")));
    }

    private void testcase(UUID tenant, UUID rev, JsonNode spec) {
        db.execute("insert into lowcode.lc_test_case (revision_id, tenant_id, test_case_id, name, test_kind, identity, input, clock, requirement_refs, expect) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Ids.binary(rev), Ids.binary(tenant), required(spec, "id"),
                required(spec, "name"), required(spec, "kind"), json(spec.path("identity")), json(spec.path("input")),
                dateTime(text(spec, "clock")), json(spec.path("requirementRefs")), json(spec.path("expect")));
        int i = 0;
        List<Object[]> stepRows = new ArrayList<>();
        for (JsonNode step : spec.path("steps")) {
            i++;
            String stepId = text(step, "id");
            if (stepId == null || stepId.isBlank()) stepId = "step." + i;
            stepRows.add(new Object[]{Ids.binary(rev), Ids.binary(tenant), stepId, i, required(step, "action"),
                    jsonOrNull(step.get("actor")), text(step, "nodeId"), text(step, "formRef"), jsonOrNull(step.get("data")), text(step, "advanceTime")});
        }
        batch("insert into lowcode.lc_test_step (revision_id, tenant_id, step_id, ordinal, action_kind, actor, node_id, form_ref, data, duration) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", stepRows);
    }

    /** One JDBC batch round trip per child table instead of one execute per row. */
    private void batch(String sql, List<Object[]> rows) {
        if (rows.isEmpty()) return;
        db.batch(sql, rows.toArray(Object[][]::new)).execute();
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (Exception e) { throw new IllegalStateException("Invalid artifact revision JSON", e); }
    }
    private String json(JsonNode n) { return jsonOrNull(n) == null ? "null" : jsonOrNull(n); }
    private String jsonOrNull(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        try { return json.writeValueAsString(n); } catch (Exception e) { throw new IllegalStateException(e); }
    }
    private String required(JsonNode n, String field) {
        String value = text(n, field);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing required IR field " + field);
        return value;
    }
    private String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }
    private String textOrDefault(JsonNode n, String field, String fallback) {
        String v = text(n, field); return v == null || v.isBlank() ? fallback : v;
    }
    private boolean bool(JsonNode n, String field) { return n != null && n.path(field).asBoolean(false); }
    private Integer intOrNull(JsonNode n, String field) { return n != null && n.hasNonNull(field) ? n.get(field).asInt() : null; }
    private UUID uuidOrNull(String value) { if (value == null || value.isBlank()) return null; try { return UUID.fromString(value); } catch (IllegalArgumentException e) { return null; } }
    private LocalDateTime dateTime(String value) {
        if (value == null || value.isBlank()) return null;
        try { return Instant.parse(value).atOffset(ZoneOffset.UTC).toLocalDateTime(); } catch (RuntimeException ignored) { }
        try { return OffsetDateTime.parse(value).atZoneSameInstant(ZoneOffset.UTC).toLocalDateTime(); } catch (RuntimeException ignored) { }
        try { return LocalDateTime.parse(value); } catch (RuntimeException e) { throw new IllegalStateException("Invalid test clock: " + value, e); }
    }
}
