package com.loomai.control.project;

import com.loomai.control.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/v1/projects")
public class ProjectController {
    private final ProjectService service;
    private final ProjectDeletionService deletion;

    public ProjectController(ProjectService service, ProjectDeletionService deletion) {
        this.service = service;
        this.deletion = deletion;
    }

    @GetMapping
    public PageResponse<Project> list() {
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<Project> create(@Valid @RequestBody CreateProjectRequest request) {
        Project project = service.create(request);
        return ResponseEntity.created(java.net.URI.create("/v1/projects/" + project.id())).body(project);
    }

    @GetMapping("/{projectId}")
    public Project get(@PathVariable UUID projectId) {
        return service.get(projectId);
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID projectId) {
        deletion.delete(projectId);
    }
}
