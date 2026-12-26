package com.loomai.control.lowcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Period;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * G0/G1 structural checks for the ProcessDef subset in LMA-LC-010 §5.
 * This is deliberately not a BPMN executor; Flowable remains a later phase.
 */
@Component
public class ProcessGraphValidator {
    private static final Set<String> NODE_TYPES = Set.of("startEvent", "endEvent", "userTask", "exclusiveGateway");
    private static final Set<String> APPROVAL_MODES = Set.of("single", "all", "any", "ratio");

    public Result validate(JsonNode documentBody) {
        List<Finding> findings = new ArrayList<>();
        JsonNode spec = documentBody.get("spec");
        if (spec == null || !spec.isObject()) {
            findings.add(new Finding("G0", "PROCESS_SPEC_MISSING", "/spec", "ProcessDef.spec must be an object"));
            return new Result(false, findings);
        }
        if (spec.path("processKey").asText("").isBlank()) {
            findings.add(new Finding("G0", "PROCESS_KEY_REQUIRED", "/spec/processKey", "processKey is required"));
        }

        JsonNode nodes = spec.get("nodes");
        JsonNode flows = spec.get("flows");
        Map<String, JsonNode> nodeById = new HashMap<>();
        if (nodes == null || !nodes.isArray() || nodes.isEmpty()) {
            findings.add(new Finding("G0", "PROCESS_NODES_MISSING", "/spec/nodes", "nodes must be a non-empty array"));
        } else {
            if (nodes.size() > 15) {
                findings.add(new Finding("G1", "PROCESS_TOO_MANY_NODES", "/spec/nodes", "MVP allows at most 15 nodes"));
            }
            for (int i = 0; i < nodes.size(); i++) {
                JsonNode node = nodes.get(i);
                String id = node.path("id").asText("");
                String path = "/spec/nodes/" + i;
                if (id.isBlank()) {
                    findings.add(new Finding("G0", "NODE_ID_REQUIRED", path + "/id", "node id is required"));
                    continue;
                }
                if (nodeById.put(id, node) != null) {
                    findings.add(new Finding("G0", "NODE_ID_DUPLICATE", path + "/id", "duplicate node id " + id));
                }
                if (!NODE_TYPES.contains(node.path("type").asText())) {
                    findings.add(new Finding("G0", "NODE_TYPE_UNKNOWN", path + "/type",
                            "node type must be one of " + NODE_TYPES));
                }
                if ("userTask".equals(node.path("type").asText())) {
                    validateAssignment(node, path, findings);
                    validateApprovalMode(node, path, findings);
                }
            }
        }

        long startCount = nodes == null || !nodes.isArray() ? 0
                : countType(nodes, "startEvent");
        long endCount = nodes == null || !nodes.isArray() ? 0 : countType(nodes, "endEvent");
        if (startCount != 1) {
            findings.add(new Finding("G1", "PROCESS_START_COUNT", "/spec/nodes",
                    "exactly one startEvent is required, found " + startCount));
        }
        if (endCount < 1) {
            findings.add(new Finding("G1", "PROCESS_END_REQUIRED", "/spec/nodes", "at least one endEvent is required"));
        }

        Map<String, List<String>> outgoing = new HashMap<>();
        Map<String, List<String>> incoming = new HashMap<>();
        Set<String> flowIds = new HashSet<>();
        if (flows == null || !flows.isArray() || flows.size() < 2) {
            findings.add(new Finding("G0", "PROCESS_FLOWS_MISSING", "/spec/flows",
                    "flows must contain at least two edges"));
        } else {
            for (int i = 0; i < flows.size(); i++) {
                JsonNode flow = flows.get(i);
                String path = "/spec/flows/" + i;
                String id = flow.path("id").asText("");
                String from = flow.path("from").asText("");
                String to = flow.path("to").asText("");
                if (id.isBlank()) {
                    findings.add(new Finding("G0", "FLOW_ID_REQUIRED", path + "/id", "flow id is required"));
                } else if (!flowIds.add(id)) {
                    findings.add(new Finding("G0", "FLOW_ID_DUPLICATE", path + "/id", "duplicate flow id " + id));
                }
                if (!nodeById.containsKey(from) || !nodeById.containsKey(to)) {
                    findings.add(new Finding("G1", "FLOW_ENDPOINT_UNKNOWN", path,
                            "flow must reference existing nodes"));
                    continue;
                }
                outgoing.computeIfAbsent(from, x -> new ArrayList<>()).add(to);
                incoming.computeIfAbsent(to, x -> new ArrayList<>()).add(from);
            }
        }

        for (Map.Entry<String, JsonNode> e : nodeById.entrySet()) {
            String id = e.getKey();
            String type = e.getValue().path("type").asText();
            if ("startEvent".equals(type) && incoming.containsKey(id) && !incoming.get(id).isEmpty()) {
                findings.add(new Finding("G1", "START_HAS_INCOMING", "/spec/nodes",
                        "startEvent " + id + " must not have an incoming flow"));
            }
            if ("endEvent".equals(type) && outgoing.containsKey(id) && !outgoing.get(id).isEmpty()) {
                findings.add(new Finding("G1", "END_HAS_OUTGOING", "/spec/nodes",
                        "endEvent " + id + " must not have an outgoing flow"));
            }
        }

        Set<String> starts = new HashSet<>();
        Set<String> ends = new HashSet<>();
        if (nodes != null && nodes.isArray()) {
            for (JsonNode n : nodes) {
                if ("startEvent".equals(n.path("type").asText())) starts.add(n.path("id").asText());
                if ("endEvent".equals(n.path("type").asText())) ends.add(n.path("id").asText());
            }
        }
        if (!starts.isEmpty()) {
            Set<String> reachable = reachable(starts, outgoing);
            for (String id : nodeById.keySet()) {
                if (!reachable.contains(id)) {
                    findings.add(new Finding("G1", "PROCESS_UNREACHABLE", "/spec/nodes",
                            "node is not reachable from startEvent: " + id));
                }
            }
        }
        if (!ends.isEmpty() && !nodeById.isEmpty()) {
            Set<String> canReachEnd = reachable(ends, incoming);
            for (String id : nodeById.keySet()) {
                if (!canReachEnd.contains(id)) {
                    findings.add(new Finding("G1", "PROCESS_NO_EXIT_PATH", "/spec/nodes",
                            "node cannot reach any endEvent: " + id));
                }
            }
        }

        validateGateways(spec, nodeById, flows, findings);
        validateTimers(spec.get("timers"), nodeById, findings);
        return new Result(findings.isEmpty(), findings);
    }

    private void validateAssignment(JsonNode node, String path, List<Finding> findings) {
        JsonNode assignment = node.get("assignment");
        String kind = assignment == null ? "" : assignment.path("kind").asText("");
        if (!Set.of("user", "role", "initiator").contains(kind)) {
            findings.add(new Finding("G0", "TASK_ASSIGNMENT_INVALID", path + "/assignment",
                    "userTask.assignment.kind must be user | role | initiator"));
            return;
        }
        if ("user".equals(kind) && assignment.path("userId").asText("").isBlank()) {
            findings.add(new Finding("G0", "TASK_USER_REQUIRED", path + "/assignment/userId",
                    "kind=user requires userId"));
        }
        if ("role".equals(kind) && assignment.path("roleId").asText("").isBlank()) {
            findings.add(new Finding("G0", "TASK_ROLE_REQUIRED", path + "/assignment/roleId",
                    "kind=role requires roleId"));
        }
    }

    /** 会签/或签/比例会签：approvalMode 缺省即 single；多人模式只能挂在 role 分配上（按角色持有人生成多条待办）。 */
    private void validateApprovalMode(JsonNode node, String path, List<Finding> findings) {
        JsonNode modeNode = node.get("approvalMode");
        if (modeNode == null || modeNode.isNull()) return;
        String mode = modeNode.asText("");
        if (!APPROVAL_MODES.contains(mode)) {
            findings.add(new Finding("G0", "TASK_APPROVAL_MODE_INVALID", path + "/approvalMode",
                    "userTask.approvalMode must be single | all | any | ratio"));
            return;
        }
        if ("single".equals(mode)) return;
        String assigneeKind = node.path("assignment").path("kind").asText("");
        if (!"role".equals(assigneeKind)) {
            findings.add(new Finding("G0", "TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE", path + "/assignment",
                    "approvalMode " + mode + " requires assignment.kind=role; approvers come from role holders"));
        }
        if ("ratio".equals(mode)) {
            JsonNode required = node.get("requiredApprovals");
            if (required == null || !required.isIntegralNumber() || required.asInt() < 1) {
                findings.add(new Finding("G0", "TASK_APPROVAL_RATIO_INVALID", path + "/requiredApprovals",
                        "approvalMode=ratio requires requiredApprovals as a positive integer"));
            }
        }
    }

    private void validateGateways(JsonNode spec, Map<String, JsonNode> nodes, JsonNode flows, List<Finding> findings) {
        if (flows == null || !flows.isArray()) return;
        for (Map.Entry<String, JsonNode> e : nodes.entrySet()) {
            JsonNode node = e.getValue();
            if (!"exclusiveGateway".equals(node.path("type").asText())) continue;
            String id = e.getKey();
            List<JsonNode> outs = new ArrayList<>();
            for (JsonNode flow : flows) if (id.equals(flow.path("from").asText())) outs.add(flow);
            String defaultFlow = node.path("defaultFlow").asText("");
            JsonNode defaultNode = null;
            if (outs.size() < 2) {
                findings.add(new Finding("G1", "GATEWAY_NEEDS_TWO_OUTGOING", "/spec/nodes",
                        "exclusiveGateway " + id + " needs at least two outgoing flows"));
            }
            if (defaultFlow.isBlank()) {
                findings.add(new Finding("G1", "GATEWAY_DEFAULT_MISSING", "/spec/nodes",
                        "exclusiveGateway " + id + " needs defaultFlow"));
            } else {
                for (JsonNode flow : outs) {
                    if (defaultFlow.equals(flow.path("id").asText())) defaultNode = flow;
                }
                if (defaultNode == null) {
                    findings.add(new Finding("G1", "GATEWAY_DEFAULT_NOT_OUTGOING", "/spec/nodes",
                            "defaultFlow must reference an outgoing flow of " + id));
                }
            }
            for (JsonNode flow : outs) {
                boolean isDefault = defaultFlow.equals(flow.path("id").asText());
                if (isDefault && flow.hasNonNull("condition")) {
                    findings.add(new Finding("G2", "GATEWAY_DEFAULT_CONDITION", "/spec/flows",
                            "default flow must not have a condition"));
                }
                if (!isDefault && !flow.hasNonNull("condition")) {
                    findings.add(new Finding("G2", "GATEWAY_BRANCH_CONDITION_MISSING", "/spec/flows",
                            "non-default gateway branch needs a condition: " + flow.path("id").asText()));
                }
            }
        }
    }

    private void validateTimers(JsonNode timers, Map<String, JsonNode> nodes, List<Finding> findings) {
        if (timers == null || timers.isNull()) return;
        if (!timers.isArray()) {
            findings.add(new Finding("G0", "TIMERS_NOT_ARRAY", "/spec/timers", "timers must be an array"));
            return;
        }
        Map<String, Integer> perTask = new HashMap<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < timers.size(); i++) {
            JsonNode timer = timers.get(i);
            String path = "/spec/timers/" + i;
            String id = timer.path("id").asText("");
            if (id.isBlank() || !ids.add(id)) {
                findings.add(new Finding("G0", "TIMER_ID_INVALID", path + "/id", "timer id must be unique"));
            }
            String attachedTo = timer.path("attachedTo").asText("");
            JsonNode target = nodes.get(attachedTo);
            if (target == null || !"userTask".equals(target.path("type").asText())) {
                findings.add(new Finding("G1", "TIMER_NOT_ON_USERTASK", path + "/attachedTo",
                        "timer must be attached to a userTask"));
            } else if (perTask.merge(attachedTo, 1, Integer::sum) > 1) {
                findings.add(new Finding("G1", "TIMER_TOO_MANY", path, "each userTask has at most one timer"));
            }
            if (!positiveDuration(timer.path("duration").asText(""))) {
                findings.add(new Finding("G0", "TIMER_DURATION_INVALID", path + "/duration",
                        "duration must be a positive ISO 8601 duration"));
            }
        }
    }

    private boolean positiveDuration(String text) {
        if (text.isBlank()) return false;
        try {
            if (text.startsWith("P") && !text.startsWith("PT")) {
                Period p = Period.parse(text);
                return !p.isNegative() && !p.isZero();
            }
            Duration d = Duration.parse(text);
            return !d.isNegative() && !d.isZero();
        } catch (Exception e) {
            return false;
        }
    }

    private Set<String> reachable(Set<String> seeds, Map<String, List<String>> adjacency) {
        Set<String> seen = new HashSet<>(seeds);
        Queue<String> queue = new ArrayDeque<>(seeds);
        while (!queue.isEmpty()) {
            for (String next : adjacency.getOrDefault(queue.poll(), List.of())) {
                if (seen.add(next)) queue.add(next);
            }
        }
        return seen;
    }

    private long countType(JsonNode nodes, String type) {
        long count = 0;
        for (JsonNode n : nodes) if (type.equals(n.path("type").asText())) count++;
        return count;
    }

    public record Finding(String gate, String code, String path, String message) {}
    public record Result(boolean valid, List<Finding> findings) {}
}
