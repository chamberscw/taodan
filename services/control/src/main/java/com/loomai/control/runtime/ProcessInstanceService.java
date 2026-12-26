package com.loomai.control.runtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.SqlIn;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.lowcode.FormEvaluationRequest;
import com.loomai.control.lowcode.FormEvaluationResult;
import com.loomai.control.lowcode.FormRuntimeService;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import com.loomai.control.release.ReleaseService;
import com.loomai.control.release.ReleaseView;
import com.loomai.control.release.ReleaseRoutingService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * FR-04-05/06 in-flight instance policy. A new instance is pinned to the
 * current release id/version. Existing instances keep those columns until an
 * explicit preflight + execute; a failed preflight never mutates the instance.
 */
@Service
public class ProcessInstanceService {
    public record CreateInstanceRequest(String processKey, UUID releaseId, String routingKey, String currentNodeId,
                                        JsonNode data, JsonNode variables, String definitionSource) {
        public CreateInstanceRequest(String processKey, UUID releaseId, String routingKey, String currentNodeId,
                                     JsonNode data, JsonNode variables) {
            this(processKey, releaseId, routingKey, currentNodeId, data, variables, null);
        }
    }
    public record StartableProcessView(String processKey, String name, UUID releaseId, Integer releaseVersion,
                                       String startNodeId, String firstTaskNodeId, String firstTaskTitle,
                                       String formRef, JsonNode form, String assigneeRoleId, String assigneeKind) {}
    public record InstanceView(UUID id, UUID projectId, String processKey, UUID releaseId, Integer releaseVersion,
                               UUID initiatorId, String currentNodeId, String status, JsonNode data, JsonNode variables,
                               Instant finishedAt, Instant startedAt, Instant updatedAt) {}
    public record FormView(String formRef, String title, JsonNode form) {}
    public record InstanceDetailView(InstanceView instance, String processName, JsonNode process, List<FormView> forms,
                                     boolean canWithdraw, List<ProcessRuntimeService.TaskView> tasks,
                                     List<ProcessRuntimeService.ActionView> timeline) {}
    public record PreflightRequest(UUID targetReleaseId, List<UUID> instanceIds) {}
    public record MigrationItem(UUID instanceId, boolean eligible, String reason, UUID fromReleaseId,
                                Integer fromVersion, UUID toReleaseId) {}
    public record MigrationView(UUID id, UUID projectId, UUID targetReleaseId, String status,
                                int eligibleCount, int ineligibleCount, List<MigrationItem> results,
                                Instant createdAt, Instant executedAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ArtifactRepository artifacts;
    private final ProjectService projects;
    private final ReleaseService releases;
    private final AuditTrailService audit;
    private final ProcessRuntimeService runtime;
    private final ReleaseRoutingService routing;
    private final RuntimeDefinitionService definitions;
    private final FormRuntimeService forms;
    private final AccessService access;

    public ProcessInstanceService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                                  ArtifactRepository artifacts, ProjectService projects,
                                  ReleaseService releases, AuditTrailService audit, ProcessRuntimeService runtime,
                                  ReleaseRoutingService routing, RuntimeDefinitionService definitions,
                                  FormRuntimeService forms, AccessService access) {
        this.db = db; this.json = json; this.workspace = workspace; this.artifacts = artifacts;
        this.projects = projects; this.releases = releases; this.audit = audit; this.runtime = runtime; this.routing = routing;
        this.definitions = definitions; this.forms = forms; this.access = access;
    }

    public List<InstanceView> list(UUID projectId, String status) {
        projects.get(projectId);
        return db.fetch("select id, project_id, process_key, release_id, release_version, initiator_id, current_node_id, status, data_json, variables_json, finished_at, started_at, updated_at "
                        + "from control.process_instance where tenant_id = ? and project_id = ? " + (status == null ? "" : "and status = ? ")
                        + "order by started_at desc, id desc limit 200",
                status == null
                        ? new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId)}
                        : new Object[]{Ids.binary(workspace.tenantId()), Ids.binary(projectId), status})
                .map(this::map);
    }

    public InstanceView get(UUID instanceId) {
        Record r = db.fetchOne("select id, project_id, process_key, release_id, release_version, initiator_id, current_node_id, status, data_json, variables_json, finished_at, started_at, updated_at "
                + "from control.process_instance where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        if (r == null) throw ApiException.notFound("INSTANCE_NOT_FOUND", "Process instance not found");
        return map(r);
    }

    /**
     * Instance detail for the initiator's "我发起的任务": the instance row plus
     * the form definitions and process graph resolved from the exact release
     * pinned on the instance (draft fallback when the instance is unpublished),
     * with all runtime tasks and the action timeline.
     */
    public InstanceDetailView detail(UUID instanceId) {
        InstanceView instance = get(instanceId);
        JsonNode process = null;
        List<FormView> forms = new ArrayList<>();
        String processName = null;
        try {
            RuntimeDefinitionService.Snapshot snapshot = pinnedSnapshot(instanceId);
            if (snapshot == null) {
                snapshot = instance.releaseId() == null
                        ? definitions.loadDraft(workspace.tenantId(), instance.projectId(), instance.processKey())
                        : definitions.load(workspace.tenantId(), instance.releaseId(), instance.processKey());
            }
            process = snapshot.process();
            String name = process.path("spec").path("name").asText("");
            if (!name.isBlank()) processName = name;
            java.util.Set<String> seenForms = new java.util.LinkedHashSet<>();
            for (JsonNode node : process.path("spec").path("nodes")) {
                if (!"userTask".equals(node.path("type").asText())) continue;
                String formRef = node.hasNonNull("formRef") && !node.get("formRef").asText().isBlank() ? node.get("formRef").asText() : null;
                if (formRef == null || !seenForms.add(formRef)) continue;
                JsonNode form = snapshot.forms().get(formRef);
                if (form == null) continue;
                String title = form.path("spec").path("title").asText("");
                forms.add(new FormView(formRef, title.isBlank() ? formRef : title, form));
                if (processName == null && !title.isBlank()) processName = title;
            }
        } catch (ApiException ignored) {
            // 流程定义缺失（发布被清理或草稿已变更）时仍返回实例数据、任务与时间线。
        }
        if (processName == null) processName = instance.processKey();
        boolean canWithdraw = "running".equals(instance.status())
                && (workspace.actorId().equals(instance.initiatorId()) || access.hasActionGrant(workspace.tenantId(), workspace.actorId(),
                instance.projectId(), "project.member.manage"));
        return new InstanceDetailView(instance, processName, process, forms, canWithdraw,
                runtime.listInstanceTasks(instanceId), runtime.timeline(instanceId));
    }

    /**
     * Processes a business user can start from the task center, resolved from
     * the same production route used by {@link #create}. Each entry carries the
     * form bound to the first reachable user task so the console can render the
     * start form without granting design-time release access.
     */
    public List<StartableProcessView> listStartableProcesses(UUID projectId) {
        return listStartableProcesses(projectId, null);
    }

    /**
     * definitionSource="accepted" resolves the project's current accepted process/form/rule
     * artifacts (the exact parameters H2-persisted by the designers) instead of the active
     * production release manifest; otherwise the release routing policy is used.
     */
    public List<StartableProcessView> listStartableProcesses(UUID projectId, String definitionSource) {
        projects.get(projectId);
        if (isAcceptedSource(definitionSource)) return listDraftProcesses(projectId);
        UUID releaseId = null;
        try {
            releaseId = routing.decide(projectId, null).releaseId();
        } catch (ApiException e) {
            if (!"NO_ACTIVE_RELEASE".equals(e.code()) && !"NO_ACTIVE_ROUTE".equals(e.code())) throw e;
        }
        if (releaseId == null) return listDraftProcesses(projectId);
        Record release = db.fetchOne("select id, version_no, manifest from control.release where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (release == null) return List.of();
        JsonNode manifest = parse(release.get("manifest", String.class));
        List<UUID> revisionIds = new ArrayList<>();
        for (JsonNode item : manifest.path("artifacts")) {
            if (!"form".equals(item.path("kind").asText()) && !"process".equals(item.path("kind").asText())) continue;
            UUID revisionId = uuidOrNull(item.path("revisionId").asText(null));
            if (revisionId != null) revisionIds.add(revisionId);
        }
        Map<UUID, String> contents = new HashMap<>();
        if (!revisionIds.isEmpty()) {
            db.fetch("select id, content from control.artifact_revision where tenant_id = ? and id in ("
                            + SqlIn.placeholders(revisionIds.size()) + ")", SqlIn.bindLeading(Ids.binary(workspace.tenantId()), revisionIds))
                    .forEach(row -> contents.put(Ids.fromBytes(row.get("id", byte[].class)), row.get("content", String.class)));
        }
        Map<String, JsonNode> formContents = new HashMap<>();
        for (JsonNode item : manifest.path("artifacts")) {
            if (!"form".equals(item.path("kind").asText())) continue;
            String content = contents.get(uuidOrNull(item.path("revisionId").asText(null)));
            if (content != null) formContents.put(item.path("artifactKey").asText(), parse(content));
        }
        Integer releaseVersion = release.get("version_no", Integer.class);
        Map<String, StartableProcessView> processes = new LinkedHashMap<>();
        for (JsonNode item : manifest.path("artifacts")) {
            if (!"process".equals(item.path("kind").asText())) continue;
            String content = contents.get(uuidOrNull(item.path("revisionId").asText(null)));
            if (content == null) continue;
            JsonNode process = parse(content);
            String processKey = process.path("spec").path("processKey").asText("");
            if (processKey.isBlank() || processes.containsKey(processKey)) continue;
            JsonNode firstTask = firstReachableUserTask(process);
            String formRef = firstTask != null && firstTask.hasNonNull("formRef") && !firstTask.get("formRef").asText().isBlank()
                    ? firstTask.get("formRef").asText() : null;
            JsonNode form = formRef == null ? null : formContents.get(formRef);
            String name = process.path("spec").path("name").asText("");
            if (name.isBlank() && form != null) name = form.path("spec").path("title").asText("");
            if (name.isBlank()) name = processKey;
            String[] assignee = effectiveAssignee(projectId, firstTask);
            processes.put(processKey, new StartableProcessView(processKey, name, releaseId, releaseVersion,
                    firstStartNode(process), firstTask == null ? null : firstTask.path("id").asText(null),
                    firstTask == null ? null : ProcessRuntimeService.nodeDisplayName(firstTask), formRef, form, assignee[0], assignee[1]));
        }
        return new ArrayList<>(processes.values());
    }

    /**
     * No active release yet: use the project's current accepted process/form
     * artifacts so runtime users can initiate tasks right after generation.
     */
    private List<StartableProcessView> listDraftProcesses(UUID projectId) {
        List<ArtifactDetail> docs = artifacts.findAllDetails(workspace.tenantId(), projectId);
        Map<String, JsonNode> formContents = new HashMap<>();
        for (ArtifactDetail doc : docs) if ("form".equals(doc.kind())) formContents.put(doc.artifactKey(), doc.content());
        Map<String, StartableProcessView> processes = new LinkedHashMap<>();
        for (ArtifactDetail doc : docs) {
            if (!"process".equals(doc.kind())) continue;
            JsonNode process = doc.content();
            String processKey = process.path("spec").path("processKey").asText("");
            if (processKey.isBlank() || processes.containsKey(processKey)) continue;
            JsonNode firstTask = firstReachableUserTask(process);
            String formRef = firstTask != null && firstTask.hasNonNull("formRef") && !firstTask.get("formRef").asText().isBlank()
                    ? firstTask.get("formRef").asText() : null;
            JsonNode form = formRef == null ? null : formContents.get(formRef);
            String name = process.path("spec").path("name").asText("");
            if (name.isBlank() && form != null) name = form.path("spec").path("title").asText("");
            if (name.isBlank()) name = processKey;
            String[] assignee = effectiveAssignee(projectId, firstTask);
            processes.put(processKey, new StartableProcessView(processKey, name, null, null,
                    firstStartNode(process), firstTask == null ? null : firstTask.path("id").asText(null),
                    firstTask == null ? null : ProcessRuntimeService.nodeDisplayName(firstTask), formRef, form, assignee[0], assignee[1]));
        }
        return new ArrayList<>(processes.values());
    }

    /**
     * 首个用户任务的实际分配方式，与 {@code ProcessRuntimeService.createTask} 保持一致：
     * 配置为 role 但项目内无人持有该应用角色时，运行时会回退给发起人（initiator）。
     * 返回 [assigneeRoleId, assigneeKind]。
     */
    private String[] effectiveAssignee(UUID projectId, JsonNode firstTask) {
        if (firstTask == null) return new String[]{null, null};
        JsonNode assignment = firstTask.path("assignment");
        String kind = assignment.path("kind").asText("");
        if ("role".equals(kind)) {
            String roleId = assignment.path("roleId").asText(null);
            if (roleId != null && !roleHasHolders(projectId, roleId)) return new String[]{null, "initiator"};
            return new String[]{roleId, "role"};
        }
        return new String[]{null, kind.isBlank() ? null : kind};
    }

    private boolean roleHasHolders(UUID projectId, String roleId) {
        return db.fetchOne("select 1 from control.application_role_assignment where tenant_id = ? and project_id = ? and role_id = ? and revoked_at is null limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), roleId) != null;
    }

    @Transactional
    public InstanceView create(UUID projectId, CreateInstanceRequest request) {
        Project project = projects.get(projectId);
        UUID releaseId = request == null ? null : request.releaseId();
        String definitionSource = request == null ? null : request.definitionSource();
        if (releaseId == null && !isAcceptedSource(definitionSource)) {
            try {
                releaseId = routing.decide(projectId, request == null ? null : request.routingKey()).releaseId();
            } catch (ApiException e) {
                if (!"NO_ACTIVE_RELEASE".equals(e.code()) && !"NO_ACTIVE_ROUTE".equals(e.code())) throw e;
            }
        }
        String processKey = request == null ? null : request.processKey();
        if (processKey == null || processKey.isBlank()) throw ApiException.badRequest("PROCESS_KEY_REQUIRED", "processKey is required");
        String requestedNode = request == null ? null : request.currentNodeId();
        boolean autoStart = requestedNode == null || requestedNode.isBlank();
        String current = requestedNode;
        Record release = null;
        if (releaseId != null) {
            release = db.fetchOne("select id, project_id, version_no, manifest from control.release where tenant_id = ? and id = ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
            if (release == null || !Ids.fromBytes(release.get("project_id", byte[].class)).equals(projectId))
                throw ApiException.unprocessable("RELEASE_NOT_FOUND", "release binding is invalid", null);
        } else if (!autoStart) {
            throw ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null);
        }
        Integer releaseVersion = release == null ? null : release.get("version_no", Integer.class);
        String definitionSnapshotJson = null;
        if (autoStart) {
            RuntimeDefinitionService.Snapshot snapshot = releaseId == null
                    ? definitions.loadDraft(workspace.tenantId(), projectId, processKey)
                    : definitions.load(workspace.tenantId(), releaseId, processKey);
            current = firstStartNode(snapshot.process());
            if (current == null) throw ApiException.conflict("RUNTIME_NO_START_NODE", "ProcessDef has no startEvent", null);
            validateStartForm(projectId, snapshot, request == null ? null : request.data(), request == null ? null : request.variables());
            // Lock the exact resolved definitions into the instance row so designer edits never mutate it mid-flight.
            definitionSnapshotJson = jsonString(snapshot);
        }
        UUID id = Ids.uuidv7();
        db.execute("insert into control.process_instance (id, tenant_id, project_id, process_key, release_id, release_version, initiator_id, current_node_id, status, data_json, variables_json, definition_snapshot_json, started_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, 'running', ?, ?, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), processKey,
                releaseId == null ? null : Ids.binary(releaseId), releaseVersion, Ids.binary(workspace.actorId()), current,
                jsonString(request == null ? null : request.data()), jsonString(request == null ? null : request.variables()),
                definitionSnapshotJson);
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("releaseId", releaseId == null ? null : releaseId.toString());
        auditDetail.put("version", releaseVersion);
        if (releaseId == null) auditDetail.put("draft", true);
        audit.record(projectId, "user", workspace.actorId().toString(), null, "instance.started", "processInstance", id.toString(), null,
                auditDetail);
        if (autoStart) runtime.start(id);
        return get(id);
    }

    @Transactional
    public MigrationView preflight(UUID projectId, PreflightRequest request) {
        projects.get(projectId);
        if (request == null || request.targetReleaseId() == null) throw ApiException.badRequest("TARGET_RELEASE_REQUIRED", "targetReleaseId is required");
        ReleaseView target = releases.get(request.targetReleaseId());
        if (!target.projectId().equals(projectId)) throw ApiException.unprocessable("RELEASE_PROJECT_MISMATCH", "target release is outside project", null);
        List<Record> rows = db.fetch("select id, process_key, release_id, release_version, current_node_id, status from control.process_instance where tenant_id = ? and project_id = ? order by id",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId));
        Set<UUID> filter = request.instanceIds() == null || request.instanceIds().isEmpty() ? null : new HashSet<>(request.instanceIds());
        List<MigrationItem> results = new ArrayList<>();
        for (Record row : rows) {
            UUID id = Ids.fromBytes(row.get("id", byte[].class));
            if (filter != null && !filter.contains(id)) continue;
            UUID fromReleaseId = Ids.fromBytes(row.get("release_id", byte[].class));
            Integer fromVersion = row.get("release_version", Integer.class);
            String nodeId = row.get("current_node_id", String.class);
            String reason = null;
            if (!"running".equals(row.get("status", String.class))) reason = "INSTANCE_NOT_RUNNING";
            else if (target.id().equals(fromReleaseId)) reason = "ALREADY_ON_TARGET";
            else if (fromReleaseId == null) reason = "INSTANCE_RELEASE_UNKNOWN";
            else {
                JsonNode source = processContent(fromReleaseId, row.get("process_key", String.class));
                JsonNode dest = processContent(target.id(), row.get("process_key", String.class));
                if (source == null || dest == null) reason = "PROCESS_NOT_FOUND_IN_RELEASE";
                else {
                    JsonNode srcNode = node(source, nodeId), dstNode = node(dest, nodeId);
                    if (dstNode == null) reason = "CURRENT_NODE_NOT_IN_TARGET";
                    else if (srcNode != null && !srcNode.path("type").asText().equals(dstNode.path("type").asText())) reason = "NODE_TYPE_CHANGED";
                    else if (!source.path("spec").path("processKey").asText("").equals(dest.path("spec").path("processKey").asText(""))) reason = "PROCESS_KEY_CHANGED";
                }
            }
            results.add(new MigrationItem(id, reason == null, reason, fromReleaseId, fromVersion,
                    target.id()));
        }
        int eligible = (int) results.stream().filter(MigrationItem::eligible).count();
        UUID id = Ids.uuidv7();
        db.execute("insert into control.instance_migration (id, tenant_id, project_id, target_release_id, status, eligible_count, ineligible_count, result, created_by, created_at) "
                        + "values (?, ?, ?, ?, 'preflight', ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(target.id()),
                eligible, results.size() - eligible, jsonString(results), Ids.binary(workspace.actorId()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "instance.migration_preflight", "instanceMigration", id.toString(), null,
                Map.of("targetReleaseId", target.id().toString(), "eligible", eligible, "ineligible", results.size() - eligible));
        return migration(id);
    }

    @Transactional
    public MigrationView execute(UUID migrationId) {
        MigrationView preflight = migration(migrationId);
        if (!"preflight".equals(preflight.status())) throw ApiException.conflict("MIGRATION_ALREADY_EXECUTED", "Migration preflight has already been executed", null);
        if (preflight.eligibleCount() == 0) throw ApiException.conflict("NO_ELIGIBLE_INSTANCES", "Preflight has no eligible instances", null);
        Record target = db.fetchOne("select version_no from control.release where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(preflight.targetReleaseId()));
        int targetVersion = target.get("version_no", Integer.class);
        int changed = 0;
        for (MigrationItem item : preflight.results()) {
            if (!item.eligible()) continue;
            int n = db.execute("update control.process_instance set release_id = ?, release_version = ?, updated_at = current_timestamp(6) "
                            + "where tenant_id = ? and id = ? and status = 'running' and release_id = ?",
                    Ids.binary(preflight.targetReleaseId()), targetVersion, Ids.binary(workspace.tenantId()),
                    Ids.binary(item.instanceId()), Ids.binary(item.fromReleaseId()));
            if (n != 1) throw ApiException.conflict("MIGRATION_CONFLICT", "Instance changed after preflight; nothing was migrated", Map.of("instanceId", item.instanceId()));
            changed++;
        }
        db.execute("update control.instance_migration set status = 'migrated', executed_by = ?, executed_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.actorId()), Ids.binary(workspace.tenantId()), Ids.binary(migrationId));
        audit.record(preflight.projectId(), "user", workspace.actorId().toString(), null, "instance.migrated", "instanceMigration",
                migrationId.toString(), null, Map.of("targetReleaseId", preflight.targetReleaseId().toString(), "migrated", changed));
        return migration(migrationId);
    }

    private MigrationView migration(UUID id) {
        Record r = db.fetchOne("select id, project_id, target_release_id, status, eligible_count, ineligible_count, result, created_at, executed_at from control.instance_migration where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("MIGRATION_NOT_FOUND", "Migration preflight not found");
        List<MigrationItem> items;
        try { items = json.readValue(r.get("result", String.class), new com.fasterxml.jackson.core.type.TypeReference<List<MigrationItem>>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        return new MigrationView(id, Ids.fromBytes(r.get("project_id", byte[].class)), Ids.fromBytes(r.get("target_release_id", byte[].class)),
                r.get("status", String.class), r.get("eligible_count", Integer.class), r.get("ineligible_count", Integer.class),
                items, instant(r.get("created_at", LocalDateTime.class)), instant(r.get("executed_at", LocalDateTime.class)));
    }

    private JsonNode processContent(UUID releaseId, String processKey) {
        Record r = db.fetchOne("select manifest from control.release where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (r == null) return null;
        JsonNode manifest = parse(r.get("manifest", String.class));
        for (JsonNode artifact : manifest.path("artifacts")) {
            if (!"process".equals(artifact.path("kind").asText())) continue;
            try {
                ArtifactDetail detail = artifacts.findRevision(workspace.tenantId(), UUID.fromString(artifact.path("artifactId").asText()),
                        artifact.path("revisionNo").asInt()).orElse(null);
                if (detail != null && detail.content().path("spec").path("processKey").asText("").equals(processKey)) return detail.content();
            } catch (RuntimeException ignored) { }
        }
        return null;
    }

    private boolean isAcceptedSource(String source) {
        return "accepted".equalsIgnoreCase(source) || "draft".equalsIgnoreCase(source);
    }

    private RuntimeDefinitionService.Snapshot pinnedSnapshot(UUID instanceId) {
        Record row = db.fetchOne("select definition_snapshot_json from control.process_instance where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(instanceId));
        String pinned = row == null ? null : row.get("definition_snapshot_json", String.class);
        if (pinned == null || pinned.isBlank()) return null;
        try { return json.readValue(pinned, RuntimeDefinitionService.Snapshot.class); }
        catch (JsonProcessingException e) { return null; }
    }

    private JsonNode node(JsonNode process, String nodeId) {
        for (JsonNode n : process.path("spec").path("nodes")) if (n.path("id").asText().equals(nodeId)) return n;
        return null;
    }

    private String firstStartNode(JsonNode process) {
        if (process == null) return null;
        for (JsonNode node : process.path("spec").path("nodes")) {
            if ("startEvent".equals(node.path("type").asText())) return node.path("id").asText();
        }
        return null;
    }

    /** First userTask reachable from startEvent, following default/unconditional flows. */
    private JsonNode firstReachableUserTask(JsonNode process) {
        String nodeId = firstStartNode(process);
        Set<String> seen = new HashSet<>();
        for (int depth = 0; depth < 50 && nodeId != null && !nodeId.isBlank() && seen.add(nodeId); depth++) {
            JsonNode node = node(process, nodeId);
            if (node == null) return null;
            String type = node.path("type").asText();
            if ("userTask".equals(type)) return node;
            if ("endEvent".equals(type)) return null;
            String defaultFlow = node.path("defaultFlow").asText("");
            JsonNode next = null;
            for (JsonNode flow : process.path("spec").path("flows")) {
                if (!nodeId.equals(flow.path("from").asText()) || flow.hasNonNull("condition")) continue;
                next = flow;
                break;
            }
            if (next == null) {
                for (JsonNode flow : process.path("spec").path("flows")) {
                    if (!nodeId.equals(flow.path("from").asText())) continue;
                    if (flow.path("id").asText().equals(defaultFlow)) { next = flow; break; }
                    if (next == null) next = flow;
                }
            }
            nodeId = next == null ? null : next.path("to").asText(null);
        }
        return null;
    }

    private void validateStartForm(UUID projectId, RuntimeDefinitionService.Snapshot snapshot,
                                   JsonNode data, JsonNode variables) {
        JsonNode firstTask = firstReachableUserTask(snapshot.process());
        if (firstTask == null || !firstTask.hasNonNull("formRef")) return;
        String formRef = firstTask.get("formRef").asText();
        if (formRef.isBlank()) return;
        JsonNode form = snapshot.forms().get(formRef);
        if (form == null) {
            throw ApiException.conflict("RUNTIME_FORM_NOT_FOUND", "Start formRef is missing from pinned release: " + formRef, null);
        }
        List<String> roles = access.applicationRoles(workspace.tenantId(), projectId, workspace.actorId());
        FormEvaluationResult result = forms.evaluateContent(form, new FormEvaluationRequest(mapObject(data), mapObject(variables),
                new FormEvaluationRequest.Actor(workspace.actorId().toString(), roles)), projectId);
        if (!result.valid()) {
            throw ApiException.unprocessable("FORM_VALIDATION_FAILED", "Start form has validation errors", Map.of("form", result));
        }
    }

    private Map<String, Object> mapObject(JsonNode value) {
        if (value == null || !value.isObject()) return Map.of();
        return json.convertValue(value, new TypeReference<Map<String, Object>>() {});
    }

    private static UUID uuidOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        try { return UUID.fromString(value); } catch (IllegalArgumentException e) { return null; }
    }

    public MigrationView migrationById(UUID id) { return migration(id); }

    private InstanceView map(Record r) {
        byte[] release = r.get("release_id", byte[].class);
        byte[] initiator = r.get("initiator_id", byte[].class);
        return new InstanceView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                r.get("process_key", String.class), release == null ? null : Ids.fromBytes(release),
                r.get("release_version", Integer.class), initiator == null ? null : Ids.fromBytes(initiator),
                r.get("current_node_id", String.class), r.get("status", String.class),
                parse(r.get("data_json", String.class)), parse(r.get("variables_json", String.class)),
                instant(r.get("finished_at", LocalDateTime.class)), instant(r.get("started_at", LocalDateTime.class)),
                instant(r.get("updated_at", LocalDateTime.class)));
    }
    private JsonNode parse(String value) {
        if (value == null) return json.nullNode();
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String jsonString(Object value) {
        try { return value == null ? null : json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
