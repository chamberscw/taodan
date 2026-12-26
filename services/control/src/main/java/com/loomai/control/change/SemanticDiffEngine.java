package com.loomai.control.change;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.common.CanonicalJson;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic IR-aware diff. It never calls a model. Array elements are
 * aligned by a kind-specific stable identity instead of array index.
 */
@Component
public class SemanticDiffEngine {
    private record ListSpec(String path, String entityType, String identity) {}

    private List<ListSpec> lists(String kind) {
        return switch (kind) {
            case "form" -> List.of(
                    new ListSpec("fields", "field", "id"),
                    new ListSpec("layout.sections", "section", "id"),
                    new ListSpec("actions", "action", "id"));
            case "process" -> List.of(
                    new ListSpec("nodes", "node", "id"),
                    new ListSpec("flows", "flow", "id"),
                    new ListSpec("timers", "timer", "id"),
                    new ListSpec("variables", "variable", "key"));
            case "rule" -> List.of(
                    new ListSpec("inputs", "ruleInput", "key"),
                    new ListSpec("outputs", "ruleOutput", "key"),
                    new ListSpec("rows", "ruleRow", "id"));
            case "view" -> List.of(
                    new ListSpec("columns", "viewColumn", "fieldRef"),
                    new ListSpec("filters", "viewFilter", "id"),
                    new ListSpec("sort", "viewSort", "fieldRef"),
                    new ListSpec("rowActions", "viewAction", "id"),
                    new ListSpec("roleBindings", "roleBinding", "roleId"));
            case "permission" -> List.of(
                    new ListSpec("roles", "role", "id"),
                    new ListSpec("grants", "grant", "id"));
            default -> List.of();
        };
    }

    public Summary diff(String kind, JsonNode beforeBody, JsonNode afterBody) {
        JsonNode beforeSpec = beforeBody == null ? null : beforeBody.get("spec");
        JsonNode afterSpec = afterBody == null ? null : afterBody.get("spec");
        List<SemanticDiffView.Change> changes = new ArrayList<>();
        JsonNode beforeRoot = beforeSpec == null ? beforeBody : beforeSpec;
        JsonNode afterRoot = afterSpec == null ? afterBody : afterSpec;
        JsonNode before = beforeRoot == null ? com.fasterxml.jackson.databind.node.MissingNode.getInstance() : beforeRoot;
        JsonNode after = afterRoot == null ? com.fasterxml.jackson.databind.node.MissingNode.getInstance() : afterRoot;

        Set<String> handled = new HashSet<>();
        for (ListSpec spec : lists(kind)) {
            handled.add(spec.path());
            JsonNode beforeList = before.at("/" + spec.path().replace('.', '/'));
            JsonNode afterList = after.at("/" + spec.path().replace('.', '/'));
            diffList(spec, beforeList, afterList, changes);
        }
        // Any non-list property (titles, hitPolicy, layout title, appSpecRef ...)
        // is compared as a property-level semantic change.
        Set<String> allKeys = new HashSet<>();
        if (before.isObject()) before.fieldNames().forEachRemaining(allKeys::add);
        if (after.isObject()) after.fieldNames().forEachRemaining(allKeys::add);
        for (String key : allKeys.stream().sorted().toList()) {
            if (handled.contains(key)) continue;
            JsonNode b = before.get(key);
            JsonNode a = after.get(key);
            if (b == null || a == null || !b.equals(a)) {
                changes.add(new SemanticDiffView.Change(b == null ? "added" : a == null ? "removed" : "modified",
                        "property", key, key, "/spec/" + key, List.of(), b, a));
            }
        }
        // apiVersion/kind/appSpecRef live on the body envelope, not spec.
        if (beforeBody != null && afterBody != null) {
            for (String key : List.of("apiVersion", "kind", "appSpecRef")) {
                JsonNode b = beforeBody.get(key), a = afterBody.get(key);
                if (b == null ? a != null : !b.equals(a)) {
                    changes.add(new SemanticDiffView.Change(b == null ? "added" : a == null ? "removed" : "modified",
                            "envelope", key, key, "/" + key, List.of(), b, a));
                }
            }
        }
        return new Summary(changes, summary(changes));
    }

    private void diffList(ListSpec spec, JsonNode beforeList, JsonNode afterList,
                          List<SemanticDiffView.Change> changes) {
        if ((beforeList == null || beforeList.isMissingNode())
                && (afterList == null || afterList.isMissingNode())) return;
        Map<String, JsonNode> beforeById = identityMap(spec, beforeList);
        Map<String, JsonNode> afterById = identityMap(spec, afterList);
        if (beforeList != null && afterList != null && beforeList.isArray() && afterList.isArray()) {
            List<String> beforeOrder = new ArrayList<>(); beforeList.forEach(n -> beforeOrder.add(identity(spec, n)));
            List<String> afterOrder = new ArrayList<>(); afterList.forEach(n -> afterOrder.add(identity(spec, n)));
            if (beforeOrder.equals(afterOrder) && !beforeById.equals(afterById)) {
                // element values changed; ordering is equal, handled below
            } else if (!beforeOrder.equals(afterOrder) && new HashSet<>(beforeOrder).equals(new HashSet<>(afterOrder))) {
                changes.add(new SemanticDiffView.Change("reordered", spec.entityType(), spec.path(), spec.path(),
                        "/spec/" + spec.path().replace('.', '/'), List.of(), null, null));
            }
        }
        for (String id : sortedUnion(beforeById.keySet(), afterById.keySet())) {
            JsonNode b = beforeById.get(id), a = afterById.get(id);
            String path = "/spec/" + spec.path().replace('.', '/') + "/" + id;
            if (b == null) {
                changes.add(new SemanticDiffView.Change("added", spec.entityType(), id, label(a, id), path,
                        List.of(), null, a));
            } else if (a == null) {
                changes.add(new SemanticDiffView.Change("removed", spec.entityType(), id, label(b, id), path,
                        List.of(), b, null));
            } else if (!b.equals(a)) {
                List<String> fields = changedFields(b, a);
                changes.add(new SemanticDiffView.Change("modified", spec.entityType(), id, label(a, id), path,
                        fields, b, a));
            }
        }
    }

    private String identity(ListSpec spec, JsonNode item) {
        JsonNode id = item == null ? null : item.get(spec.identity());
        if (id != null && id.isTextual()) return id.asText();
        if (id != null && id.isValueNode()) return id.asText();
        throw new IllegalArgumentException("Missing stable identity " + spec.identity() + " in " + spec.path());
    }

    private Map<String, JsonNode> identityMap(ListSpec spec, JsonNode array) {
        Map<String, JsonNode> result = new LinkedHashMap<>();
        if (array == null || !array.isArray()) return result;
        for (JsonNode item : array) result.put(identity(spec, item), item);
        return result;
    }

    private List<String> sortedUnion(Set<String> a, Set<String> b) {
        Set<String> all = new HashSet<>(a); all.addAll(b);
        return all.stream().sorted().toList();
    }

    private String label(JsonNode node, String fallback) {
        if (node == null || !node.isObject()) return fallback;
        for (String key : List.of("label", "name", "title", "key")) {
            String value = node.path(key).asText("");
            if (!value.isBlank()) return value;
        }
        return fallback;
    }

    private List<String> changedFields(JsonNode before, JsonNode after) {
        if (!before.isObject() || !after.isObject()) return List.of();
        Set<String> keys = new HashSet<>();
        before.fieldNames().forEachRemaining(keys::add);
        after.fieldNames().forEachRemaining(keys::add);
        List<String> fields = new ArrayList<>();
        for (String key : keys.stream().sorted().toList()) {
            JsonNode a = before.get(key), b = after.get(key);
            if (a == null ? b != null : !a.equals(b)) fields.add(key);
        }
        return fields;
    }

    private String summary(List<SemanticDiffView.Change> changes) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SemanticDiffView.Change c : changes) counts.merge(c.changeType(), 1, Integer::sum);
        if (counts.isEmpty()) return "no semantic changes";
        return counts.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .reduce((a, b) -> a + ", " + b).orElse("no semantic changes");
    }

    public record Summary(List<SemanticDiffView.Change> changes, String text) {}
}
