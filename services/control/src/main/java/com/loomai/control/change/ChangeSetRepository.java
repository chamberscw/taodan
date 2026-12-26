package com.loomai.control.change;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ChangeSetRepository {
    private final DSLContext db;
    private final ObjectMapper json;

    public ChangeSetRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<UUID> findIdsByProject(UUID tenantId, UUID projectId) {
        return db.fetch("select id from control.change_set where tenant_id = ? and project_id = ? "
                        + "order by created_at desc, id desc limit 100",
                Ids.binary(tenantId), Ids.binary(projectId)).map(r -> Ids.fromBytes(r.get("id", byte[].class)));
    }

    public Optional<ChangeSetDetail> findDetail(UUID tenantId, UUID changeSetId) {
        Record cs = db.fetchOne("""
                select cs.id, cs.project_id, cs.base_revision, p.draft_revision, cs.candidate_digest,
                       cs.origin, cs.status, cs.review_mode, cs.title, cs.intent
                from control.change_set cs
                join control.project p on p.id = cs.project_id and p.tenant_id = cs.tenant_id
                where cs.tenant_id = ? and cs.id = ?
                """, Ids.binary(tenantId), Ids.binary(changeSetId));
        if (cs == null) return Optional.empty();

        List<ChangeSetDetail.AtomicGroup> groups = db.fetch("""
                select id, group_no, state, risk_level, reason
                from control.atomic_group where tenant_id = ? and change_set_id = ?
                order by group_no, id
                """, Ids.binary(tenantId), Ids.binary(changeSetId))
                .map(r -> new ChangeSetDetail.AtomicGroup(
                        Ids.fromBytes(r.get("id", byte[].class)),
                        r.get("group_no", Integer.class),
                        r.get("state", String.class),
                        r.get("risk_level", String.class),
                        r.get("reason", String.class)));

        List<ChangeSetDetail.Operation> operations = db.fetch("""
                select id, seq, atomic_group_id, artifact_id, op, path, value, preconditions, state, created_at
                from control.change_operation where tenant_id = ? and change_set_id = ?
                order by seq, id
                """, Ids.binary(tenantId), Ids.binary(changeSetId))
                .map(r -> new ChangeSetDetail.Operation(
                        Ids.fromBytes(r.get("id", byte[].class)),
                        r.get("seq", Long.class),
                        Ids.fromBytes(r.get("atomic_group_id", byte[].class)),
                        Ids.fromBytes(r.get("artifact_id", byte[].class)),
                        r.get("op", String.class),
                        r.get("path", String.class),
                        parse(r.get("value", String.class)),
                        parse(r.get("preconditions", String.class)),
                        r.get("state", String.class),
                        instant(r.get("created_at", LocalDateTime.class))));

        Record latestRow = db.fetchOne("""
                select id, status, candidate_digest, gates, created_at
                from control.validation_run where tenant_id = ? and change_set_id = ?
                order by created_at desc, id desc limit 1
                """, Ids.binary(tenantId), Ids.binary(changeSetId));
        ChangeSetDetail.ValidationRun latest = latestRow == null ? null : mapValidation(tenantId, latestRow);

        return Optional.of(new ChangeSetDetail(
                Ids.fromBytes(cs.get("id", byte[].class)),
                Ids.fromBytes(cs.get("project_id", byte[].class)),
                cs.get("base_revision", Long.class),
                cs.get("draft_revision", Long.class),
                cs.get("candidate_digest", String.class),
                cs.get("origin", String.class),
                cs.get("status", String.class),
                cs.get("review_mode", String.class),
                cs.get("title", String.class),
                cs.get("intent", String.class),
                groups, operations, latest));
    }

    private ChangeSetDetail.ValidationRun mapValidation(UUID tenantId, Record r) {
        UUID runId = Ids.fromBytes(r.get("id", byte[].class));
        List<ChangeSetDetail.Finding> findings = db.fetch("""
                select id, gate, code, severity, path, message, details
                from control.validation_finding where tenant_id = ? and validation_run_id = ?
                order by created_at, id
                """, Ids.binary(tenantId), Ids.binary(runId))
                .map(f -> new ChangeSetDetail.Finding(Ids.fromBytes(f.get("id", byte[].class)),
                        f.get("gate", String.class), f.get("code", String.class), f.get("severity", String.class),
                        f.get("path", String.class), f.get("message", String.class), parse(f.get("details", String.class))));
        return new ChangeSetDetail.ValidationRun(runId, r.get("status", String.class),
                r.get("candidate_digest", String.class), parse(r.get("gates", String.class)),
                instant(r.get("created_at", LocalDateTime.class)), findings);
    }

    public void insertChangeSet(UUID id, UUID tenantId, UUID projectId, UUID actorId,
                                long baseRevision, String intent, List<OperationInsert> operations) {
        db.execute("insert into control.change_set "
                        + "(id, tenant_id, project_id, base_revision, origin, status, review_mode, intent, created_by, created_at, updated_at) "
                        + "values (?, ?, ?, ?, 'manual', 'open', 'explicit', ?, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), baseRevision,
                intent, Ids.binary(actorId));

        UUID groupId = Ids.uuidv7();
        db.execute("insert into control.atomic_group "
                        + "(id, tenant_id, change_set_id, group_no, state, risk_level, reason, created_at, updated_at) "
                        + "values (?, ?, ?, 1, 'pending', 'R2', 'manual batch', current_timestamp(6), current_timestamp(6))",
                Ids.binary(groupId), Ids.binary(tenantId), Ids.binary(id));

        int seq = 0;
        List<Object[]> rows = new java.util.ArrayList<>();
        for (OperationInsert op : operations) {
            rows.add(new Object[]{Ids.binary(Ids.uuidv7()), Ids.binary(tenantId), Ids.binary(id), Ids.binary(groupId),
                    Ids.binary(op.artifactId()), ++seq, op.op(), op.path(),
                    jsonString(op.value()), jsonString(op.preconditions())});
        }
        if (!rows.isEmpty()) {
            db.batch("insert into control.change_operation "
                            + "(id, tenant_id, change_set_id, atomic_group_id, artifact_id, seq, op, path, value, "
                            + "preconditions, state, rationale_refs, created_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', null, current_timestamp(6))",
                    rows.toArray(Object[][]::new)).execute();
        }
    }

    public void markValidation(UUID tenantId, UUID changeSetId, String candidateDigest) {
        db.execute("update control.change_set set candidate_digest = ?, status = 'in_review', "
                        + "updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                candidateDigest, Ids.binary(tenantId), Ids.binary(changeSetId));
    }

    public UUID insertValidationRun(UUID tenantId, UUID projectId, UUID changeSetId, UUID actorId,
                                    String candidateDigest, String status, JsonNode gates) {
        UUID id = Ids.uuidv7();
        db.execute("insert into control.validation_run "
                        + "(id, tenant_id, project_id, change_set_id, candidate_digest, status, gates, created_by, "
                        + "created_at, finished_at) values (?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(changeSetId),
                candidateDigest, status, jsonString(gates), Ids.binary(actorId));
        return id;
    }

    public void insertValidationFinding(UUID tenantId, UUID validationRunId, String gate, String code,
                                        String severity, String path, String message, JsonNode details) {
        db.execute("insert into control.validation_finding "
                        + "(id, tenant_id, validation_run_id, gate, code, severity, path, message, details, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(Ids.uuidv7()), Ids.binary(tenantId), Ids.binary(validationRunId), gate, code,
                severity, path, message, jsonString(details));
    }

    public void updateDecisionState(UUID tenantId, UUID changeSetId, UUID groupId, String decision) {
        String groupState = "accepted".equals(decision) ? "accepted" : "rejected";
        String opState = "accepted".equals(decision) ? "accepted" : "rejected";
        db.execute("update control.atomic_group set state = ?, updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and change_set_id = ? and id = ?",
                groupState, Ids.binary(tenantId), Ids.binary(changeSetId), Ids.binary(groupId));
        db.execute("update control.change_operation set state = ? "
                        + "where tenant_id = ? and change_set_id = ? and atomic_group_id = ?",
                opState, Ids.binary(tenantId), Ids.binary(changeSetId), Ids.binary(groupId));
    }

    public void markApplied(UUID tenantId, UUID changeSetId, UUID actorId) {
        db.execute("update control.change_set set status = 'applied', reviewed_by = ?, "
                        + "reviewed_at = current_timestamp(6), updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ?",
                Ids.binary(actorId), Ids.binary(tenantId), Ids.binary(changeSetId));
    }

    public void markRejected(UUID tenantId, UUID changeSetId, UUID actorId) {
        db.execute("update control.change_set set status = 'rejected', reviewed_by = ?, "
                        + "reviewed_at = current_timestamp(6), updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ?",
                Ids.binary(actorId), Ids.binary(tenantId), Ids.binary(changeSetId));
    }

    public void insertArtifactRevision(UUID tenantId, UUID revisionId, UUID artifactId, int revisionNo,
                                       String content, String digest, UUID changeSetId, UUID actorId) {
        db.execute("insert into control.artifact_revision "
                        + "(id, tenant_id, artifact_id, revision_no, content, digest, origin, source_change_set_id, "
                        + "created_by, created_at) values (?, ?, ?, ?, ?, ?, 'manual', ?, ?, current_timestamp(6))",
                Ids.binary(revisionId), Ids.binary(tenantId), Ids.binary(artifactId), revisionNo,
                content, digest, Ids.binary(changeSetId), Ids.binary(actorId));
    }

    public boolean moveArtifactPointer(UUID tenantId, UUID artifactId, UUID previousRevisionId,
                                       UUID newRevisionId) {
        int updated = db.execute("update control.artifact set current_revision_id = ?, "
                        + "updated_at = current_timestamp(6) where tenant_id = ? and id = ? and current_revision_id = ?",
                Ids.binary(newRevisionId), Ids.binary(tenantId), Ids.binary(artifactId),
                Ids.binary(previousRevisionId));
        return updated == 1;
    }

    public void insertOutbox(UUID tenantId, UUID changeSetId, UUID projectId, long revision, JsonNode payload) {
        db.execute("insert into ops.outbox_event "
                        + "(id, tenant_id, aggregate_type, aggregate_id, event_type, payload, status, attempt_count, "
                        + "available_at, created_at) values (?, ?, 'changeSet', ?, 'changeset.applied', ?, 'NEW', 0, "
                        + "current_timestamp(6), current_timestamp(6))",
                Ids.binary(Ids.uuidv7()), Ids.binary(tenantId), Ids.binary(changeSetId),
                jsonString(payload));
    }

    public void insertAudit(UUID tenantId, UUID projectId, UUID actorId, String action,
                            UUID changeSetId, long revision, String traceId) {
        insertAudit(tenantId, projectId, actorId, action, changeSetId, revision, traceId, null);
    }

    public void insertAudit(UUID tenantId, UUID projectId, UUID actorId, String action,
                            UUID changeSetId, long revision, String traceId, String detail) {
        db.execute("insert into ops.audit_event "
                        + "(id, tenant_id, project_id, actor_type, actor_id, action, object_type, object_id, "
                        + "object_version, detail, trace_id, occurred_at) values (?, ?, ?, 'user', ?, ?, 'changeSet', ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(Ids.uuidv7()), Ids.binary(tenantId), Ids.binary(projectId), actorId.toString(),
                action, changeSetId.toString(), Long.toString(revision), detail, traceId);
    }

    private String jsonString(JsonNode node) {
        if (node == null) return null;
        try {
            return json.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Value is not JSON serializable", e);
        }
    }

    private JsonNode parse(String value) {
        if (value == null) return null;
        try {
            return json.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid JSON stored in a change-set field", e);
        }
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    public record OperationInsert(UUID artifactId, String op, String path, JsonNode value, JsonNode preconditions) {}
}
