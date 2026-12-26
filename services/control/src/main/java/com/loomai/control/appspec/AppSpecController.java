package com.loomai.control.appspec;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
public class AppSpecController {
    private final AppSpecService service;

    public AppSpecController(AppSpecService service) {
        this.service = service;
    }

    @GetMapping("/v1/requirements/{requirementId}/app-specs")
    public List<AppSpec> list(@PathVariable UUID requirementId) {
        return service.list(requirementId);
    }

    @PostMapping("/v1/requirements/{requirementId}/app-specs")
    public ResponseEntity<AppSpec> generate(@PathVariable UUID requirementId) {
        AppSpec spec = service.generateDraft(requirementId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/v1/app-specs/" + spec.id())).body(spec);
    }

    @GetMapping("/v1/app-specs/{appSpecId}")
    public AppSpec get(@PathVariable UUID appSpecId) {
        return service.get(appSpecId);
    }

    @PutMapping("/v1/app-specs/{appSpecId}")
    public AppSpec update(@PathVariable UUID appSpecId, @RequestBody UpdateAppSpecRequest request) {
        return service.updateDraft(appSpecId, request.content());
    }

    @PostMapping("/v1/app-specs/{appSpecId}/confirm")
    public AppSpec confirm(@PathVariable UUID appSpecId) {
        return service.confirm(appSpecId);
    }
}
