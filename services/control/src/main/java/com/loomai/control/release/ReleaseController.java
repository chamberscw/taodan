package com.loomai.control.release;

import com.loomai.control.common.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.UUID;

@RestController
public class ReleaseController {
    private final ReleaseService service;

    public ReleaseController(ReleaseService service) { this.service = service; }

    @GetMapping("/v1/projects/{projectId}/releases")
    public PageResponse<ReleaseView> list(@PathVariable UUID projectId) { return service.list(projectId); }

    @PostMapping("/v1/projects/{projectId}/releases")
    public ResponseEntity<ReleaseView> create(@PathVariable UUID projectId,
                                               @RequestBody(required = false) ReleaseRequests.CreateReleaseRequest request) {
        ReleaseView view = service.create(projectId, request);
        return ResponseEntity.status(HttpStatus.CREATED).location(URI.create("/v1/releases/" + view.id())).body(view);
    }

    @GetMapping("/v1/releases/{releaseId}")
    public ReleaseView get(@PathVariable UUID releaseId) { return service.get(releaseId); }

    @PostMapping("/v1/releases/{releaseId}/preflight")
    public ReleasePreflightView preflight(@PathVariable UUID releaseId) { return service.preflight(releaseId); }

    @GetMapping("/v1/releases/{releaseId}/preflight")
    public ReleasePreflightView latestPreflight(@PathVariable UUID releaseId) {
        ReleasePreflightView view = service.latestPreflight(releaseId);
        if (view == null) throw com.loomai.control.common.ApiException.notFound("PREFLIGHT_NOT_FOUND", "Release preflight not run");
        return view;
    }

    @PostMapping("/v1/releases/{releaseId}/promote")
    public ReleaseView promote(@PathVariable UUID releaseId,
                               @RequestBody ReleaseRequests.PromoteReleaseRequest request) { return service.promote(releaseId, request); }

    @PostMapping("/v1/releases/{releaseId}/traffic")
    public ReleaseView traffic(@PathVariable UUID releaseId, @RequestBody ReleaseRequests.TrafficRequest request) {
        return service.traffic(releaseId, request);
    }

    @PostMapping("/v1/releases/{releaseId}/pause")
    public ReleaseView pause(@PathVariable UUID releaseId, @RequestBody(required = false) ReleaseRequests.PauseRequest request) {
        return service.pause(releaseId, request);
    }

    @PostMapping("/v1/releases/{releaseId}/health")
    public ReleaseView health(@PathVariable UUID releaseId, @RequestBody ReleaseRequests.HealthRequest request) {
        return service.health(releaseId, request);
    }

    @PostMapping("/v1/releases/{releaseId}/rollback")
    public ReleaseView rollback(@PathVariable UUID releaseId,
                                @RequestBody ReleaseRequests.RollbackReleaseRequest request) { return service.rollback(releaseId, request); }
}
