package com.loomai.control.collaboration;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.change.ChangeSetDetail;
import com.loomai.control.change.ChangeSetService;
import com.loomai.control.change.CreateChangeSetRequest;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.JsonPatch;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * FR-03-04 deterministic local-edit assistant (no model). It understands a
 * small, explicit set of field/node/view/rule instructions and returns a
 * proposal. A suggestion never writes an artifact: accept creates an H2
 * ChangeSet at the current project draft revision. If the base digest moved,
 * the suggestion becomes stale and cannot be accepted.
 */
@Service
public class LocalSuggestionService {
    public record CreateRequest(UUID artifactId, String selectionPath, String instruction) {}
    public record SuggestedOperation(String op, String path, JsonNode value) {}
    public record SuggestionView(UUID id, UUID projectId, UUID artifactId, String selectionPath, String instruction,
                                 String status, String title, String rationale, String impact, String risk,
                                 List<SuggestedOperation> operations, JsonNode before, JsonNode after,
                                 String baseDigest, String currentDigest, UUID changeSetId,
                                 Instant createdAt) {}
    public record AcceptResult(SuggestionView suggestion, ChangeSetDetail changeSet) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ArtifactRepository artifacts;
    private final ProjectService projects;
    private final ChangeSetService changes;
    private final AuditTrailService audit;

    public LocalSuggestionService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                                  ArtifactRepository artifacts, ProjectService projects,
                                  ChangeSetService changes, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.artifacts = artifacts;
        this.projects = projects; this.changes = changes; this.audit = audit;
    }

    @Transactional
    public SuggestionView create(UUID artifactId, CreateRequest request) {
        ArtifactDetail artifact = artifacts.findDetail(workspace.tenantId(), artifactId)
                .orElseThrow(() -> ApiException.notFound("ARTIFACT_NOT_FOUND", "Artifact not found"));
        if (request == null || request.instruction() == null || request.instruction().isBlank())
            throw ApiException.badRequest("INSTRUCTION_REQUIRED", "instruction is required");
        String path = request.selectionPath() == null || request.selectionPath().isBlank() ? "/spec" : request.selectionPath();
        if (!path.startsWith("/")) throw ApiException.unprocessable("INVALID_POINTER", "selectionPath must be a JSON Pointer", null);
        Resolution target = resolve(artifact.content(), path);
        if (target == null) throw ApiException.unprocessable("SELECTION_NOT_FOUND", "selectionPath does not resolve in the artifact", Map.of("selectionPath", path));
        List<SuggestedOperation> operations = propose(artifact, target, request.instruction().trim());
        if (operations.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUGGESTION_UNSUPPORTED",
                    "No deterministic local edit matched this instruction. Try: 必填 / 非必填 / 标签改为 ... / 名称改为 ... / 审批人改为 role.xxx / 阈值改为 ... / 命中策略改为 first.",
                    false, Map.of("selectionPath", path));
        }
        JsonNode after = applyAll(artifact.content(), operations);
        List<JsonNode> beforeValues = new ArrayList<>();
        for (SuggestedOperation op : operations) beforeValues.add(readValue(artifact.content(), op.path()));
        List<JsonNode> afterValues = new ArrayList<>();
        for (SuggestedOperation op : operations) afterValues.add(readValue(after, op.path()));
        ObjectNode proposal = json.createObjectNode();
        proposal.set("operations", json.valueToTree(operations));
        proposal.set("before", json.valueToTree(beforeValues));
        proposal.set("after", json.valueToTree(afterValues));
        UUID id = Ids.uuidv7();
        String title = operations.size() == 1 ? operations.get(0).op() + " " + operations.get(0).path() : "local edit (" + operations.size() + " ops)";
        String rationale = "Deterministic local rule interpreted: " + request.instruction().trim();
        String impact = "Only the selected local IR path; create a normal ChangeSet and run G0–G4 before apply.";
        db.execute("insert into control.local_suggestion (id, tenant_id, project_id, artifact_id, base_digest, selection_path, instruction, status, title, rationale, impact, risk, proposal, created_by, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 'open', ?, ?, ?, 'R1', ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(artifact.projectId()), Ids.binary(artifactId),
                artifact.digest(), path, request.instruction(), title, rationale, impact, jsonString(proposal), Ids.binary(workspace.actorId()));
        audit.record(artifact.projectId(), "user", workspace.actorId().toString(), null, "local_suggestion.created", "localSuggestion",
                id.toString(), null, Map.of("artifactId", artifactId.toString(), "instruction", request.instruction()));
        return get(id);
    }

    public SuggestionView get(UUID suggestionId) {
        Record r = db.fetchOne("select id, project_id, artifact_id, base_digest, selection_path, instruction, status, title, rationale, impact, risk, proposal, change_set_id, created_at from control.local_suggestion where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(suggestionId));
        if (r == null) throw ApiException.notFound("SUGGESTION_NOT_FOUND", "Suggestion not found");
        UUID artifactId = Ids.fromBytes(r.get("artifact_id", byte[].class));
        String currentDigest = artifacts.findDetail(workspace.tenantId(), artifactId).map(ArtifactDetail::digest).orElse("");
        String status = r.get("status", String.class);
        String baseDigest = r.get("base_digest", String.class);
        if ("open".equals(status) && !baseDigest.equals(currentDigest)) status = "stale";
        JsonNode proposal = parse(r.get("proposal", String.class));
        List<SuggestedOperation> ops = json.convertValue(proposal.path("operations"),
                new com.fasterxml.jackson.core.type.TypeReference<List<SuggestedOperation>>() {});
        byte[] change = r.get("change_set_id", byte[].class);
        return new SuggestionView(suggestionId, Ids.fromBytes(r.get("project_id", byte[].class)), artifactId,
                r.get("selection_path", String.class), r.get("instruction", String.class), status,
                r.get("title", String.class), r.get("rationale", String.class), r.get("impact", String.class),
                r.get("risk", String.class), ops, proposal.path("before"), proposal.path("after"),
                baseDigest, currentDigest, change == null ? null : Ids.fromBytes(change),
                instant(r.get("created_at", LocalDateTime.class)));
    }

    @Transactional
    public AcceptResult accept(UUID suggestionId) {
        SuggestionView suggestion = get(suggestionId);
        if (!"open".equals(suggestion.status())) {
            throw ApiException.conflict("SUGGESTION_NOT_OPEN", "Suggestion is " + suggestion.status(), null);
        }
        Project project = projects.get(suggestion.projectId());
        List<CreateChangeSetRequest.ChangeOperationInput> inputs = suggestion.operations().stream()
                .map(op -> new CreateChangeSetRequest.ChangeOperationInput(suggestion.artifactId(), op.op(), op.path(), op.value(), null)).toList();
        ChangeSetDetail cs = changes.create(suggestion.projectId(), new CreateChangeSetRequest(
                "local suggestion: " + suggestion.instruction(), project.draftRevision(), inputs));
        db.execute("update control.local_suggestion set status = 'accepted', change_set_id = ?, decided_by = ?, decided_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ? and status = 'open'",
                Ids.binary(cs.id()), Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(suggestionId));
        audit.record(suggestion.projectId(), "user", workspace.actorId().toString(), null, "local_suggestion.accepted", "localSuggestion",
                suggestionId.toString(), null, Map.of("changeSetId", cs.id().toString()));
        return new AcceptResult(get(suggestionId), cs);
    }

    @Transactional
    public SuggestionView ignore(UUID suggestionId) {
        SuggestionView suggestion = get(suggestionId);
        if ("open".equals(suggestion.status())) {
            db.execute("update control.local_suggestion set status = 'ignored', decided_by = ?, decided_at = current_timestamp(6) where tenant_id = ? and id = ?",
                    Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(suggestionId));
            audit.record(suggestion.projectId(), "user", workspace.actorId().toString(), null, "local_suggestion.ignored", "localSuggestion",
                    suggestionId.toString(), null, Map.of());
        }
        return get(suggestionId);
    }

    private List<SuggestedOperation> propose(ArtifactDetail artifact, Resolution target, String instruction) {
        List<SuggestedOperation> ops = new ArrayList<>();
        JsonNode node = target.node();
        String path = target.path();
        if (node.isObject() && node.has("key") && node.has("type")) { // FormDef field
            if (instruction.contains("非必填") || instruction.contains("不必填")) ops.add(op("replace", path + "/required", json.getNodeFactory().booleanNode(false)));
            else if (instruction.contains("必填")) ops.add(op("replace", path + "/required", json.getNodeFactory().booleanNode(true)));
            String label = after(instruction, "(?:标签改为|标签设为|改标签为)\\s*(.+)$");
            if (label != null) ops.add(op("replace", path + "/label", json.getNodeFactory().textNode(label)));
            String placeholder = after(instruction, "(?:占位提示改为|placeholder改为)\\s*(.+)$");
            if (placeholder != null) ops.add(op("replace", path + "/placeholder", json.getNodeFactory().textNode(placeholder)));
        }
        if (node.isObject() && node.has("type") && path.contains("/nodes/")) { // ProcessDef node
            String name = after(instruction, "(?:名称改为|改名为|命名为)\\s*(.+)$");
            if (name != null) ops.add(op("replace", path + "/name", json.getNodeFactory().textNode(name)));
            Matcher role = Pattern.compile("审批人(?:改为|设为)?\\s*(role\\.[A-Za-z0-9_.-]+)").matcher(instruction);
            if (role.find()) {
                ObjectNode assignment = json.createObjectNode(); assignment.put("kind", "role"); assignment.put("roleId", role.group(1));
                ops.add(op("replace", path + "/assignment", assignment));
            } else if (instruction.contains("审批人改为发起人") || instruction.contains("审批人设为发起人")) {
                ObjectNode assignment = json.createObjectNode(); assignment.put("kind", "initiator");
                ops.add(op("replace", path + "/assignment", assignment));
            }
            Matcher timer = Pattern.compile("(?:时限|timer).*?(P(?:\\d+D|T\\d+[HMS]))", Pattern.CASE_INSENSITIVE).matcher(instruction);
            if (timer.find() && node.has("id")) {
                JsonNode timers = artifact.content().path("spec").path("timers");
                for (int i = 0; i < timers.size(); i++) if (node.path("id").asText().equals(timers.get(i).path("attachedTo").asText())) {
                    ops.add(op("replace", "/spec/timers/" + i + "/duration", json.getNodeFactory().textNode(timer.group(1))));
                    break;
                }
            }
        }
        if (path.contains("/rows/") && node.isObject() && node.has("conditions")) {
            Matcher threshold = Pattern.compile("(?:阈值|value).*?(?:改为|设为)\\s*([-+]?\\d+(?:\\.\\d+)?)").matcher(instruction);
            if (threshold.find() && node.path("conditions").isArray() && node.path("conditions").size() > 0) {
                ops.add(op("replace", path + "/conditions/0/value", json.getNodeFactory().textNode(threshold.group(1))));
            }
        }
        if (instruction.contains("命中策略") || instruction.contains("hitPolicy")) {
            String policy = instruction.contains("first") ? "first" : instruction.contains("collect") ? "collect" : instruction.contains("unique") ? "unique" : null;
            if (policy != null) ops.add(op("replace", "/spec/hitPolicy", json.getNodeFactory().textNode(policy)));
        }
        String title = after(instruction, "(?:标题改为|title改为)\\s*(.+)$");
        if (title != null && node.isObject() && node.has("title")) ops.add(op("replace", path + "/title", json.getNodeFactory().textNode(title)));
        return ops;
    }

    private SuggestedOperation op(String op, String path, JsonNode value) { return new SuggestedOperation(op, path, value); }

    private String after(String instruction, String regex) {
        Matcher m = Pattern.compile(regex).matcher(instruction);
        return m.find() ? m.group(1).trim() : null;
    }

    private JsonNode applyAll(JsonNode original, List<SuggestedOperation> ops) {
        JsonNode next = original.deepCopy();
        try { for (SuggestedOperation op : ops) next = JsonPatch.apply(next, op.op(), op.path(), op.value()); }
        catch (IllegalArgumentException e) { throw ApiException.unprocessable("SUGGESTION_PATH_INVALID", e.getMessage(), null); }
        return next;
    }

    private JsonNode readValue(JsonNode root, String pointer) {
        try { return root.at(pointer); } catch (RuntimeException e) { return null; }
    }

    /** Resolve JSON Pointer; arrays may use numeric index or object id/key/fieldRef token for local editing. */
    private Resolution resolve(JsonNode doc, String pointer) {
        String[] raw = pointer.substring(1).split("/", -1);
        JsonNode current = doc; StringBuilder path = new StringBuilder();
        for (String token : raw) {
            token = token.replace("~1", "/").replace("~0", "~");
            if (current == null) return null;
            if (current.isArray()) {
                int idx = -1;
                try { idx = Integer.parseInt(token); } catch (NumberFormatException ignored) { }
                if (idx < 0 || idx >= current.size()) {
                    idx = -1;
                    for (int i = 0; i < current.size(); i++) {
                        JsonNode it = current.get(i);
                        if (token.equals(it.path("id").asText()) || token.equals(it.path("key").asText()) || token.equals(it.path("fieldRef").asText())) { idx = i; break; }
                    }
                }
                if (idx < 0) return null;
                current = current.get(idx); path.append('/').append(idx);
            } else if (current.isObject() && current.has(token)) { current = current.get(token); path.append('/').append(token); }
            else return null;
        }
        return new Resolution(path.length() == 0 ? "" : path.toString(), current);
    }

    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
    private record Resolution(String path, JsonNode node) {}
}
