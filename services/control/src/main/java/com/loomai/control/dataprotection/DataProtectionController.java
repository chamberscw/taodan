package com.loomai.control.dataprotection;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
public class DataProtectionController {
    private final DataProtectionService protection;
    private final DataSubjectRequestService requests;
    private final DataRetentionService retention;
    public DataProtectionController(DataProtectionService protection, DataSubjectRequestService requests, DataRetentionService retention) {
        this.protection = protection; this.requests = requests; this.retention = retention;
    }

    @GetMapping("/v1/projects/{projectId}/data-protection/classification")
    public DataProtectionService.ClassificationView classification(@PathVariable UUID projectId) { return protection.classify(projectId); }

    @PostMapping("/v1/projects/{projectId}/data-protection/mask-preview")
    public DataProtectionService.MaskPreviewView mask(@PathVariable UUID projectId, @RequestBody DataProtectionService.MaskPreviewRequest request) {
        return protection.mask(projectId, request);
    }

    @GetMapping("/v1/projects/{projectId}/data-subject-requests")
    public List<DataSubjectRequestService.RequestView> requests(@PathVariable UUID projectId) { return requests.list(projectId); }

    @PostMapping("/v1/projects/{projectId}/data-subject-requests")
    public DataSubjectRequestService.RequestView create(@PathVariable UUID projectId, @RequestBody DataSubjectRequestService.CreateRequest request) {
        return requests.create(projectId, request);
    }

    @GetMapping("/v1/data-subject-requests/{requestId}")
    public DataSubjectRequestService.RequestView get(@PathVariable UUID requestId) { return requests.get(requestId); }

    @PostMapping("/v1/data-subject-requests/{requestId}/execute")
    public DataSubjectRequestService.RequestView execute(@PathVariable UUID requestId) { return requests.execute(requestId); }

    @PostMapping("/v1/data-protection/retention/purge")
    public Map<String, Object> purge() { return retention.purge(); }
}
