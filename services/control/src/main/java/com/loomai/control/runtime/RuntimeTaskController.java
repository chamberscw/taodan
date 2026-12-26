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
public class RuntimeTaskController {
    private final ProcessRuntimeService service;
    public RuntimeTaskController(ProcessRuntimeService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/tasks")
    public List<ProcessRuntimeService.TaskView> tasks(@PathVariable UUID projectId,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(required = false, defaultValue = "true") boolean mine) {
        return service.listProjectTasks(projectId, status, mine);
    }

    @GetMapping("/v1/tasks/{taskId}")
    public ProcessRuntimeService.TaskDetail task(@PathVariable UUID taskId) { return service.detail(taskId); }

    @PostMapping("/v1/tasks/{taskId}/actions")
    public ProcessRuntimeService.TaskDetail act(@PathVariable UUID taskId,
                                                @RequestBody ProcessRuntimeService.TaskActionRequest request) {
        return service.act(taskId, request);
    }

    @GetMapping("/v1/instances/{instanceId}/tasks")
    public List<ProcessRuntimeService.TaskView> instanceTasks(@PathVariable UUID instanceId) { return service.listInstanceTasks(instanceId); }

    @GetMapping("/v1/instances/{instanceId}/timeline")
    public List<ProcessRuntimeService.ActionView> timeline(@PathVariable UUID instanceId) { return service.timeline(instanceId); }

    @PostMapping("/v1/instances/{instanceId}/withdraw")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable UUID instanceId, @RequestBody(required = false) ProcessRuntimeService.ReasonRequest request) {
        service.withdraw(instanceId, request);
    }

    @PostMapping("/v1/instances/{instanceId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID instanceId, @RequestBody(required = false) ProcessRuntimeService.ReasonRequest request) {
        service.cancel(instanceId, request);
    }

    @GetMapping("/v1/projects/{projectId}/notifications")
    public List<ProcessRuntimeService.NotificationView> notifications(@PathVariable UUID projectId,
                                                                       @RequestParam(required = false, defaultValue = "false") boolean unreadOnly) {
        return service.notifications(projectId, unreadOnly);
    }

    @PostMapping("/v1/notifications/{notificationId}/read")
    public ProcessRuntimeService.NotificationView markRead(@PathVariable UUID notificationId) {
        return service.markRead(notificationId);
    }
}
