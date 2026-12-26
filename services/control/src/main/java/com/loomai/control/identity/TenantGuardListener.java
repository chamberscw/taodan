package com.loomai.control.identity;

import com.loomai.control.common.WorkspaceContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runtime TenantGuard hook: every tenant-owned DML statement executed while a
 * request identity is bound must mention tenant_id. System-wide outbox polling
 * and pre-identity token resolution run before bind and are intentionally exempt.
 */
@Component
public class TenantGuardListener implements ExecuteListener {
    private static final Logger log = LoggerFactory.getLogger(TenantGuardListener.class);
    private final WorkspaceContext workspace;
    public TenantGuardListener(WorkspaceContext workspace) { this.workspace = workspace; }

    @Override
    public void executeStart(ExecuteContext ctx) {
        if (!workspace.isBound()) return;
        String sql = ctx.sql();
        if (sql == null) return;
        String lower = sql.toLowerCase();
        boolean dml = lower.contains("select ") || lower.contains("update ") || lower.contains("delete ") || lower.contains("insert ");
        boolean owned = lower.contains("control.") || lower.contains("assist.") || lower.contains("lowcode.") || lower.contains("ops.");
        if (!dml || !owned) return;
        if (lower.contains("tenant_id")) return;
        log.error("TENANT_GUARD_VIOLATION tenant={} sql={}", workspace.tenantId(), sql);
        throw new IllegalStateException("TENANT_GUARD_VIOLATION: tenant-owned SQL lacks tenant_id");
    }
}
