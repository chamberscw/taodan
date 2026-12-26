package com.loomai.control.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import com.loomai.control.common.ProblemDetailsAdvisor;
import com.loomai.control.common.RequestIdFilter;
import com.loomai.control.common.WorkspaceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Set;

/**
 * FR-01/ChangeSet platform idempotency: reserve (tenant, actor, method+path, key)
 * before work, replay the stored JSON response, and reject a different request
 * hash or an in-flight duplicate with 409. Records live for 7 days.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class IdempotencyFilter extends OncePerRequestFilter {
    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final int MAX_KEY = 128;
    private final DSLContext db;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;

    public IdempotencyFilter(DSLContext db, WorkspaceContext workspace, ObjectMapper json) {
        this.db = db; this.workspace = workspace; this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String rawKey = request.getHeader("Idempotency-Key");
        String path = request.getRequestURI();
        String contentType = request.getContentType();
        if (!MUTATING.contains(request.getMethod()) || rawKey == null || rawKey.isBlank()
                || path.startsWith("/v1/auth/") || path.equals("/v1/health")
                || (contentType != null && contentType.startsWith("multipart/"))) {
            chain.doFilter(request, response); return;
        }
        String key = rawKey.trim();
        if (key.length() > MAX_KEY || key.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            problem(request, response, 400, "IDEMPOTENCY_KEY_INVALID", "Idempotency-Key must be 1-128 printable characters"); return;
        }
        byte[] body = request.getInputStream().readAllBytes();
        CachedBodyRequest cached = new CachedBodyRequest(request, body);
        String scope = request.getMethod() + " " + path;
        String hash = hash(request.getMethod(), path, request.getQueryString(), body);
        java.util.UUID tenant = workspace.tenantId(), actor = workspace.actorId();
        Record existing = find(tenant, actor, scope, key);

        if (existing != null) {
            if (expired(existing)) {
                delete(tenant, actor, scope, key);
            } else {
                if (!hash.equals(existing.get("request_hash", String.class))) {
                    problem(request, response, 409, "IDEMPOTENCY_CONFLICT", "Idempotency-Key was already used for a different request"); return;
                }
                int status = existing.get("response_status", Integer.class);
                if (status == 0) {
                    problem(request, response, 409, "IDEMPOTENCY_IN_PROGRESS", "The same Idempotency-Key request is still in progress"); return;
                }
                replay(request, response, existing, status); return;
            }
        }

        try {
            db.execute("insert into ops.idempotency_key (tenant_id, actor_id, scope, key_value, request_hash, response_status, "
                            + "response_body, response_content_type, expires_at, created_at) values (?, ?, ?, ?, ?, 0, null, null, "
                            + "date_add(current_timestamp(6), interval 7 day), current_timestamp(6))",
                    Ids.binary(tenant), Ids.binary(actor), scope, key, hash);
        } catch (DataAccessException e) {
            Record racing = find(tenant, actor, scope, key);
            if (racing != null && hash.equals(racing.get("request_hash", String.class))
                    && racing.get("response_status", Integer.class) > 0) {
                replay(request, response, racing, racing.get("response_status", Integer.class)); return;
            }
            problem(request, response, 409, "IDEMPOTENCY_IN_PROGRESS", "The same Idempotency-Key request is still in progress"); return;
        }

        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(cached, wrapped);
        } catch (IOException | ServletException | RuntimeException e) {
            cleanup(tenant, actor, scope, key);
            try { wrapped.copyBodyToResponse(); } catch (IOException ignored) { }
            throw e;
        }
        int status = wrapped.getStatus();
        if (status >= 500) {
            cleanup(tenant, actor, scope, key);
        } else {
            byte[] raw = wrapped.getContentAsByteArray();
            String bodyJson = raw.length == 0 ? null : json.writeValueAsString(new String(raw, StandardCharsets.UTF_8));
            String responseContentType = wrapped.getContentType() == null ? MediaType.APPLICATION_JSON_VALUE : wrapped.getContentType();
            db.execute("update ops.idempotency_key set response_status = ?, response_body = ?, response_content_type = ? "
                            + "where tenant_id = ? and actor_id = ? and scope = ? and key_value = ?",
                    status, bodyJson, responseContentType, Ids.binary(tenant), Ids.binary(actor), scope, key);
        }
        wrapped.copyBodyToResponse();
    }

    private Record find(java.util.UUID tenant, java.util.UUID actor, String scope, String key) {
        return db.fetchOne("select request_hash, response_status, response_body, response_content_type, expires_at "
                        + "from ops.idempotency_key where tenant_id = ? and actor_id = ? and scope = ? and key_value = ?",
                Ids.binary(tenant), Ids.binary(actor), scope, key);
    }
    private boolean expired(Record r) {
        LocalDateTime at = r.get("expires_at", LocalDateTime.class);
        return at == null || !at.isAfter(LocalDateTime.now(ZoneOffset.UTC));
    }
    private void delete(java.util.UUID tenant, java.util.UUID actor, String scope, String key) {
        db.execute("delete from ops.idempotency_key where tenant_id = ? and actor_id = ? and scope = ? and key_value = ? and expires_at <= current_timestamp(6)",
                Ids.binary(tenant), Ids.binary(actor), scope, key);
    }
    private void cleanup(java.util.UUID tenant, java.util.UUID actor, String scope, String key) {
        db.execute("delete from ops.idempotency_key where tenant_id = ? and actor_id = ? and scope = ? and key_value = ? and response_status = 0",
                Ids.binary(tenant), Ids.binary(actor), scope, key);
    }

    private void replay(HttpServletRequest request, HttpServletResponse response, Record r, int status) throws IOException {
        response.setStatus(status);
        response.setHeader("Idempotency-Replayed", "true");
        String contentType = r.get("response_content_type", String.class);
        if (contentType != null) response.setContentType(contentType);
        String body = r.get("response_body", String.class);
        if (body != null) {
            // The response_body JSON column stores the original body as a JSON string scalar.
            response.getOutputStream().write(json.readTree(body).asText().getBytes(StandardCharsets.UTF_8));
        }
    }

    private void problem(HttpServletRequest request, HttpServletResponse response, int status, String code, String detail) throws IOException {
        if (response.isCommitted()) return;
        ProblemDetailsAdvisor.Problem body = new ProblemDetailsAdvisor.Problem(
                "https://loom.dev/problems/" + code.toLowerCase().replace('_', '-'), HttpStatus.valueOf(status).getReasonPhrase(),
                status, detail, code, String.valueOf(request.getAttribute(RequestIdFilter.ATTRIBUTE)), false, null);
        response.setStatus(status); response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE); response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), body);
    }

    private static String hash(String method, String path, String query, byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(method.getBytes(StandardCharsets.UTF_8)); md.update((byte) '\n');
            md.update(path.getBytes(StandardCharsets.UTF_8)); md.update((byte) '\n');
            md.update((query == null ? "" : query).getBytes(StandardCharsets.UTF_8)); md.update((byte) '\n');
            md.update(body);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        CachedBodyRequest(HttpServletRequest request, byte[] body) { super(request); this.body = body; }
        @Override public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return in.read(); }
                @Override public int read(byte[] b, int off, int len) { return in.read(b, off, len); }
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { }
            };
        }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8)); }
        @Override public int getContentLength() { return body.length; }
        @Override public long getContentLengthLong() { return body.length; }
    }
}
