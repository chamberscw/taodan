package com.loomai.control.assist;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
public class RuntimeAssistController {
    private final RuntimeAssistService service;
    public RuntimeAssistController(RuntimeAssistService service) { this.service = service; }

    @PostMapping("/v1/projects/{projectId}/assistant/suggestions")
    @ResponseStatus(HttpStatus.CREATED)
    public RuntimeAssistService.AssistantResponse create(@PathVariable UUID projectId,
                                                          @RequestBody RuntimeAssistService.AssistRequest request) { return service.create(projectId, request); }

    @GetMapping("/v1/assistant/suggestions/{suggestionId}")
    public RuntimeAssistService.AssistantResponse get(@PathVariable UUID suggestionId) { return service.get(suggestionId); }

    @PostMapping("/v1/assistant/suggestions/{suggestionId}/feedback")
    public RuntimeAssistService.FeedbackView feedback(@PathVariable UUID suggestionId,
                                                       @RequestBody RuntimeAssistService.FeedbackRequest request) { return service.feedback(suggestionId, request); }

    @DeleteMapping("/v1/assistant/feedback/{feedbackId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFeedback(@PathVariable UUID feedbackId) { service.deleteFeedback(feedbackId); }
}
