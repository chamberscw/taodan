package com.loomai.control.validation;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class TestCaseGenerationController {
    private final TestCaseGenerationService service;
    public TestCaseGenerationController(TestCaseGenerationService service) { this.service = service; }

    @PostMapping("/v1/projects/{projectId}/test-cases/generate")
    public TestCaseGenerationService.GenerationResult generate(@PathVariable UUID projectId,
                                                                @RequestBody(required = false) TestCaseGenerationService.GenerateRequest request) {
        return service.generate(projectId, request);
    }
}
