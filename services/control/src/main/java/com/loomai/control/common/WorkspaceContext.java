package com.loomai.control.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Request identity context. The servlet identity filter binds the verified
 * session/default identity for the current request; services keep calling the
 * same accessors. In production this bean is fed by the OIDC edge adapter.
 */
@Component
public class WorkspaceContext {
    private final UUID defaultTenantId;
    private final UUID defaultActorId;
    private static final ThreadLocal<Identity> CURRENT = new ThreadLocal<>();

    public WorkspaceContext(@Value("${loom.demo-tenant-id}") String tenantId,
                            @Value("${loom.demo-actor-id}") String actorId) {
        this.defaultTenantId = UUID.fromString(tenantId);
        this.defaultActorId = UUID.fromString(actorId);
    }

    public void bind(UUID tenantId, UUID actorId) {
        CURRENT.set(new Identity(tenantId, actorId));
    }

    public void clear() {
        CURRENT.remove();
    }

    public boolean isBound() { return CURRENT.get() != null; }

    public UUID tenantId() {
        Identity current = CURRENT.get();
        return current == null ? defaultTenantId : current.tenantId();
    }

    public UUID actorId() {
        Identity current = CURRENT.get();
        return current == null ? defaultActorId : current.actorId();
    }

    public record Identity(UUID tenantId, UUID actorId) {}
}
