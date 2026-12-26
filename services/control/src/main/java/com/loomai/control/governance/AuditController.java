package com.loomai.control.governance;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class AuditController {
    private final AuditTrailService service;

    public AuditController(AuditTrailService service) { this.service = service; }

    @GetMapping("/v1/audit-events")
    public List<AuditTrailService.EventView> list(
            @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) String actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String objectType,
            @RequestParam(required = false) String objectId,
            @RequestParam(defaultValue = "100") int limit) {
        return service.list(projectId, actorId, action, objectType, objectId, limit);
    }
}
