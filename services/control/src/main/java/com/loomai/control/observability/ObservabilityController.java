package com.loomai.control.observability;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class ObservabilityController {
    private final ObservabilityService service;
    public ObservabilityController(ObservabilityService service) { this.service = service; }
    @GetMapping("/v1/observability/overview")
    public ObservabilityService.Overview overview() { return service.overview(); }
    @GetMapping("/v1/observability/alerts")
    public List<ObservabilityService.Alert> alerts() { return service.overview().alerts(); }
}
