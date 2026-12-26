package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PermissionPolicy evaluator for the preview scope (LMA-LC-010 §7.2).
 * A matching grant still needs its rowFilter to pass; absence of any grant
 * denies. Field rules are merged with explicit none winning over read/write.
 */
@Component
public class PermissionEvaluator {
    private final ConditionEvaluator conditions;
    private final ObjectMapper json;

    public PermissionEvaluator(ConditionEvaluator conditions, ObjectMapper json) {
        this.conditions = conditions;
        this.json = json;
    }

    public PermissionEvaluationResult evaluate(JsonNode documentBody, PermissionCheckRequest request) {
        JsonNode spec = documentBody.get("spec");
        if (spec == null || !spec.isObject()) throw new IllegalArgumentException("PermissionPolicy.spec is missing");
        Set<String> roles = new LinkedHashSet<>();
        if (request.roleIds() != null) roles.addAll(request.roleIds());

        ObjectNode context = json.createObjectNode();
        context.set("record", json.valueToTree(request.record() == null ? Map.of() : request.record()));
        ObjectNode actor = json.createObjectNode();
        actor.put("id", request.actorId() == null ? "" : request.actorId());
        actor.put("departmentId", request.departmentId() == null ? "" : request.departmentId());
        ArrayNode roleArray = json.createArrayNode();
        roles.forEach(roleArray::add);
        actor.set("roleIds", roleArray);
        context.set("actor", actor);

        List<JsonNode> matchedGrants = new ArrayList<>();
        for (JsonNode grant : spec.path("grants")) {
            if (!roles.contains(grant.path("roleId").asText())) continue;
            JsonNode resource = grant.path("resource");
            if (!request.resourceKind().equals(resource.path("kind").asText())
                    || !request.resourceId().equals(resource.path("id").asText())) continue;
            if (!containsText(grant.path("actions"), request.action())) continue;
            if (grant.has("rowFilter") && !conditionPasses(grant.get("rowFilter"), context)) continue;
            matchedGrants.add(grant);
        }
        if (matchedGrants.isEmpty()) {
            return new PermissionEvaluationResult(false, List.of(), Map.of(), Map.of());
        }

        Map<String, String> access = new LinkedHashMap<>();
        Map<String, String> masks = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>();
        for (JsonNode grant : matchedGrants) {
            ids.add(grant.path("id").asText());
            for (JsonNode rule : grant.path("fieldRules")) {
                String field = rule.path("fieldRef").asText();
                String ruleAccess = rule.path("access").asText("read");
                access.put(field, mergeAccess(access.get(field), ruleAccess));
                if (rule.has("mask")) masks.put(field, rule.get("mask").asText());
            }
        }
        return new PermissionEvaluationResult(true, ids, access, masks);
    }

    private boolean conditionPasses(JsonNode expr, ObjectNode context) {
        try {
            return conditions.test(expr, context);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private String mergeAccess(String existing, String incoming) {
        if (existing == null) return incoming;
        if ("none".equals(existing) || "none".equals(incoming)) return "none";
        if ("write".equals(existing) || "write".equals(incoming)) return "write";
        return "read";
    }

    private boolean containsText(JsonNode array, String value) {
        if (array == null || !array.isArray() || value == null) return false;
        for (JsonNode node : array) if (value.equals(node.asText())) return true;
        return false;
    }
}
