package com.loomai.control.identity;

import com.loomai.control.common.WorkspaceContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class IdentitySessionController {
    private final IdentitySessionService service;
    private final WorkspaceContext workspace;
    public IdentitySessionController(IdentitySessionService service, WorkspaceContext workspace) {
        this.service = service; this.workspace = workspace;
    }

    public record IssueRequest(UUID userId) {}
    public record MeView(UUID tenantId, UUID userId, String authMode) {}

    @PostMapping("/v1/auth/demo-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public IdentitySessionService.SessionView issue(@RequestBody IssueRequest request) {
        return service.issue(request == null ? null : request.userId());
    }

    @GetMapping("/v1/auth/demo-identities")
    public List<IdentitySessionService.DemoIdentity> demoIdentities() { return service.demoIdentities(); }

    @GetMapping("/v1/auth/me")
    public MeView me(HttpServletRequest request) {
        return new MeView(workspace.tenantId(), workspace.actorId(),
                String.valueOf(request.getAttribute(IdentityContextFilter.MODE_ATTRIBUTE)));
    }

    @DeleteMapping("/v1/auth/demo-sessions/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) service.revoke(header.substring(7).trim());
    }
}
