package com.loomai.control.identity;

import com.loomai.control.common.WorkspaceContext;
import org.jooq.ExecuteContext;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantGuardListenerTest {
    @Test
    void rejectsTenantOwnedSqlWithoutTenantPredicateWhileBound() {
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.isBound()).thenReturn(true);
        ExecuteContext ctx = mock(ExecuteContext.class);
        when(ctx.sql()).thenReturn("select name from control.project where id = ?");
        TenantGuardListener guard = new TenantGuardListener(workspace);
        assertThatThrownBy(() -> guard.executeStart(ctx)).hasMessageContaining("TENANT_GUARD_VIOLATION");
    }

    @Test
    void allowsTenantPredicateAndUnboundSystemWorkerQueries() {
        WorkspaceContext workspace = mock(WorkspaceContext.class);
        when(workspace.isBound()).thenReturn(true);
        ExecuteContext ctx = mock(ExecuteContext.class);
        when(ctx.sql()).thenReturn("select name from control.project where tenant_id = ? and id = ?");
        TenantGuardListener guard = new TenantGuardListener(workspace);
        assertThatCode(() -> guard.executeStart(ctx)).doesNotThrowAnyException();
        when(workspace.isBound()).thenReturn(false);
        when(ctx.sql()).thenReturn("select id from ops.outbox_event where status = 'NEW'");
        assertThatCode(() -> guard.executeStart(ctx)).doesNotThrowAnyException();
    }
}
