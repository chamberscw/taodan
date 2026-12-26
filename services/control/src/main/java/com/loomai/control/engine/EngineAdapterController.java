package com.loomai.control.engine;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/engine-adapters")
public class EngineAdapterController {
    private final EngineAdapterService service;
    private final EngineCapabilityRegistry registry;

    public EngineAdapterController(EngineAdapterService service, EngineCapabilityRegistry registry) {
        this.service = service;
        this.registry = registry;
    }

    @GetMapping
    public List<EngineCapabilityRegistry.Capability> capabilities() { return registry.list(); }

    @PostMapping("/{engine}/validate")
    public EngineAdapterService.ValidationResult validate(@PathVariable String engine, @RequestBody JsonNode content) {
        return service.validate(engine, content);
    }

    @PostMapping("/{engine}/compile")
    public EngineAdapterService.CompileResult compile(@PathVariable String engine, @RequestBody JsonNode content) {
        return service.compile(engine, content);
    }

    @PostMapping("/{engine}/simulate")
    public EngineAdapterService.SimulationResult simulate(@PathVariable String engine,
                                                          @RequestBody EngineAdapterService.SimulationRequest request) {
        return service.simulate(engine, request);
    }
}
