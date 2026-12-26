package com.loomai.control.agent;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AgentRunController {
    private final AgentRunService service;
    public AgentRunController(AgentRunService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/agent-runs")
    public List<AgentRunService.AgentRunView> list(@PathVariable UUID projectId) { return service.list(projectId); }

    @PostMapping("/v1/projects/{projectId}/agent-runs")
    @ResponseStatus(HttpStatus.CREATED)
    public AgentRunService.AgentRunView create(@PathVariable UUID projectId, @RequestBody AgentRunService.CreateRequest request) {
        return service.create(projectId, request);
    }

    @GetMapping("/v1/agent-runs/{runId}")
    public AgentRunService.RunDetail detail(@PathVariable UUID runId) { return service.detail(runId); }

    @PostMapping("/v1/agent-runs/{runId}/execute")
    public AgentRunService.RunDetail execute(@PathVariable UUID runId) { return service.execute(runId); }

    @PostMapping("/v1/agent-runs/{runId}/cancel")
    public AgentRunService.RunDetail cancel(@PathVariable UUID runId) { return service.cancel(runId); }
}
