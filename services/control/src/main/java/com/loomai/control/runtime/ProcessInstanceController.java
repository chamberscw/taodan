package com.loomai.control.runtime;

import org.springframework.http.HttpStatus;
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
public class ProcessInstanceController {
    private final ProcessInstanceService service;
    public ProcessInstanceController(ProcessInstanceService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/instances")
    public List<ProcessInstanceService.InstanceView> list(@PathVariable UUID projectId,
                                                           @RequestParam(required = false) String status) { return service.list(projectId, status); }

    @GetMapping("/v1/projects/{projectId}/runtime-processes")
    public List<ProcessInstanceService.StartableProcessView> startableProcesses(@PathVariable UUID projectId,
                                                                                 @RequestParam(required = false) String definitionSource) {
        return service.listStartableProcesses(projectId, definitionSource);
    }

    @PostMapping("/v1/projects/{projectId}/instances")
    @ResponseStatus(HttpStatus.CREATED)
    public ProcessInstanceService.InstanceView create(@PathVariable UUID projectId,
                                                       @RequestBody ProcessInstanceService.CreateInstanceRequest request) { return service.create(projectId, request); }

    @GetMapping("/v1/instances/{instanceId}")
    public ProcessInstanceService.InstanceView get(@PathVariable UUID instanceId) { return service.get(instanceId); }

    @GetMapping("/v1/instances/{instanceId}/detail")
    public ProcessInstanceService.InstanceDetailView detail(@PathVariable UUID instanceId) { return service.detail(instanceId); }

    @PostMapping("/v1/projects/{projectId}/instance-migrations/preflight")
    public ProcessInstanceService.MigrationView preflight(@PathVariable UUID projectId,
                                                           @RequestBody ProcessInstanceService.PreflightRequest request) { return service.preflight(projectId, request); }

    @GetMapping("/v1/instance-migrations/{migrationId}")
    public ProcessInstanceService.MigrationView getMigration(@PathVariable UUID migrationId) {
        // list via package-private helper: use a tiny synthetic lookup through preflight result is not possible; implemented below
        return service.migrationById(migrationId);
    }

    @PostMapping("/v1/instance-migrations/{migrationId}/execute")
    public ProcessInstanceService.MigrationView execute(@PathVariable UUID migrationId) { return service.execute(migrationId); }
}
