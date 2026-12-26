package com.loomai.control.governance;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class AgentScopeController {
    private final AgentScopeService service;
    public AgentScopeController(AgentScopeService service) { this.service = service; }

    @PostMapping("/v1/agent-scopes")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentScopeService.ScopeView create(@RequestBody AgentScopeService.CreateRequest request) { return service.create(request); }

    @GetMapping("/v1/agent-scopes/{scopeId}")
    public AgentScopeService.ScopeView get(@PathVariable UUID scopeId) { return service.get(scopeId); }

    @PostMapping("/v1/agent-scopes/{scopeId}/authorize")
    public AgentScopeService.Decision authorize(@PathVariable UUID scopeId,
                                                @RequestBody AgentScopeService.AuthorizeRequest request) { return service.authorize(scopeId, request); }

    @PostMapping("/v1/agent-scopes/{scopeId}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID scopeId) { service.revoke(scopeId); }
}
