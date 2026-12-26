package com.loomai.control.identity;

import com.loomai.control.access.AccessService;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.governance.AuditTrailService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Development identity adapter. Production replaces this with the OIDC edge:
 * the caller gets an opaque bearer token bound to a tenant/user by the server,
 * never by a client tenant header. Only token hashes are stored.
 */
@Service
public class IdentitySessionService {
    public record SessionView(UUID id, UUID tenantId, UUID userId, String token, Instant expiresAt, List<String> roles) {}
    public record ResolvedSession(UUID id, UUID tenantId, UUID userId) {}
    public record DemoIdentity(UUID userId, List<String> roles) {}

    private final DSLContext db;
    private final WorkspaceContext workspace;
    private final AccessService access;
    private final AuditTrailService audit;
    private final boolean demoEnabled;
    private final long ttlSeconds;

    public IdentitySessionService(DSLContext db, WorkspaceContext workspace, AccessService access, AuditTrailService audit,
                                  @Value("${loom.identity.demo-session-enabled:true}") boolean demoEnabled,
                                  @Value("${loom.identity.session-ttl-seconds:3600}") long ttlSeconds) {
        this.db = db; this.workspace = workspace; this.access = access; this.audit = audit;
        this.demoEnabled = demoEnabled; this.ttlSeconds = Math.min(Math.max(ttlSeconds, 60), 86400);
    }

    public SessionView issue(UUID userId) {
        if (!demoEnabled) throw ApiException.forbidden("DEMO_SESSION_DISABLED", "Demo identity sessions are disabled");
        if (userId == null) throw ApiException.badRequest("USER_ID_REQUIRED", "userId is required");
        UUID tenantId = workspace.tenantId();
        if (!access.hasAnyActiveRole(tenantId, userId)) throw ApiException.notFound("USER_NOT_FOUND", "User not found");
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String token = HexFormat.of().formatHex(raw);
        UUID id = Ids.uuidv7();
        db.execute("insert into control.identity_session (id, tenant_id, user_id, token_hash, expires_at, created_at) "
                        + "values (?, ?, ?, ?, date_add(current_timestamp(6), interval ? second), current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(userId), sha256(token), ttlSeconds);
        Instant expires = db.fetchOne("select expires_at from control.identity_session where tenant_id = ? and id = ?",
                        Ids.binary(tenantId), Ids.binary(id))
                .get("expires_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
        audit.record(null, "user", userId.toString(), null, "auth.demo_session_issued", "identitySession", id.toString(),
                null, Map.of("userId", userId.toString(), "expiresAt", expires.toString()));
        return new SessionView(id, tenantId, userId, token, expires, roles(tenantId, userId));
    }

    public Optional<ResolvedSession> resolve(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        Record r = db.fetchOne("select id, tenant_id, user_id, expires_at, revoked_at from control.identity_session where token_hash = ?",
                sha256(token));
        if (r == null || r.get("revoked_at", LocalDateTime.class) != null) return Optional.empty();
        Instant expires = r.get("expires_at", LocalDateTime.class).toInstant(ZoneOffset.UTC);
        if (!expires.isAfter(Instant.now())) return Optional.empty();
        return Optional.of(new ResolvedSession(Ids.fromBytes(r.get("id", byte[].class)),
                Ids.fromBytes(r.get("tenant_id", byte[].class)), Ids.fromBytes(r.get("user_id", byte[].class))));
    }

    public void revoke(String token) {
        if (token == null || token.isBlank()) return;
        Record r = db.fetchOne("select id, tenant_id, user_id from control.identity_session where tenant_id = ? and token_hash = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), sha256(token));
        int changed = db.execute("update control.identity_session set revoked_at = current_timestamp(6) where tenant_id = ? and token_hash = ? and revoked_at is null",
                Ids.binary(workspace.tenantId()), sha256(token));
        if (changed == 1 && r != null) {
            audit.record(null, "user", Ids.fromBytes(r.get("user_id", byte[].class)).toString(), null,
                    "auth.demo_session_revoked", "identitySession",
                    Ids.fromBytes(r.get("id", byte[].class)).toString(), null, Map.of("tenantId", workspace.tenantId().toString()));
        }
    }

    public List<DemoIdentity> demoIdentities() {
        if (!demoEnabled) return List.of();
        java.util.Map<UUID, java.util.Set<String>> grouped = new java.util.LinkedHashMap<>();
        db.fetch("""
                select user_id, role_code from control.platform_role_assignment where tenant_id = ? and revoked_at is null
                union select user_id, role_code from control.project_role_assignment where tenant_id = ? and revoked_at is null
                """, Ids.binary(workspace.tenantId()), Ids.binary(workspace.tenantId())).forEach(r -> {
            UUID userId = Ids.fromBytes(r.get("user_id", byte[].class));
            grouped.computeIfAbsent(userId, k -> new java.util.TreeSet<>()).add(r.get("role_code", String.class));
        });
        return grouped.entrySet().stream().map(e -> new DemoIdentity(e.getKey(), List.copyOf(e.getValue()))).toList();
    }

    private List<String> roles(UUID tenantId, UUID userId) {
        return db.fetch("""
                select role_code from control.platform_role_assignment where tenant_id = ? and user_id = ? and revoked_at is null
                union select role_code from control.project_role_assignment where tenant_id = ? and user_id = ? and revoked_at is null
                order by role_code
                """, Ids.binary(tenantId), Ids.binary(userId), Ids.binary(tenantId), Ids.binary(userId))
                .map(r -> r.get("role_code", String.class));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
