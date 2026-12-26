package com.loomai.control.dataprotection;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class DataSubjectRequestService {
    public record CreateRequest(UUID subjectUserId, String kind, String reason) {}
    public record RequestView(UUID id, UUID projectId, UUID subjectUserId, String kind, String status, String reason,
                              UUID requestedBy, Instant requestedAt, UUID executedBy, Instant executedAt, JsonNode result) {}
    private final DSLContext db; private final ObjectMapper json; private final WorkspaceContext workspace;
    private final ProjectService projects; private final AccessService access; private final AuditTrailService audit;
    public DataSubjectRequestService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, ProjectService projects,
                                     AccessService access, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.projects = projects; this.access = access; this.audit = audit;
    }

    public List<RequestView> list(UUID projectId) {
        projects.get(projectId); requireAuthority(projectId);
        return db.fetch("select * from control.data_subject_request where tenant_id = ? and project_id = ? order by requested_at desc, id desc limit 200",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId)).map(this::map);
    }
    public RequestView get(UUID id) {
        Record r = db.fetchOne("select * from control.data_subject_request where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(id));
        if (r == null) throw ApiException.notFound("DATA_SUBJECT_REQUEST_NOT_FOUND", "Data subject request not found");
        return map(r);
    }
    @Transactional
    public RequestView create(UUID projectId, CreateRequest request) {
        projects.get(projectId); requireAuthority(projectId);
        if (request == null || request.subjectUserId() == null) throw ApiException.badRequest("SUBJECT_USER_REQUIRED", "subjectUserId is required");
        if (request.kind() == null || !Set.of("export", "delete", "withdraw_consent").contains(request.kind()))
            throw ApiException.badRequest("DATA_SUBJECT_KIND_INVALID", "kind must be export, delete or withdraw_consent");
        UUID id = Ids.uuidv7();
        db.execute("insert into control.data_subject_request (id, tenant_id, project_id, subject_user_id, kind, status, reason, requested_by, requested_at) "
                        + "values (?, ?, ?, ?, ?, 'pending', ?, ?, current_timestamp(6))", Ids.binary(id), Ids.binary(workspace.tenantId()),
                Ids.binary(projectId), Ids.binary(request.subjectUserId()), request.kind(), request.reason() == null ? "" : request.reason(), Ids.binary(workspace.actorId()));
        audit.record(projectId, "user", workspace.actorId().toString(), null, "data_subject.requested", "dataSubjectRequest", id.toString(), null,
                Map.of("subjectUserId", request.subjectUserId().toString(), "kind", request.kind()));
        return get(id);
    }

    @Transactional
    public RequestView execute(UUID requestId) {
        RequestView pending = get(requestId); requireAuthority(pending.projectId());
        if (!"pending".equals(pending.status())) throw ApiException.conflict("DATA_SUBJECT_REQUEST_DONE", "Data subject request is not pending", null);
        db.execute("update control.data_subject_request set status = 'processing' where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(requestId));
        ObjectNode result;
        try {
            result = switch (pending.kind()) {
                case "export" -> exportData(pending);
                case "delete" -> deleteData(pending);
                case "withdraw_consent" -> withdrawConsent(pending);
                default -> throw new IllegalStateException("Unknown data subject kind");
            };
        } catch (RuntimeException e) {
            db.execute("update control.data_subject_request set status = 'failed', result = ? where tenant_id = ? and id = ?",
                    jsonString(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())), Ids.binary(workspace.tenantId()), Ids.binary(requestId));
            throw e;
        }
        db.execute("update control.data_subject_request set status = 'completed', executed_by = ?, executed_at = current_timestamp(6), result = ? where tenant_id = ? and id = ?",
                Ids.binary(workspace.actorId()), jsonString(result), Ids.binary(workspace.tenantId()), Ids.binary(requestId));
        audit.record(pending.projectId(), "user", workspace.actorId().toString(), null, "data_subject.executed", "dataSubjectRequest", requestId.toString(), null,
                Map.of("subjectUserId", pending.subjectUserId().toString(), "kind", pending.kind()));
        return get(requestId);
    }

    private ObjectNode exportData(RequestView request) {
        ObjectNode root = json.createObjectNode(); root.put("subjectUserId", request.subjectUserId().toString());
        root.put("projectId", request.projectId().toString()); root.put("kind", "export");
        var sessions = root.putArray("sessions");
        db.fetch("select id, expires_at, revoked_at, created_at from control.identity_session where tenant_id = ? and user_id = ? order by created_at desc limit 200",
                Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId())).forEach(r -> sessions.addObject()
                .put("id", Ids.fromBytes(r.get("id", byte[].class)).toString()).put("expiresAt", instant(r.get("expires_at", LocalDateTime.class)).toString())
                .put("revokedAt", r.get("revoked_at", LocalDateTime.class) == null ? null : instant(r.get("revoked_at", LocalDateTime.class)).toString())
                .put("createdAt", instant(r.get("created_at", LocalDateTime.class)).toString()));
        var roles = root.putArray("roles");
        db.fetch("select 'platform' as scope, role_code, granted_at from control.platform_role_assignment where tenant_id = ? and user_id = ? and revoked_at is null "
                        + "union all select project_id, role_code, granted_at from control.project_role_assignment where tenant_id = ? and user_id = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId()), Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId()))
                .forEach(r -> roles.addObject().put("scope", r.get("scope", String.class)).put("roleCode", r.get("role_code", String.class))
                        .put("grantedAt", instant(r.get("granted_at", LocalDateTime.class)).toString()));
        var apps = root.putArray("applicationRoles");
        db.fetch("select role_id, granted_at from control.application_role_assignment where tenant_id = ? and user_id = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId())).forEach(r -> apps.addObject()
                .put("roleId", r.get("role_id", String.class)).put("grantedAt", instant(r.get("granted_at", LocalDateTime.class)).toString()));
        var notifications = root.putArray("notifications");
        db.fetch("select id, kind, title, message, created_at, read_at from control.runtime_notification where tenant_id = ? and recipient_user_id = ? order by created_at desc limit 200",
                Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId())).forEach(r -> notifications.addObject()
                .put("id", Ids.fromBytes(r.get("id", byte[].class)).toString()).put("kind", r.get("kind", String.class)).put("title", r.get("title", String.class))
                .put("message", r.get("message", String.class)).put("createdAt", instant(r.get("created_at", LocalDateTime.class)).toString()));
        var events = root.putArray("auditEvents");
        db.fetch("select id, action, object_type, object_id, occurred_at from ops.audit_event where tenant_id = ? and actor_id = ? order by occurred_at desc limit 200",
                Ids.binary(workspace.tenantId()), request.subjectUserId().toString()).forEach(r -> events.addObject()
                .put("id", Ids.fromBytes(r.get("id", byte[].class)).toString()).put("action", r.get("action", String.class))
                .put("objectType", r.get("object_type", String.class)).put("objectId", r.get("object_id", String.class))
                .put("occurredAt", instant(r.get("occurred_at", LocalDateTime.class)).toString()));
        root.put("generatedAt", Instant.now().toString());
        return root;
    }

    private ObjectNode deleteData(RequestView request) {
        UUID subject = request.subjectUserId();
        int sessions = db.execute("delete from control.identity_session where tenant_id = ? and user_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int notifications = db.execute("delete from control.runtime_notification where tenant_id = ? and recipient_user_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int feedback = db.execute("delete from assist.feedback where tenant_id = ? and actor_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int consents = db.execute("delete from control.data_consent where tenant_id = ? and subject_user_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int platform = db.execute("update control.platform_role_assignment set revoked_at = current_timestamp(6) where tenant_id = ? and user_id = ? and revoked_at is null", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int project = db.execute("update control.project_role_assignment set revoked_at = current_timestamp(6) where tenant_id = ? and user_id = ? and revoked_at is null", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        int appRoles = db.execute("update control.application_role_assignment set revoked_at = current_timestamp(6) where tenant_id = ? and user_id = ? and revoked_at is null", Ids.binary(workspace.tenantId()), Ids.binary(subject));
        ObjectNode root = json.createObjectNode(); root.put("subjectUserId", subject.toString());
        root.put("identitySessionsDeleted", sessions); root.put("notificationsDeleted", notifications); root.put("feedbackDeleted", feedback);
        root.put("consentsDeleted", consents); root.put("platformRolesRevoked", platform); root.put("projectRolesRevoked", project);
        root.put("applicationRolesRevoked", appRoles); root.put("auditRetainedForLegalCompliance", true);
        return root;
    }

    private ObjectNode withdrawConsent(RequestView request) {
        int changed = db.execute("update control.data_consent set status = 'withdrawn', withdrawn_at = current_timestamp(6) "
                + "where tenant_id = ? and subject_user_id = ? and status = 'granted'", Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId()));
        if (changed == 0) {
            for (String purpose : List.of("model_training", "analytics")) {
                db.execute("insert into control.data_consent (tenant_id, subject_user_id, purpose, status, recorded_at, withdrawn_at) "
                        + "values (?, ?, ?, 'withdrawn', current_timestamp(6), current_timestamp(6)) on duplicate key update status = 'withdrawn', withdrawn_at = current_timestamp(6)",
                        Ids.binary(workspace.tenantId()), Ids.binary(request.subjectUserId()), purpose);
            }
        }
        ObjectNode root = json.createObjectNode(); root.put("subjectUserId", request.subjectUserId().toString());
        root.put("consentWithdrawn", true); root.put("purposes", "model_training,analytics"); root.put("updatedRows", changed);
        return root;
    }

    private void requireAuthority(UUID projectId) {
        if (!access.hasActionGrant(workspace.tenantId(), workspace.actorId(), projectId, "project.member.manage")
                && !access.hasActionGrant(workspace.tenantId(), workspace.actorId(), null, "role.assign"))
            throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
    }
    private RequestView map(Record r) {
        byte[] ex = r.get("executed_by", byte[].class);
        String result = r.get("result", String.class);
        JsonNode node = null;
        if (result != null) try { node = json.readTree(result); } catch (JsonProcessingException ignored) { node = json.getNodeFactory().textNode(result); }
        return new RequestView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                Ids.fromBytes(r.get("subject_user_id", byte[].class)), r.get("kind", String.class), r.get("status", String.class),
                r.get("reason", String.class), Ids.fromBytes(r.get("requested_by", byte[].class)), instant(r.get("requested_at", LocalDateTime.class)),
                ex == null ? null : Ids.fromBytes(ex), instant(r.get("executed_at", LocalDateTime.class)), node);
    }
    private String jsonString(Object value) { try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
