package com.loomai.control.aigovernance;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AiCostController {
    private final AiCostService service;
    public AiCostController(AiCostService service) { this.service = service; }
    @GetMapping("/v1/projects/{projectId}/ai-budget")
    public AiCostService.BudgetOverview overview(@PathVariable UUID projectId) { return service.overview(projectId); }
    @PutMapping("/v1/projects/{projectId}/ai-budget")
    public AiCostService.BudgetPolicyView update(@PathVariable UUID projectId, @RequestBody AiCostService.UpdateBudgetRequest request) {
        return service.update(projectId, request);
    }
    @GetMapping("/v1/projects/{projectId}/ai-spend")
    public List<AiCostService.SpendEntryView> spend(@PathVariable UUID projectId, @RequestParam(defaultValue = "100") int limit) {
        return service.spend(projectId, limit);
    }
    @PostMapping("/v1/projects/{projectId}/ai-budget/adjustments")
    public AiCostService.SpendEntryView adjust(@PathVariable UUID projectId, @RequestBody AiCostService.AdjustmentRequest request) {
        return service.adjust(projectId, request);
    }
}
