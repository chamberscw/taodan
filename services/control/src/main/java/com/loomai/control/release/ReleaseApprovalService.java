package com.loomai.control.release;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.access.AccessDecision;
import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** H3 release approval workflow with SoD, auto-generated notes/impact snapshot and one-time consumption. */
@Service
public class ReleaseApprovalService {
    public record ApprovalView(UUID id, UUID projectId, UUID releaseId, String status, UUID requestedBy, Instant requestedAt,
                               UUID decidedBy, Instant decidedAt, String decisionNote, Instant consumedAt, JsonNode summary) {}
    public record RequestApproval(String note) {}
    public record DecisionRequest(String decision, String note) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final AccessService access;
    private final AuditTrailService audit;
    private final ReleaseGovernanceService governance;

    public ReleaseApprovalService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, AccessService access,
                                  AuditTrailService audit, ReleaseGovernanceService governance) {
        this.db = db; this.json = json; this.workspace = workspace; this.access = access; this.audit = audit; this.governance = governance;
    }

    public List<ApprovalView> list(UUID releaseId) {
        return db.fetch("select * from control.release_approval where tenant_id = ? and release_id = ? order by requested_at desc, id desc",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId)).map(this::map);
    }

    public ApprovalView get(UUID approvalId) {
        Record r = db.fetchOne("select * from control.release_approval where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(approvalId));
        if (r == null) throw ApiException.notFound("RELEASE_APPROVAL_NOT_FOUND", "Release approval not found");
        return map(r);
    }

    @Transactional
    public ApprovalView request(UUID releaseId, RequestApproval request) {
        ReleaseView release = releaseServiceView(releaseId);
        if (!access.hasActionGrant(workspace.tenantId(), workspace.actorId(), release.projectId(), "release.request")
                && !access.hasActionGrant(workspace.tenantId(), workspace.actorId(), release.projectId(), "release.approve"))
            throw ApiException.forbidden("POLICY_DENIED", "Permission denied");
        Record existing = db.fetchOne("select * from control.release_approval where tenant_id = ? and release_id = ? and (status = 'pending' or (status = 'approved' and consumed_at is null)) order by requested_at desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (existing != null) return map(existing);
        Record staging = db.fetchOne("select count(*) as n from control.deployment where tenant_id = ? and release_id = ? and environment = 'staging' and status = 'active'",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (staging == null || staging.get("n", Integer.class) == 0)
            throw ApiException.conflict("PROMOTION_ORDER", "Promote to staging before requesting H3 approval", null);
        Record pf = db.fetchOne("select status from control.release_preflight where tenant_id = ? and release_id = ? order by created_at desc, id desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (pf == null) throw ApiException.conflict("PREFLIGHT_REQUIRED", "Run preflight before requesting H3 approval", null);
        if (!"passed".equals(pf.get("status", String.class))) throw ApiException.conflict("PREFLIGHT_BLOCKED", "Preflight has blockers", null);
        ReleaseGovernanceService.ReleaseNotes notes = governance.notes(releaseId);
        ReleaseGovernanceService.ReleaseImpact impact = governance.impact(releaseId);
        String summary;
        try { summary = json.writeValueAsString(Map.of("notes", notes, "impact", impact)); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        UUID id = Ids.uuidv7();
        db.execute("insert into control.release_approval (id, tenant_id, project_id, release_id, status, requested_by, requested_at, summary) "
                        + "values (?, ?, ?, ?, 'pending', ?, current_timestamp(6), ?)", Ids.binary(id), Ids.binary(workspace.tenantId()),
                Ids.binary(release.projectId()), Ids.binary(releaseId), Ids.binary(workspace.actorId()), summary);
        audit.record(release.projectId(), "user", workspace.actorId().toString(), null, "release.approval_requested", "releaseApproval",
                id.toString(), null, Map.of("releaseId", releaseId.toString(), "note", request == null || request.note() == null ? "" : request.note()));
        return get(id);
    }

    @Transactional
    public ApprovalView decide(UUID approvalId, DecisionRequest request) {
        ApprovalView current = get(approvalId);
        if (!"pending".equals(current.status())) throw ApiException.conflict("APPROVAL_ALREADY_DECIDED", "Approval is no longer pending", null);
        Record row = db.fetchOne("select * from control.release_approval where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(approvalId));
        String decision = request == null ? null : request.decision();
        if (!Set.of("approve", "reject").contains(decision)) throw ApiException.badRequest("DECISION_INVALID", "decision must be approve or reject");
        AccessDecision allowed = access.decide(workspace.tenantId(), workspace.actorId(), current.projectId(), "release.approve", current.requestedBy());
        if (!allowed.allowed()) throw new ApiException(HttpStatus.FORBIDDEN, "RELEASE_APPROVE_REQUIRED", "Approver lacks release.approve permission or fails SoD", false,
                Map.of("reason", allowed.reason(), "traceId", String.valueOf(org.slf4j.MDC.get("traceId"))));
        String status = "approve".equals(decision) ? "approved" : "rejected";
        db.execute("update control.release_approval set status = ?, decided_by = ?, decided_at = current_timestamp(6), decision_note = ? "
                        + "where tenant_id = ? and id = ? and status = 'pending'", status, Ids.binary(workspace.actorId()),
                request.note() == null ? "" : request.note(), Ids.binary(workspace.tenantId()), Ids.binary(approvalId));
        if ("approved".equals(status)) db.execute("update control.release set status = 'approved', updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ? and status = 'ready'", Ids.binary(workspace.tenantId()), Ids.binary(current.releaseId()));
        audit.record(current.projectId(), "user", workspace.actorId().toString(), null,
                "release.approval_" + status, "releaseApproval", approvalId.toString(), null,
                Map.of("releaseId", current.releaseId().toString(), "decision", decision, "note", request.note() == null ? "" : request.note()));
        return get(approvalId);
    }

    /** Return the approved, unconsumed approval as the authorization bearing for production promotion. */
    public ApprovalView requireApproved(UUID releaseId, UUID approvalId, UUID suppliedApprover) {
        if (approvalId == null) throw ApiException.conflict("H3_APPROVAL_REQUIRED", "Production promotion requires a consumed H3 approvalId", null);
        ApprovalView a = get(approvalId);
        if (!a.releaseId().equals(releaseId)) throw ApiException.conflict("H3_APPROVAL_RELEASE_MISMATCH", "Approval belongs to another release", null);
        if (!"approved".equals(a.status())) throw ApiException.conflict("H3_APPROVAL_NOT_APPROVED", "H3 approval is not approved", null);
        if (a.consumedAt() != null) throw ApiException.conflict("H3_APPROVAL_ALREADY_CONSUMED", "H3 approval was already consumed", null);
        if (suppliedApprover != null && !suppliedApprover.equals(a.decidedBy()))
            throw ApiException.conflict("H3_APPROVER_MISMATCH", "approvedBy does not match the H3 decision", null);
        return a;
    }

    public void consume(UUID approvalId) {
        int n = db.execute("update control.release_approval set consumed_at = current_timestamp(6) where tenant_id = ? and id = ? and status = 'approved' and consumed_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(approvalId));
        if (n != 1) throw ApiException.conflict("H3_APPROVAL_ALREADY_CONSUMED", "H3 approval was already consumed", null);
    }

    private ReleaseView releaseServiceView(UUID releaseId) {
        Record r = db.fetchOne("select id, project_id, version_no, status, manifest, bundle_digest, requested_by, approved_by, approved_at, created_at from control.release where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (r == null) throw ApiException.notFound("RELEASE_NOT_FOUND", "Release not found");
        List<ReleaseView.DeploymentView> d = db.fetch("select id, release_id, environment, status, traffic_percent, started_at, finished_at from control.deployment where tenant_id = ? and release_id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId)).map(x -> new ReleaseView.DeploymentView(Ids.fromBytes(x.get("id", byte[].class)),
                Ids.fromBytes(x.get("release_id", byte[].class)), x.get("environment", String.class), x.get("status", String.class),
                x.get("traffic_percent", Integer.class), x.get("started_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                x.get("finished_at", LocalDateTime.class) == null ? null : x.get("finished_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
        byte[] approved = r.get("approved_by", byte[].class);
        JsonNode manifest;
        try { manifest = json.readTree(r.get("manifest", String.class)); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        return new ReleaseView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)), r.get("version_no", Integer.class),
                r.get("status", String.class), r.get("bundle_digest", String.class), manifest,
                Ids.fromBytes(r.get("requested_by", byte[].class)), approved == null ? null : Ids.fromBytes(approved),
                r.get("approved_at", LocalDateTime.class) == null ? null : r.get("approved_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                r.get("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), d);
    }

    private ApprovalView map(Record r) {
        byte[] decided = r.get("decided_by", byte[].class);
        String summary = r.get("summary", String.class);
        try {
            return new ApprovalView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                    Ids.fromBytes(r.get("release_id", byte[].class)), r.get("status", String.class), Ids.fromBytes(r.get("requested_by", byte[].class)),
                    r.get("requested_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), decided == null ? null : Ids.fromBytes(decided),
                    r.get("decided_at", LocalDateTime.class) == null ? null : r.get("decided_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    r.get("decision_note", String.class), r.get("consumed_at", LocalDateTime.class) == null ? null : r.get("consumed_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    json.readTree(summary));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String jsonString(Object value) { try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }
}
