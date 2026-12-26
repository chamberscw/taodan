package com.loomai.control.runtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.engine.EngineAdapterService;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 首次在低代码工作台打开「我的已办视图设计器」时，为尚无已办视图的项目初始化默认 .done ViewDef。
 * 后续修改全部走既有 ChangeSet（H2 审核）流程；该初始化幂等，不会覆盖已有视图。
 */
@Service
public class DoneViewScaffoldService {
    public record DoneViewScaffold(UUID artifactId, String artifactKey, int revisionNo, boolean created) {}

    private final ProjectService projects;
    private final ArtifactRepository artifacts;
    private final EngineAdapterService engine;
    private final WorkspaceContext workspace;
    private final AuditTrailService audit;
    private final ObjectMapper json;

    public DoneViewScaffoldService(ProjectService projects, ArtifactRepository artifacts,
                                   EngineAdapterService engine, WorkspaceContext workspace,
                                   AuditTrailService audit, ObjectMapper json) {
        this.projects = projects; this.artifacts = artifacts; this.engine = engine;
        this.workspace = workspace; this.audit = audit; this.json = json;
    }

    @Transactional
    public DoneViewScaffold ensureDoneView(UUID projectId) {
        projects.get(projectId);
        UUID tenant = workspace.tenantId();
        List<ArtifactDetail> docs = artifacts.findAllDetails(tenant, projectId);
        ArtifactDetail existing = RuntimeViewService.resolveDoneView(docs);
        if (existing != null) {
            return new DoneViewScaffold(existing.id(), existing.artifactKey(), existing.revisionNo(), false);
        }

        ArtifactDetail base = pickBaseView(docs);
        JsonNode baseSpec = base != null ? base.content().path("spec") : null;
        String entityId = baseSpec != null ? baseSpec.path("dataSource").path("entityId").asText("") : "";
        if (entityId.isBlank()) entityId = "entity.application";

        ArrayNode bindings = json.createArrayNode();
        Set<String> boundRoles = new HashSet<>();
        if (baseSpec != null) {
            for (JsonNode binding : baseSpec.path("roleBindings")) {
                String roleId = binding.path("roleId").asText("");
                if (roleId.isBlank()) continue;
                ObjectNode copy = bindings.addObject();
                copy.put("roleId", roleId);
                copy.put("isDefault", binding.path("isDefault").asBoolean(false));
                boundRoles.add(roleId);
            }
        }

        // 排除任一绑定角色 PermissionPolicy 明确 access=none 的字段，保证首次进入设计器不因越权列被阻断。
        Set<String> noneFields = new HashSet<>();
        for (ArtifactDetail doc : docs) {
            if (!"permission".equals(doc.kind())) continue;
            for (JsonNode grant : doc.content().path("spec").path("grants")) {
                if (!boundRoles.contains(grant.path("roleId").asText(""))) continue;
                for (JsonNode rule : grant.path("fieldRules")) {
                    if ("none".equals(rule.path("access").asText(""))) noneFields.add(rule.path("fieldRef").asText(""));
                }
            }
        }

        ArrayNode columns = json.createArrayNode();
        Set<String> used = new HashSet<>();
        if (baseSpec != null) {
            for (JsonNode column : baseSpec.path("columns")) {
                String fieldRef = column.path("fieldRef").asText("");
                if (fieldRef.isBlank() || noneFields.contains(fieldRef) || !used.add(fieldRef)) continue;
                addColumn(columns, fieldRef, column.path("label").asText(""), column.path("format").asText("text"),
                        column.path("sortable").asBoolean(false));
                if (columns.size() >= 4) break;
            }
        }
        if (columns.isEmpty()) {
            for (ArtifactDetail doc : docs) {
                if (!"form".equals(doc.kind())) continue;
                for (JsonNode field : doc.content().path("spec").path("fields")) {
                    String id = field.path("id").asText("");
                    if (id.isBlank() || noneFields.contains(id) || !used.add(id)) continue;
                    addColumn(columns, id, field.path("label").asText(id), formatOf(field.path("type").asText("")), false);
                    if (columns.size() >= 4) break;
                }
                if (!columns.isEmpty()) break;
            }
        }
        if (columns.isEmpty()) {
            throw ApiException.unprocessable("DONE_VIEW_NO_FORM_FIELDS",
                    "项目还没有可用于已办列表的表单字段，请先创建包含字段的 FormDef", null);
        }

        ArrayNode filters = json.createArrayNode();
        if (baseSpec != null) {
            for (JsonNode filter : baseSpec.path("filters")) {
                if (filters.size() >= 2) break;
                String fieldRef = filter.path("fieldRef").asText("");
                if (fieldRef.isBlank() || noneFields.contains(fieldRef)) continue;
                filters.add(filter.deepCopy());
            }
        }

        String baseKey = base != null ? base.artifactKey() : null;
        String prefix = baseKey == null || baseKey.isBlank() ? "view" : baseKey;
        if (prefix.endsWith(".todo")) prefix = prefix.substring(0, prefix.length() - 5);
        else if (prefix.endsWith(".my")) prefix = prefix.substring(0, prefix.length() - 3);
        String candidate = prefix + ".done";
        int seq = 2;
        while (artifacts.findByKey(tenant, projectId, "view", candidate).isPresent()) {
            candidate = prefix + ".done" + (seq++);
        }

        ObjectNode root = json.createObjectNode();
        root.put("apiVersion", "loom.dev/v1");
        root.put("kind", "ViewDef");
        ObjectNode spec = root.putObject("spec");
        spec.put("title", "我的已办");
        spec.put("kind", "workbench");
        spec.putObject("dataSource").put("entityId", entityId);
        spec.set("columns", columns);
        spec.set("filters", filters);
        spec.putArray("sort");
        ArrayNode actions = spec.putArray("rowActions");
        actions.addObject().put("id", "act.open").put("label", "查看详情").put("kind", "openDetail");
        spec.set("roleBindings", bindings);

        var validation = engine.validate("view", root);
        if (!validation.valid()) {
            throw ApiException.unprocessable("DONE_VIEW_IR_INVALID", "默认已办视图 IR 校验未通过",
                    Map.of("findings", validation.findings()));
        }
        ArtifactDetail detail = artifacts.createManualArtifact(tenant, projectId, workspace.actorId(),
                "view", candidate, root, CanonicalJson.sha256(root));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "artifact.manual_imported",
                "artifact", detail.id().toString(), "1",
                Map.of("kind", "view", "artifactKey", candidate, "scene", "done", "origin", "done_view_scaffold"));
        return new DoneViewScaffold(detail.id(), detail.artifactKey(), detail.revisionNo(), true);
    }

    private ArtifactDetail pickBaseView(List<ArtifactDetail> docs) {
        List<ArtifactDetail> views = new ArrayList<>(docs.stream().filter(doc -> "view".equals(doc.kind())).toList());
        return views.stream().filter(v -> v.artifactKey() != null && v.artifactKey().endsWith(".todo")).findFirst()
                .or(() -> views.stream().filter(v -> {
                    String title = v.content().path("spec").path("title").asText("");
                    return title.contains("待我审批") || title.contains("待办");
                }).findFirst())
                .or(() -> views.stream().filter(v -> v.artifactKey() != null && v.artifactKey().endsWith(".my")).findFirst())
                .orElse(views.isEmpty() ? null : views.get(0));
    }

    private void addColumn(ArrayNode columns, String fieldRef, String label, String format, boolean sortable) {
        ObjectNode col = columns.addObject();
        col.put("fieldRef", fieldRef);
        col.put("label", label == null || label.isBlank() ? fieldRef : label);
        col.put("format", format == null || format.isBlank() ? "text" : format);
        col.put("sortable", sortable);
    }

    private String formatOf(String type) {
        return switch (type) {
            case "currency" -> "amount";
            case "date", "datetime" -> "date";
            case "number" -> "number";
            case "select" -> "badge";
            default -> "text";
        };
    }
}
