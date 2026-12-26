package com.loomai.control.governance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Append-only audit export with a stored hash-chain seal and deterministic verification. */
@Service
public class AuditExportService {
    public record AuditExport(UUID sealId, int eventCount, String rootHash, Instant sealedAt,
                              List<AuditTrailService.EventView> events) {}
    public record SealView(UUID id, int eventCount, String rootHash, Instant sealedAt, UUID createdBy, Instant createdAt) {}
    public record VerifyResult(UUID sealId, boolean valid, String storedRootHash, String recomputedRootHash,
                               int storedEventCount, int currentEventCount) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final AuditTrailService audit;

    public AuditExportService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, AuditTrailService audit) {
        this.db = db; this.json = json; this.workspace = workspace; this.audit = audit;
    }

    public AuditExport export() {
        LocalDateTime sealedAt = db.fetchOne("select current_timestamp(6) as t").get("t", LocalDateTime.class);
        List<AuditTrailService.EventView> events = db.fetch("select id, project_id, actor_type, actor_id, agent_run_id, action, object_type, object_id, "
                        + "object_version, detail, trace_id, occurred_at from ops.audit_event where tenant_id = ? and occurred_at <= ? "
                        + "order by occurred_at asc, id asc", Ids.binary(workspace.tenantId()), sealedAt).map(this::map);
        String root = chainRoot(events);
        UUID id = Ids.uuidv7();
        db.execute("insert into ops.audit_seal (id, tenant_id, event_count, root_hash, sealed_at, created_by, created_at) "
                        + "values (?, ?, ?, ?, ?, ?, current_timestamp(6))", Ids.binary(id), Ids.binary(workspace.tenantId()),
                events.size(), root, sealedAt, Ids.binary(workspace.actorId()));
        audit.record(null, "user", workspace.actorId().toString(), null, "audit.exported", "auditSeal", id.toString(), null,
                Map.of("eventCount", events.size(), "rootHash", root));
        return new AuditExport(id, events.size(), root, instant(sealedAt), events);
    }

    public List<SealView> seals(int limit) {
        int n = Math.max(1, Math.min(limit, 200));
        return db.fetch("select id, event_count, root_hash, sealed_at, created_by, created_at from ops.audit_seal where tenant_id = ? "
                + "order by created_at desc, id desc limit ?", Ids.binary(workspace.tenantId()), n).map(r -> new SealView(
                Ids.fromBytes(r.get("id", byte[].class)), r.get("event_count", Integer.class), r.get("root_hash", String.class),
                instant(r.get("sealed_at", LocalDateTime.class)), Ids.fromBytes(r.get("created_by", byte[].class)),
                instant(r.get("created_at", LocalDateTime.class))));
    }

    public VerifyResult verify(UUID sealId) {
        Record seal = db.fetchOne("select id, event_count, root_hash, sealed_at from ops.audit_seal where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(sealId));
        if (seal == null) throw ApiException.notFound("AUDIT_SEAL_NOT_FOUND", "Audit seal not found");
        LocalDateTime at = seal.get("sealed_at", LocalDateTime.class);
        List<AuditTrailService.EventView> events = db.fetch("select id, project_id, actor_type, actor_id, agent_run_id, action, object_type, object_id, "
                        + "object_version, detail, trace_id, occurred_at from ops.audit_event where tenant_id = ? and occurred_at <= ? "
                        + "order by occurred_at asc, id asc", Ids.binary(workspace.tenantId()), at).map(this::map);
        String recomputed = chainRoot(events);
        boolean valid = recomputed.equals(seal.get("root_hash", String.class)) && events.size() == seal.get("event_count", Integer.class);
        return new VerifyResult(sealId, valid, seal.get("root_hash", String.class), recomputed,
                seal.get("event_count", Integer.class), events.size());
    }

    private String chainRoot(List<AuditTrailService.EventView> events) {
        String prev = "GENESIS:" + workspace.tenantId();
        for (AuditTrailService.EventView e : events) {
            StringBuilder canonical = new StringBuilder();
            canonical.append(e.id()).append('|').append(e.projectId()).append('|').append(e.actorType()).append('|').append(e.actorId())
                    .append('|').append(e.agentRunId()).append('|').append(e.action()).append('|').append(e.objectType()).append('|')
                    .append(e.objectId()).append('|').append(e.objectVersion()).append('|').append(e.traceId()).append('|')
                    .append(e.occurredAt() == null ? "" : e.occurredAt().toString()).append('|')
                    .append(e.detail() == null ? "" : CanonicalJson.sha256(e.detail()));
            prev = sha256(prev + "\n" + canonical);
        }
        return prev;
    }

    private AuditTrailService.EventView map(Record r) {
        byte[] project = r.get("project_id", byte[].class), run = r.get("agent_run_id", byte[].class);
        String detail = r.get("detail", String.class);
        JsonNode node = null;
        if (detail != null) try { node = json.readTree(detail); } catch (JsonProcessingException ignored) { node = json.getNodeFactory().textNode(detail); }
        return new AuditTrailService.EventView(Ids.fromBytes(r.get("id", byte[].class)), project == null ? null : Ids.fromBytes(project),
                r.get("actor_type", String.class), r.get("actor_id", String.class), run == null ? null : Ids.fromBytes(run),
                r.get("action", String.class), r.get("object_type", String.class), r.get("object_id", String.class),
                r.get("object_version", String.class), node, r.get("trace_id", String.class),
                instant(r.get("occurred_at", LocalDateTime.class)));
    }
    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private static Instant instant(LocalDateTime v) { return v == null ? null : v.toInstant(ZoneOffset.UTC); }
}
