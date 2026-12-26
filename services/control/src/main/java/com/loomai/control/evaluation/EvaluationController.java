package com.loomai.control.evaluation;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class EvaluationController {
    private final EvaluationService service;
    public EvaluationController(EvaluationService service) { this.service = service; }

    @GetMapping("/v1/evaluations/baseline")
    public EvaluationService.BaselineView baseline() { return service.baseline(); }

    @PostMapping("/v1/evaluations/baseline/runs")
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public EvaluationService.RunView run(@RequestBody EvaluationService.RunRequest request) { return service.run(request); }

    @GetMapping("/v1/evaluations/baseline/runs")
    public List<EvaluationService.RunView> runs(@RequestParam(defaultValue = "20") int limit) { return service.runs(limit); }
}
