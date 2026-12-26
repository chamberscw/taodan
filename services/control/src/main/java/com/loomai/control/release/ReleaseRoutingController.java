package com.loomai.control.release;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ReleaseRoutingController {
    private final ReleaseRoutingService service;
    public ReleaseRoutingController(ReleaseRoutingService service) { this.service = service; }

    @PostMapping("/v1/projects/{projectId}/runtime-routing/decide")
    public ReleaseRoutingService.RoutingDecision decide(@PathVariable UUID projectId,
                                                         @RequestBody(required = false) ReleaseRoutingService.RoutingRequest request) {
        return service.decide(projectId, request == null ? null : request.routingKey());
    }
}
