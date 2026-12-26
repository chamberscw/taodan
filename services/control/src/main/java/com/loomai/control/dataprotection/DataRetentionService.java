package com.loomai.control.dataprotection;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.governance.AuditTrailService;
import com.loomai.control.common.WorkspaceContext;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/** Runs deterministic retention cleanup for expired ephemeral rows; immutable audit rows are never deleted. */
@Service
public class DataRetentionService {
    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final AuditTrailService audit;
    private final int retentionDays;

    public DataRetentionService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, AuditTrailService audit,
                                @Value("${loom.data-protection.retention-days:30}") int retentionDays) {
        this.db = db; this.json = json; this.workspace = workspace; this.audit = audit;
        this.retentionDays = Math.max(1, Math.min(retentionDays, 3650));
    }

    @Transactional
    public Map<String, Object> purge() {
        int days = retentionDays;
        int sessions = db.execute("delete from control.identity_session where tenant_id = ? and expires_at < date_sub(current_timestamp(6), interval ? day)",
                Ids(), days);
        int idem = db.execute("delete from ops.idempotency_key where tenant_id = ? and expires_at < date_sub(current_timestamp(6), interval ? day)", Ids(), days);
        int notes = db.execute("delete from control.runtime_notification where tenant_id = ? and created_at < date_sub(current_timestamp(6), interval ? day)", Ids(), days);
        int outbox = db.execute("delete from ops.outbox_event where tenant_id = ? and status = 'PUBLISHED' and published_at < date_sub(current_timestamp(6), interval ? day)", Ids(), days);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("retentionDays", days); result.put("identitySessionsDeleted", sessions); result.put("idempotencyKeysDeleted", idem);
        result.put("notificationsDeleted", notes); result.put("outboxEventsDeleted", outbox); result.put("auditEventsRetained", true);
        audit.record(null, "user", workspace.actorId().toString(), null, "data.retention_purged", "retention", workspace.tenantId().toString(), null, result);
        return result;
    }
    private byte[] Ids() { return com.loomai.control.common.Ids.binary(workspace.tenantId()); }
}
