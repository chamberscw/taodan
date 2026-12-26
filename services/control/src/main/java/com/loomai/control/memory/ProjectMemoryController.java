package com.loomai.control.memory;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class ProjectMemoryController {
    private final ProjectMemoryService service;
    public ProjectMemoryController(ProjectMemoryService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/memories")
    public List<ProjectMemoryService.MemoryView> list(@PathVariable UUID projectId, @RequestParam(required = false) String query,
                                                      @RequestParam(required = false) String status, @RequestParam(required = false) String kind) {
        return service.list(projectId, query, status, kind);
    }
    @GetMapping("/v1/projects/{projectId}/memories/context")
    public List<ProjectMemoryService.MemoryView> context(@PathVariable UUID projectId, @RequestParam(required = false) String query) {
        return service.context(projectId, query);
    }
    @PostMapping("/v1/projects/{projectId}/memories")
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectMemoryService.MemoryView create(@PathVariable UUID projectId, @RequestBody ProjectMemoryService.CreateRequest request) {
        return service.create(projectId, request);
    }
    @GetMapping("/v1/project-memories/{memoryId}")
    public ProjectMemoryService.MemoryView get(@PathVariable UUID memoryId) { return service.get(memoryId); }
    @PutMapping("/v1/project-memories/{memoryId}")
    public ProjectMemoryService.MemoryView update(@PathVariable UUID memoryId, @RequestBody ProjectMemoryService.UpdateRequest request) {
        return service.update(memoryId, request);
    }
    @PostMapping("/v1/project-memories/{memoryId}/confirm")
    public ProjectMemoryService.MemoryView confirm(@PathVariable UUID memoryId) { return service.confirm(memoryId); }
    @PostMapping("/v1/project-memories/{memoryId}/expire")
    public ProjectMemoryService.MemoryView expire(@PathVariable UUID memoryId) { return service.expire(memoryId); }
    @DeleteMapping("/v1/project-memories/{memoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forget(@PathVariable UUID memoryId) { service.forget(memoryId); }
}
