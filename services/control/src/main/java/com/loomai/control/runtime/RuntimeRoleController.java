package com.loomai.control.runtime;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class RuntimeRoleController {
    private final RuntimeRoleService service;
    public RuntimeRoleController(RuntimeRoleService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/runtime-roles")
    public List<RuntimeRoleService.RoleAssignmentView> list(@PathVariable UUID projectId, @RequestParam(required = false) UUID userId) {
        return service.list(projectId, userId);
    }

    @PostMapping("/v1/projects/{projectId}/runtime-roles")
    @ResponseStatus(HttpStatus.CREATED)
    public RuntimeRoleService.RoleAssignmentView grant(@PathVariable UUID projectId, @RequestBody RuntimeRoleService.GrantRequest request) {
        return service.grant(projectId, request);
    }

    @DeleteMapping("/v1/projects/{projectId}/runtime-roles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID projectId, @RequestParam UUID userId, @RequestParam String roleId) {
        service.revoke(projectId, userId, roleId);
    }
}
