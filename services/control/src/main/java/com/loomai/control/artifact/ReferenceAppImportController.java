package com.loomai.control.artifact;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class ReferenceAppImportController {
    private final ReferenceAppImportService service;
    public ReferenceAppImportController(ReferenceAppImportService service) { this.service = service; }

    @PostMapping("/v1/projects/{projectId}/reference-apps/import")
    @ResponseStatus(HttpStatus.CREATED)
    public ReferenceAppImportService.ImportResult importApp(@PathVariable UUID projectId,
                                                             @RequestBody ReferenceAppImportService.ImportRequest request) {
        return service.importApp(projectId, request);
    }
}
