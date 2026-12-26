package com.loomai.control.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.WorkspaceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Resolves bearer token (or compatibility demo default) into a request-scoped WorkspaceContext. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class IdentityContextFilter extends OncePerRequestFilter {
    public static final String MODE_ATTRIBUTE = "loom.authMode";
    private final IdentitySessionService sessions;
    private final OidcIdentityService oidc;
    private final WorkspaceContext workspace;
    private final ObjectMapper json;
    private final boolean requireAuth;

    public IdentityContextFilter(IdentitySessionService sessions, OidcIdentityService oidc, WorkspaceContext workspace,
                                 ObjectMapper json, @Value("${loom.identity.require-auth:false}") boolean requireAuth) {
        this.sessions = sessions; this.oidc = oidc; this.workspace = workspace; this.json = json; this.requireAuth = requireAuth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!path.startsWith("/v1/")) { chain.doFilter(request, response); return; }
        boolean publicPath = path.equals("/v1/health") || "OPTIONS".equals(request.getMethod())
                || ("POST".equals(request.getMethod()) && path.equals("/v1/auth/demo-sessions"))
                || ("GET".equals(request.getMethod()) && path.equals("/v1/auth/demo-identities"));
        String header = request.getHeader("Authorization");
        String token = header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)
                ? header.substring(7).trim() : null;
        try {
            if (token != null && !token.isEmpty() && oidc.enabled() && oidc.looksLikeJwt(token)) {
                Optional<OidcIdentityService.Identity> identity = oidc.resolve(token);
                if (identity.isEmpty()) { unauthorized(request, response, "AUTH_TOKEN_INVALID", "Bearer token is invalid, expired or revoked"); return; }
                workspace.bind(identity.get().tenantId(), identity.get().userId());
                request.setAttribute(MODE_ATTRIBUTE, "oidc");
            } else if (token != null && !token.isEmpty()) {
                Optional<IdentitySessionService.ResolvedSession> resolved = sessions.resolve(token);
                if (resolved.isEmpty()) { unauthorized(request, response, "AUTH_TOKEN_INVALID", "Bearer token is invalid, expired or revoked"); return; }
                workspace.bind(resolved.get().tenantId(), resolved.get().userId());
                request.setAttribute(MODE_ATTRIBUTE, "session");
            } else if (requireAuth && !publicPath) {
                unauthorized(request, response, "UNAUTHENTICATED", "Authentication is required");
                return;
            } else {
                UUID tenantId = workspace.tenantId();
                UUID actorId = workspace.actorId();
                workspace.bind(tenantId, actorId);
                request.setAttribute(MODE_ATTRIBUTE, publicPath ? "public" : "demo-default");
            }
            chain.doFilter(request, response);
        } finally {
            workspace.clear();
        }
    }

    private void unauthorized(HttpServletRequest request, HttpServletResponse response, String code, String detail) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "https://loom.dev/problems/" + code.toLowerCase().replace('_', '-'));
        body.put("title", "Unauthorized"); body.put("status", 401); body.put("detail", detail);
        body.put("code", code); body.put("traceId", request.getAttribute("loom.requestId"));
        body.put("retryable", false);
        json.writeValue(response.getOutputStream(), body);
    }
}
