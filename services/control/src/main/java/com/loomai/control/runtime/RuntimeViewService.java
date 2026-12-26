package com.loomai.control.runtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Runtime rendering of ViewDefs designed in the low-code workbench view designer,
 * for the task center tabs. Rows come from runtime data (the caller's own process
 * instances for 「我的申请」, or open tasks actionable by the caller for 「待办任务」)
 * projected onto the view's columns. Role binding + PermissionPolicy decide column
 * visibility and masking; filters and sort come from the view spec; paging is capped
 * at {@value #MAX_PAGE_SIZE} rows per page.
 */
@Service
public class RuntimeViewService {
    public static final int MAX_PAGE_SIZE = 10;

    public record ColumnView(String fieldRef, String label, String format, boolean sortable) {}
    public record FilterView(String id, String fieldRef, String label, String control, List<String> options) {}
    public record ActionView(String id, String label, String kind) {}
    public record RowView(UUID instanceId, String processKey, String processName, String status, String currentNodeId,
                          Instant startedAt, boolean canWithdraw, Map<String, String> values,
                          List<String> maskedFields) {}
    public record MyApplicationsView(String viewArtifactKey, String viewTitle, String viewKind, String roleId,
                                     List<ColumnView> columns, List<FilterView> filters, List<ActionView> rowActions,
                                     String sortFieldRef, String sortDirection,
                                     int page, int pageSize, int total, int totalPages,
                                     List<RowView> rows, List<String> hiddenFields) {}
    public record OpenTaskRowView(UUID taskId, UUID instanceId, String title, String nodeId, String assigneeKind,
                                  String assigneeRoleId, UUID assigneeUserId, String status, String instanceStatus,
                                  String processKey, String processName, Instant dueAt, boolean overdue,
                                  Instant createdAt, Map<String, String> values, List<String> maskedFields,
                                  UUID groupId, String approvalMode, Integer approvedCount, Integer totalTasks) {}
    public record OpenTasksView(String viewArtifactKey, String viewTitle, String viewKind, String roleId,
                                List<ColumnView> columns, List<FilterView> filters, List<ActionView> rowActions,
                                String sortFieldRef, String sortDirection,
                                int page, int pageSize, int total, int totalPages,
                                List<OpenTaskRowView> rows, List<String> hiddenFields) {}
    public record DoneTaskRowView(UUID taskId, UUID instanceId, String title, String nodeId, String status,
                                  String decision, String instanceStatus, String processKey, String processName,
                                  Instant completedAt, Map<String, String> values, List<String> maskedFields) {}
    public record DoneTasksView(String viewArtifactKey, String viewTitle, String viewKind, String roleId,
                                List<ColumnView> columns, List<FilterView> filters, List<ActionView> rowActions,
                                String sortFieldRef, String sortDirection,
                                int page, int pageSize, int total, int totalPages,
                                List<DoneTaskRowView> rows, List<String> hiddenFields) {}

    private record FieldDef(String key, String label, String type) {}
    private record FieldRule(String access, String mask) {}
    private record ViewModel(ArtifactDetail doc, JsonNode spec, String title, String kind, String roleId,
                             List<ColumnView> columns, List<String> hiddenFields, Set<String> visible,
                             Map<String, FieldRule> rules, Map<String, FieldDef> fields, Map<String, String> processNames) {}
    private record PageSlice<T>(List<FilterView> filters, String sortField, String sortDirection,
                                int page, int pageSize, int total, int totalPages, List<T> rows) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ArtifactRepository artifacts;
    private final ProjectService projects;
    private final AccessService access;

    public RuntimeViewService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                              ArtifactRepository artifacts, ProjectService projects, AccessService access) {
        this.db = db; this.json = json; this.workspace = workspace; this.artifacts = artifacts;
        this.projects = projects; this.access = access;
    }

    public MyApplicationsView myApplications(UUID projectId, int page, int pageSize, String sort, String dir,
                                             Map<String, String> params) {
        projects.get(projectId);
        ViewModel model = loadViewModel(projectId, "my");
        List<MappedRow<RowView>> allRows = new ArrayList<>();
        for (Record row : db.fetch("select id, process_key, current_node_id, status, data_json, started_at "
                        + "from control.process_instance where tenant_id = ? and project_id = ? and initiator_id = ? "
                        + "order by started_at desc, id desc",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(workspace.actorId()))) {
            String processKey = row.get("process_key", String.class);
            String status = row.get("status", String.class);
            MappedValues mapped = mapValues(model, parse(row.get("data_json", String.class)));
            allRows.add(new MappedRow<>(new RowView(Ids.fromBytes(row.get("id", byte[].class)), processKey,
                    model.processNames().getOrDefault(processKey, processKey), status,
                    row.get("current_node_id", String.class), instant(row.get("started_at", LocalDateTime.class)),
                    "running".equals(status), mapped.values(), mapped.maskedFields()), mapped.rawValues()));
        }
        PageSlice<RowView> slice = filterSortPage(allRows, model, sort, dir, page, pageSize, params);
        return new MyApplicationsView(model.doc().artifactKey(), model.title(), model.kind(), model.roleId(),
                model.columns(), slice.filters(), rowActions(model.spec()), slice.sortField(), slice.sortDirection(),
                slice.page(), slice.pageSize(), slice.total(), slice.totalPages(), slice.rows(), model.hiddenFields());
    }

    /**
     * 待办任务 tab: open tasks actionable by the caller (assigned directly to them, or to an application
     * role they hold), projected onto the project's 待我审批 / todo ViewDef columns. Rows link to the
     * task detail; instance form data supplies the view column values.
     */
    public OpenTasksView openTasks(UUID projectId, int page, int pageSize, String sort, String dir,
                                   Map<String, String> params) {
        projects.get(projectId);
        ViewModel model = loadViewModel(projectId, "todo");
        Set<String> roles = new HashSet<>(access.applicationRoles(workspace.tenantId(), projectId, workspace.actorId()));
        List<Record> taskRows = db.fetch("select t.id as task_id, t.instance_id, t.node_id, t.title, t.assignee_kind, "
                        + "t.assignee_role_id, t.assignee_user_id, t.status, t.due_at, t.created_at, "
                        + "i.process_key, i.status as instance_status, i.data_json, "
                        + "t.group_id, g.mode as approval_mode, g.approved_count, g.total_tasks "
                        + "from control.runtime_task t left join control.process_instance i "
                        + "on i.id = t.instance_id and i.tenant_id = t.tenant_id "
                        + "left join control.runtime_task_group g "
                        + "on g.id = t.group_id and g.tenant_id = t.tenant_id "
                        + "where t.tenant_id = ? and t.project_id = ? and t.status = 'open' "
                        + "order by (t.due_at is null) asc, t.due_at asc, t.created_at asc, t.id asc",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId));
        List<MappedRow<OpenTaskRowView>> allRows = new ArrayList<>();
        for (Record row : taskRows) {
            byte[] userBytes = row.get("assignee_user_id", byte[].class);
            UUID assigneeUser = userBytes == null ? null : Ids.fromBytes(userBytes);
            String assigneeRole = row.get("assignee_role_id", String.class);
            // Same rule as ProcessRuntimeService.canAct: direct user assignment wins, else role membership.
            boolean canAct = assigneeUser != null ? workspace.actorId().equals(assigneeUser)
                    : (assigneeRole != null && roles.contains(assigneeRole));
            if (!canAct) continue;
            String processKey = row.get("process_key", String.class);
            LocalDateTime due = row.get("due_at", LocalDateTime.class);
            Instant dueAt = due == null ? null : due.toInstant(ZoneOffset.UTC);
            String status = row.get("status", String.class);
            MappedValues mapped = mapValues(model, parse(row.get("data_json", String.class)));
            byte[] groupBytes = row.get("group_id", byte[].class);
            UUID groupId = groupBytes == null ? null : Ids.fromBytes(groupBytes);
            allRows.add(new MappedRow<>(new OpenTaskRowView(Ids.fromBytes(row.get("task_id", byte[].class)),
                    Ids.fromBytes(row.get("instance_id", byte[].class)), row.get("title", String.class),
                    row.get("node_id", String.class), row.get("assignee_kind", String.class), assigneeRole, assigneeUser,
                    status, row.get("instance_status", String.class), processKey,
                    model.processNames().getOrDefault(processKey, processKey), dueAt,
                    dueAt != null && "open".equals(status) && dueAt.isBefore(Instant.now()),
                    instant(row.get("created_at", LocalDateTime.class)), mapped.values(), mapped.maskedFields(),
                    groupId, groupId == null ? null : row.get("approval_mode", String.class),
                    groupId == null ? null : row.get("approved_count", Integer.class),
                    groupId == null ? null : row.get("total_tasks", Integer.class)), mapped.rawValues()));
        }
        PageSlice<OpenTaskRowView> slice = filterSortPage(allRows, model, sort, dir, page, pageSize, params);
        return new OpenTasksView(model.doc().artifactKey(), model.title(), model.kind(), model.roleId(),
                model.columns(), slice.filters(), rowActions(model.spec()), slice.sortField(), slice.sortDirection(),
                slice.page(), slice.pageSize(), slice.total(), slice.totalPages(), slice.rows(), model.hiddenFields());
    }

    /**
     * 我的已办: tasks completed or rejected by the caller ({@code completed_by = 当前身份}),
     * projected onto the project's 我的已办 (.done) ViewDef columns. Without a view sort override,
     * rows keep SQL order ({@code completed_at desc}).
     */
    public DoneTasksView doneTasks(UUID projectId, int page, int pageSize, String sort, String dir,
                                   Map<String, String> params) {
        projects.get(projectId);
        ViewModel model = loadViewModel(projectId, "done");
        List<Record> taskRows = db.fetch("select t.id as task_id, t.instance_id, t.node_id, t.title, t.status, t.decision, "
                        + "t.completed_at, i.process_key, i.status as instance_status, i.data_json "
                        + "from control.runtime_task t left join control.process_instance i "
                        + "on i.id = t.instance_id and i.tenant_id = t.tenant_id "
                        + "where t.tenant_id = ? and t.project_id = ? and t.completed_by = ? "
                        + "and t.status in ('completed', 'rejected') "
                        + "order by t.completed_at desc, t.id desc",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(workspace.actorId()));
        List<MappedRow<DoneTaskRowView>> allRows = new ArrayList<>();
        for (Record row : taskRows) {
            String processKey = row.get("process_key", String.class);
            LocalDateTime completed = row.get("completed_at", LocalDateTime.class);
            Instant completedAt = completed == null ? null : completed.toInstant(ZoneOffset.UTC);
            MappedValues mapped = mapValues(model, parse(row.get("data_json", String.class)));
            allRows.add(new MappedRow<>(new DoneTaskRowView(Ids.fromBytes(row.get("task_id", byte[].class)),
                    Ids.fromBytes(row.get("instance_id", byte[].class)), row.get("title", String.class),
                    row.get("node_id", String.class), row.get("status", String.class),
                    row.get("decision", String.class), row.get("instance_status", String.class),
                    processKey, model.processNames().getOrDefault(processKey, processKey), completedAt,
                    mapped.values(), mapped.maskedFields()), mapped.rawValues()));
        }
        PageSlice<DoneTaskRowView> slice = filterSortPage(allRows, model, sort, dir, page, pageSize, params);
        return new DoneTasksView(model.doc().artifactKey(), model.title(), model.kind(), model.roleId(),
                model.columns(), slice.filters(), rowActions(model.spec()), slice.sortField(), slice.sortDirection(),
                slice.page(), slice.pageSize(), slice.total(), slice.totalPages(), slice.rows(), model.hiddenFields());
    }

    private record MappedValues(Map<String, String> values, List<String> maskedFields, Map<String, String> rawValues) {}
    private record MappedRow<T>(T row, Map<String, String> raw) {}

    /** Display values (masked per PermissionPolicy) plus raw values used for filtering, options and sorting. */
    private MappedValues mapValues(ViewModel model, JsonNode data) {
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, String> rawValues = new LinkedHashMap<>();
        List<String> maskedFields = new ArrayList<>();
        for (ColumnView column : model.columns()) {
            String raw = valueOf(data, column.fieldRef(), model.fields());
            String value = raw;
            FieldRule rule = model.rules().get(column.fieldRef());
            if (rule != null && rule.mask() != null) {
                value = rule.mask();
                maskedFields.add(column.fieldRef());
            }
            values.put(column.fieldRef(), value);
            rawValues.put(column.fieldRef(), raw);
        }
        return new MappedValues(values, maskedFields, rawValues);
    }

    private ViewModel loadViewModel(UUID projectId, String slot) {
        List<ArtifactDetail> docs = artifacts.findAllDetails(workspace.tenantId(), projectId);
        ArtifactDetail viewDoc = switch (slot) {
            case "my" -> resolveMyApplicationsView(docs);
            case "todo" -> resolveTodoView(docs);
            default -> resolveDoneView(docs);
        };
        if (viewDoc == null) {
            String label = "my".equals(slot) ? "我的申请" : "todo".equals(slot) ? "待我审批/待办" : "我的已办";
            throw ApiException.notFound("RUNTIME_VIEW_NOT_FOUND", "No accepted " + label + " view artifact for this project");
        }
        JsonNode spec = viewDoc.content().path("spec");
        String viewTitle = spec.path("title").asText("");
        if (viewTitle.isBlank()) viewTitle = "my".equals(slot) ? "我的申请" : "todo".equals(slot) ? "待办任务" : "我的已办";
        String viewKind = spec.path("kind").asText("list");

        Map<String, FieldDef> fields = new HashMap<>();
        Map<String, String> formTitles = new HashMap<>();
        for (ArtifactDetail doc : docs) {
            if (!"form".equals(doc.kind())) continue;
            String title = doc.content().path("spec").path("title").asText("");
            if (!title.isBlank()) formTitles.put(doc.artifactKey(), title);
            for (JsonNode field : doc.content().path("spec").path("fields")) {
                String id = field.path("id").asText("");
                if (!id.isBlank()) fields.putIfAbsent(id, new FieldDef(field.path("key").asText(""),
                        field.path("label").asText(""), field.path("type").asText("")));
            }
        }
        Map<String, String> processNames = new HashMap<>();
        for (ArtifactDetail doc : docs) {
            if (!"process".equals(doc.kind())) continue;
            JsonNode processSpec = doc.content().path("spec");
            String key = processSpec.path("processKey").asText("");
            if (key.isBlank()) continue;
            String name = processSpec.path("name").asText("");
            if (name.isBlank()) {
                for (JsonNode node : processSpec.path("nodes")) {
                    if (!"userTask".equals(node.path("type").asText())) continue;
                    String formRef = node.path("formRef").asText("");
                    if (!formRef.isBlank() && formTitles.containsKey(formRef)) {
                        name = formTitles.get(formRef);
                        break;
                    }
                }
            }
            if (!name.isBlank()) processNames.putIfAbsent(key, name);
        }

        String roleId = resolveRole(spec, access.applicationRoles(workspace.tenantId(), projectId, workspace.actorId()));
        Map<String, FieldRule> rules = fieldRules(docs, roleId);

        List<ColumnView> columns = new ArrayList<>();
        List<String> hiddenFields = new ArrayList<>();
        Set<String> visible = new LinkedHashSet<>();
        for (JsonNode column : spec.path("columns")) {
            String fieldRef = column.path("fieldRef").asText("");
            if (fieldRef.isBlank()) continue;
            FieldRule rule = rules.get(fieldRef);
            if (rule != null && "none".equals(rule.access())) {
                hiddenFields.add(fieldRef);
                continue;
            }
            if (!visible.add(fieldRef)) continue;
            String label = column.path("label").asText("");
            if (label.isBlank()) {
                FieldDef def = fields.get(fieldRef);
                label = def != null && !def.label().isBlank() ? def.label() : fieldRef;
            }
            columns.add(new ColumnView(fieldRef, label, column.path("format").asText("text"),
                    column.path("sortable").asBoolean(false)));
        }
        return new ViewModel(viewDoc, spec, viewTitle, viewKind, roleId, columns, hiddenFields, visible, rules, fields, processNames);
    }

    private <T> PageSlice<T> filterSortPage(List<MappedRow<T>> allRows, ViewModel model, String sort, String dir,
                                            int page, int pageSize, Map<String, String> params) {
        JsonNode spec = model.spec();
        List<FilterView> filters = new ArrayList<>();
        Map<String, String> activeFilters = new LinkedHashMap<>();
        for (JsonNode filter : spec.path("filters")) {
            String fieldRef = filter.path("fieldRef").asText("");
            if (fieldRef.isBlank() || !model.visible().contains(fieldRef)) continue;
            String id = filter.path("id").asText("");
            if (id.isBlank()) id = "filter." + fieldRef;
            String control = filter.path("control").asText("text");
            List<String> options = new ArrayList<>();
            if ("select".equals(control)) {
                Set<String> distinct = new TreeSet<>();
                for (MappedRow<T> row : allRows) {
                    String value = row.raw().get(fieldRef);
                    if (value != null && !value.isBlank()) distinct.add(value);
                }
                options.addAll(distinct);
            }
            String label = filter.path("label").asText("");
            filters.add(new FilterView(id, fieldRef, label.isBlank() ? fieldRef : label, control, options));
            String raw = params == null ? null : params.get(id);
            if (raw != null && !raw.isBlank()) activeFilters.put(fieldRef, raw.trim());
        }

        List<T> filtered = new ArrayList<>();
        Map<Object, Map<String, String>> rawByRow = new IdentityHashMap<>();
        for (MappedRow<T> entry : allRows) rawByRow.put(entry.row(), entry.raw());
        for (MappedRow<T> row : allRows) {
            boolean match = true;
            for (FilterView filter : filters) {
                String wanted = activeFilters.get(filter.fieldRef());
                if (wanted == null) continue;
                String actual = row.raw().getOrDefault(filter.fieldRef(), "");
                boolean ok = "text".equals(filter.control())
                        ? actual.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT))
                        : actual.equals(wanted);
                if (!ok) { match = false; break; }
            }
            if (match) filtered.add(row.row());
        }

        String sortField = null;
        String sortDirection = "desc";
        if (sort != null && !sort.isBlank()) {
            for (ColumnView column : model.columns()) {
                if (column.fieldRef().equals(sort) && column.sortable()) {
                    sortField = sort;
                    sortDirection = "asc".equalsIgnoreCase(dir) ? "asc" : "desc";
                    break;
                }
            }
        }
        if (sortField == null) {
            for (JsonNode entry : spec.path("sort")) {
                String fieldRef = entry.path("fieldRef").asText("");
                if (!model.visible().contains(fieldRef)) continue;
                sortField = fieldRef;
                sortDirection = "asc".equalsIgnoreCase(entry.path("direction").asText("desc")) ? "asc" : "desc";
                break;
            }
        }
        if (sortField != null) {
            String field = sortField;
            boolean ascending = "asc".equals(sortDirection);
            String format = model.columns().stream().filter(column -> column.fieldRef().equals(field))
                    .map(ColumnView::format).findFirst().orElse("text");
            filtered.sort((left, right) -> {
                String a = rawByRow.get(left).getOrDefault(field, "");
                String b = rawByRow.get(right).getOrDefault(field, "");
                boolean emptyA = a == null || a.isBlank(), emptyB = b == null || b.isBlank();
                if (emptyA && emptyB) return 0;
                if (emptyA) return 1;
                if (emptyB) return -1;
                int cmp = compareValues(a, b, format);
                return ascending ? cmp : -cmp;
            });
        }

        int size = pageSize <= 0 ? MAX_PAGE_SIZE : Math.min(pageSize, MAX_PAGE_SIZE);
        int total = filtered.size();
        int totalPages = Math.max(1, (total + size - 1) / size);
        int current = Math.min(Math.max(page, 1), totalPages);
        int from = (current - 1) * size;
        List<T> rows = from >= total ? List.of() : new ArrayList<>(filtered.subList(from, Math.min(from + size, total)));
        return new PageSlice<>(filters, sortField, sortField == null ? null : sortDirection, current, size, total, totalPages, rows);
    }

    private List<ActionView> rowActions(JsonNode spec) {
        List<ActionView> rowActions = new ArrayList<>();
        for (JsonNode action : spec.path("rowActions")) {
            rowActions.add(new ActionView(action.path("id").asText(""), action.path("label").asText(""),
                    action.path("kind").asText("")));
        }
        return rowActions;
    }

    /**
     * The accepted 「我的申请」 view: generated artifacts use the {@code .my} key
     * suffix (title 我的申请); hand-made views fall back to a title match and
     * finally to a workbench-kind view.
     */
    private ArtifactDetail resolveMyApplicationsView(List<ArtifactDetail> docs) {
        List<ArtifactDetail> views = docs.stream().filter(doc -> "view".equals(doc.kind())).toList();
        for (ArtifactDetail view : views) {
            if (view.artifactKey() != null && view.artifactKey().endsWith(".my")
                    && view.content().path("spec").path("title").asText("").contains("我的申请")) return view;
        }
        for (ArtifactDetail view : views) {
            if (view.artifactKey() != null && view.artifactKey().endsWith(".my")) return view;
        }
        for (ArtifactDetail view : views) {
            if (view.content().path("spec").path("title").asText("").contains("我的申请")) return view;
        }
        for (ArtifactDetail view : views) {
            String key = view.artifactKey();
            if ("workbench".equals(view.content().path("spec").path("kind").asText())
                    && (key == null || (!key.endsWith(".todo") && !key.endsWith(".done")))) return view;
        }
        return null;
    }

    /** The accepted 待办 task list view: generated {@code .todo} views (title 待我审批/我的待办, kind workbench). */
    private ArtifactDetail resolveTodoView(List<ArtifactDetail> docs) {
        List<ArtifactDetail> views = docs.stream().filter(doc -> "view".equals(doc.kind())).toList();
        for (ArtifactDetail view : views) {
            if (view.artifactKey() != null && view.artifactKey().endsWith(".todo")) return view;
        }
        for (ArtifactDetail view : views) {
            String title = view.content().path("spec").path("title").asText("");
            if (title.contains("待我审批") || title.contains("待办")) return view;
        }
        for (ArtifactDetail view : views) {
            String key = view.artifactKey();
            if ("workbench".equals(view.content().path("spec").path("kind").asText())
                    && (key == null || (!key.endsWith(".my") && !key.endsWith(".done")))) return view;
        }
        return null;
    }

    /**
     * 我的已办视图槽位：优先 {@code .done} 后缀，其次标题含「我的已办 / 已办」。
     * 不回退到其他 workbench 视图，避免抢占 .my 或 .todo 视图。
     */
    static ArtifactDetail resolveDoneView(List<ArtifactDetail> docs) {
        List<ArtifactDetail> views = docs.stream().filter(doc -> "view".equals(doc.kind())).toList();
        for (ArtifactDetail view : views) {
            if (view.artifactKey() != null && view.artifactKey().endsWith(".done")) return view;
        }
        for (ArtifactDetail view : views) {
            String title = view.content().path("spec").path("title").asText("");
            if (title.contains("我的已办") || title.contains("已办")) return view;
        }
        return null;
    }

    private String resolveRole(JsonNode spec, List<String> userRoles) {
        String defaultRole = null;
        String firstRole = null;
        for (JsonNode binding : spec.path("roleBindings")) {
            String roleId = binding.path("roleId").asText("");
            if (roleId.isBlank()) continue;
            if (firstRole == null) firstRole = roleId;
            if (userRoles != null && userRoles.contains(roleId)) return roleId;
            if (defaultRole == null && binding.path("isDefault").asBoolean(false)) defaultRole = roleId;
        }
        return defaultRole != null ? defaultRole : firstRole;
    }

    /** Field rules of the resolved role, merged across grants with none winning (mirrors PermissionEvaluator). */
    private Map<String, FieldRule> fieldRules(List<ArtifactDetail> docs, String roleId) {
        Map<String, FieldRule> out = new HashMap<>();
        if (roleId == null) return out;
        for (ArtifactDetail doc : docs) {
            if (!"permission".equals(doc.kind())) continue;
            for (JsonNode grant : doc.content().path("spec").path("grants")) {
                if (!roleId.equals(grant.path("roleId").asText())) continue;
                for (JsonNode rule : grant.path("fieldRules")) {
                    String field = rule.path("fieldRef").asText("");
                    if (field.isBlank()) continue;
                    FieldRule previous = out.get(field);
                    String access = mergeAccess(previous == null ? null : previous.access(), rule.path("access").asText("read"));
                    String mask = rule.hasNonNull("mask") ? rule.get("mask").asText() : (previous == null ? null : previous.mask());
                    out.put(field, new FieldRule(access, mask == null || mask.isBlank() ? null : mask));
                }
            }
        }
        return out;
    }

    private String mergeAccess(String existing, String incoming) {
        if (existing == null) return incoming;
        if ("none".equals(existing) || "none".equals(incoming)) return "none";
        if ("write".equals(existing) || "write".equals(incoming)) return "write";
        return "read";
    }

    private String valueOf(JsonNode data, String fieldRef, Map<String, FieldDef> fields) {
        FieldDef def = fields.get(fieldRef);
        String key = def != null && !def.key().isBlank() ? def.key() : fallbackKey(fieldRef);
        JsonNode value = data == null ? null : data.get(key);
        if (value == null || value.isNull()) return "";
        if (value.isValueNode()) return value.asText("");
        return value.toString();
    }

    private String fallbackKey(String fieldRef) {
        int dot = fieldRef.lastIndexOf('.');
        return dot >= 0 && dot < fieldRef.length() - 1 ? fieldRef.substring(dot + 1) : fieldRef;
    }

    private int compareValues(String a, String b, String format) {
        if ("amount".equals(format) || "number".equals(format)) {
            try {
                return new BigDecimal(a.trim()).compareTo(new BigDecimal(b.trim()));
            } catch (NumberFormatException ignored) {
                // non-numeric text falls back to lexicographic order
            }
        }
        return a.compareTo(b);
    }

    private JsonNode parse(String value) {
        if (value == null) return json.nullNode();
        try {
            return json.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
