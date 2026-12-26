package com.loomai.control.release;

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
public class ReleaseGovernanceController {
    private final ReleaseGovernanceService governance;
    private final ReleaseApprovalService approvals;
    public ReleaseGovernanceController(ReleaseGovernanceService governance, ReleaseApprovalService approvals) {
        this.governance = governance; this.approvals = approvals;
    }

    @GetMapping("/v1/releases/{releaseId}/notes")
    public ReleaseGovernanceService.ReleaseNotes notes(@PathVariable UUID releaseId) { return governance.notes(releaseId); }

    @GetMapping("/v1/releases/{releaseId}/impact")
    public ReleaseGovernanceService.ReleaseImpact impact(@PathVariable UUID releaseId) { return governance.impact(releaseId); }

    @GetMapping("/v1/releases/{releaseId}/rollback-impact")
    public ReleaseGovernanceService.RollbackImpact rollbackImpact(@PathVariable UUID releaseId) { return governance.rollbackImpact(releaseId); }

    @PostMapping("/v1/releases/{releaseId}/approval-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public ReleaseApprovalService.ApprovalView request(@PathVariable UUID releaseId,
                                                       @RequestBody(required = false) ReleaseApprovalService.RequestApproval request) {
        return approvals.request(releaseId, request);
    }

    @GetMapping("/v1/releases/{releaseId}/approvals")
    public List<ReleaseApprovalService.ApprovalView> list(@PathVariable UUID releaseId) { return approvals.list(releaseId); }

    @GetMapping("/v1/release-approvals/{approvalId}")
    public ReleaseApprovalService.ApprovalView get(@PathVariable UUID approvalId) { return approvals.get(approvalId); }

    @PostMapping("/v1/release-approvals/{approvalId}/decide")
    public ReleaseApprovalService.ApprovalView decide(@PathVariable UUID approvalId,
                                                       @RequestBody ReleaseApprovalService.DecisionRequest request) {
        return approvals.decide(approvalId, request);
    }
}
