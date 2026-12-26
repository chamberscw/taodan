package com.loomai.control.validation;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class AutoFixController {
    private final AutoFixService service;
    public AutoFixController(AutoFixService service) { this.service = service; }

    @PostMapping("/v1/change-sets/{changeSetId}/auto-fix")
    public AutoFixService.AutoFixResult autoFix(@PathVariable UUID changeSetId) { return service.autoFix(changeSetId); }
}
