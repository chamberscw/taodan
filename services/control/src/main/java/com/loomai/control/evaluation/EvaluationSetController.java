package com.loomai.control.evaluation;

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
public class EvaluationSetController {
    private final EvaluationSetService service;
    public EvaluationSetController(EvaluationSetService service) { this.service = service; }

    @GetMapping("/v1/evaluation-sets")
    public List<EvaluationSetService.SetView> list(@RequestParam(required = false) UUID projectId) { return service.list(projectId); }

    @PostMapping("/v1/evaluation-sets")
    @ResponseStatus(HttpStatus.CREATED)
    public EvaluationSetService.SetView create(@RequestBody EvaluationSetService.CreateSetRequest request) { return service.create(request); }

    @GetMapping("/v1/evaluation-sets/{setId}")
    public EvaluationSetService.SetView get(@PathVariable UUID setId) { return service.get(setId); }

    @PostMapping("/v1/evaluation-sets/{setId}/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public EvaluationSetService.RunView run(@PathVariable UUID setId, @RequestBody EvaluationSetService.RunRequest request) { return service.run(setId, request); }

    @GetMapping("/v1/evaluation-set-runs/{runId}")
    public EvaluationSetService.RunView getRun(@PathVariable UUID runId) { return service.getRun(runId); }
}
