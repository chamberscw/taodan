package com.loomai.control.access;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AccessController {
    private final AccessService service;

    public AccessController(AccessService service) {
        this.service = service;
    }

    @GetMapping("/v1/access/catalog")
    public List<RoleView> catalog() {
        return service.catalog();
    }

    @GetMapping("/v1/access/me")
    public EffectiveAccessView me(@RequestParam(required = false) UUID projectId) {
        return service.me(projectId);
    }

    @GetMapping("/v1/access/assignments")
    public List<RoleAssignmentView> assignments(@RequestParam(required = false) UUID projectId) {
        return service.listAssignments(projectId);
    }

    @PostMapping("/v1/access/assignments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void assign(@RequestBody RoleAssignmentRequest request) {
        service.assign(request);
    }

    @DeleteMapping("/v1/access/assignments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@RequestParam UUID userId, @RequestParam String roleCode,
                       @RequestParam(required = false) UUID projectId) {
        service.revoke(userId, roleCode, projectId);
    }

    @PostMapping("/v1/access/evaluate")
    public AccessDecision evaluate(@RequestBody AccessEvaluationRequest request) {
        return service.evaluate(request);
    }
}
