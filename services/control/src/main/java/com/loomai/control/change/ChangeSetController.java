package com.loomai.control.change;

import com.loomai.control.common.PageResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
public class ChangeSetController {
    private final ChangeSetService service;
    private final SemanticDiffService semanticDiffService;

    public ChangeSetController(ChangeSetService service, SemanticDiffService semanticDiffService) {
        this.service = service;
        this.semanticDiffService = semanticDiffService;
    }

    @GetMapping("/v1/projects/{projectId}/change-sets")
    public PageResponse<ChangeSetDetail> list(@PathVariable UUID projectId) {
        return service.list(projectId);
    }

    @PostMapping("/v1/projects/{projectId}/change-sets")
    public ResponseEntity<ChangeSetDetail> create(@PathVariable UUID projectId,
                                                  @Valid @RequestBody CreateChangeSetRequest request) {
        ChangeSetDetail detail = service.create(projectId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .location(URI.create("/v1/change-sets/" + detail.id()))
                .body(detail);
    }

    @GetMapping("/v1/change-sets/{changeSetId}")
    public ChangeSetDetail get(@PathVariable UUID changeSetId) {
        return service.get(changeSetId);
    }

    @GetMapping("/v1/change-sets/{changeSetId}/diff")
    public SemanticDiffView semanticDiff(@PathVariable UUID changeSetId) {
        return semanticDiffService.diff(changeSetId);
    }

    @PostMapping("/v1/change-sets/{changeSetId}/validate")
    public ResponseEntity<ChangeSetDetail> validate(@PathVariable UUID changeSetId) {
        return ResponseEntity.accepted().body(service.validate(changeSetId));
    }

    @PostMapping("/v1/change-sets/{changeSetId}/reject")
    public ChangeSetDetail reject(@PathVariable UUID changeSetId,
                                  @Valid @RequestBody(required = false) RejectChangeSetRequest request) {
        return service.reject(changeSetId, request);
    }

    @PostMapping("/v1/change-sets/{changeSetId}/apply")
    public ApplyResult apply(@PathVariable UUID changeSetId,
                             @RequestHeader(value = "If-Match", required = false) String ifMatch,
                             @Valid @RequestBody ApplyRequest request) {
        return service.apply(changeSetId, request, ifMatch);
    }
}
