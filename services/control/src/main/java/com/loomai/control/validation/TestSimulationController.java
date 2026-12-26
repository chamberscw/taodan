package com.loomai.control.validation;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class TestSimulationController {
    private final TestSimulationService service;
    public TestSimulationController(TestSimulationService service) { this.service = service; }

    @PostMapping("/v1/test-cases/{artifactId}/simulate")
    public TestSimulationService.SimulationResponse simulate(@PathVariable UUID artifactId) {
        return service.simulate(artifactId);
    }
}
