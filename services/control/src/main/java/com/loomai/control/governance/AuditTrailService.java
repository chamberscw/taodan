package com.loomai.control.governance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Append-only audit query + recorder. Existing flows keep writing ops.audit_event. */
@Service
public class AuditTrailService {
    public record EventView(UUID id, UUID projectId, String actorType, String actorId, UUID agentRunId,
                            String action, String objectType, String objectId, String objectVersion,
                            JsonNode detail, String traceId, Instant occurredAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;

    public AuditTrailService(DSLContext db, ObjectMapper json, WorkspaceContext workspace) {
        this.db = db; this.json = json; this.workspace = workspace;
    }

    public List<EventView> list(UUID projectId, String actorId, String action, String objectType, String objectId, int limit) {
        int n = Math.max(1, Math.min(limit <= 0 ? 100 : limit, 200));
        // Filters are pushed into SQL so the index on (tenant_id, occurred_at) is used and the
        // limit applies to matching rows only (no post-filtering of an arbitrary 500-row window).
        StringBuilder sql = new StringBuilder("""
                select id, project_id, actor_type, actor_id, agent_run_id, action, object_type, object_id,
                       object_version, detail, trace_id, occurred_at
                from ops.audit_event where tenant_id = ?""");
        List<Object> args = new ArrayList<>();
        args.add(Ids.binary(workspace.tenantId()));
        if (projectId != null) { sql.append(" and project_id = ?"); args.add(Ids.binary(projectId)); }
        if (actorId != null) { sql.append(" and actor_id = ?"); args.add(actorId); }
        if (action != null) { sql.append(" and action = ?"); args.add(action); }
        if (objectType != null) { sql.append(" and object_type = ?"); args.add(objectType); }
        if (objectId != null) { sql.append(" and object_id = ?"); args.add(objectId); }
        sql.append(" order by occurred_at desc, id desc limit ?");
        args.add(n);
        return db.fetch(sql.toString(), args.toArray()).map(this::map);
    }

    public void record(UUID projectId, String actorType, String actorId, UUID agentRunId, String action,
                       String objectType, String objectId, String objectVersion, Object detail) {
        String serialized = null;
        try { serialized = detail == null ? null : json.writeValueAsString(detail); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        db.execute("insert into ops.audit_event (id, tenant_id, project_id, actor_type, actor_id, agent_run_id, action, "
                        + "object_type, object_id, object_version, detail, trace_id, occurred_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp(6))",
                Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()),
                projectId == null ? null : Ids.binary(projectId), actorType, actorId,
                agentRunId == null ? null : Ids.binary(agentRunId), action, objectType, objectId, objectVersion,
                serialized, MDC.get("traceId"));
    }

    private EventView map(Record r) {
        byte[] project = r.get("project_id", byte[].class), run = r.get("agent_run_id", byte[].class);
        String detail = r.get("detail", String.class);
        return new EventView(Ids.fromBytes(r.get("id", byte[].class)), project == null ? null : Ids.fromBytes(project),
                r.get("actor_type", String.class), r.get("actor_id", String.class), run == null ? null : Ids.fromBytes(run),
                r.get("action", String.class), r.get("object_type", String.class), r.get("object_id", String.class),
                r.get("object_version", String.class), detail == null ? null : parse(detail), r.get("trace_id", String.class),
                instant(r.get("occurred_at", LocalDateTime.class)));
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { return json.getNodeFactory().textNode(value); }
    }
    private static Instant instant(LocalDateTime value) { return value == null ? null : value.toInstant(ZoneOffset.UTC); }
}
