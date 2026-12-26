package com.loomai.control.collaboration;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class LocalSuggestionController {
    private final LocalSuggestionService service;
    public LocalSuggestionController(LocalSuggestionService service) { this.service = service; }

    @PostMapping("/v1/artifacts/{artifactId}/local-suggestions")
    @ResponseStatus(HttpStatus.CREATED)
    public LocalSuggestionService.SuggestionView create(@PathVariable UUID artifactId,
                                                         @RequestBody LocalSuggestionService.CreateRequest request) { return service.create(artifactId, request); }

    @GetMapping("/v1/local-suggestions/{suggestionId}")
    public LocalSuggestionService.SuggestionView get(@PathVariable UUID suggestionId) { return service.get(suggestionId); }

    @PostMapping("/v1/local-suggestions/{suggestionId}/accept")
    public LocalSuggestionService.AcceptResult accept(@PathVariable UUID suggestionId) { return service.accept(suggestionId); }

    @PostMapping("/v1/local-suggestions/{suggestionId}/ignore")
    public LocalSuggestionService.SuggestionView ignore(@PathVariable UUID suggestionId) { return service.ignore(suggestionId); }
}
