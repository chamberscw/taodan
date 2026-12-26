package com.loomai.control.collaboration;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class ElementLockController {
    private final ElementLockService service;
    public ElementLockController(ElementLockService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/locks")
    public List<ElementLockService.LockView> list(@PathVariable UUID projectId) { return service.list(projectId); }

    @PostMapping("/v1/projects/{projectId}/locks")
    @ResponseStatus(HttpStatus.CREATED)
    public ElementLockService.LockView create(@PathVariable UUID projectId,
                                               @RequestBody ElementLockService.CreateRequest request) { return service.create(projectId, request); }

    @DeleteMapping("/v1/locks/{lockId}")
    public ElementLockService.LockView release(@PathVariable UUID lockId) { return service.release(lockId); }
}
