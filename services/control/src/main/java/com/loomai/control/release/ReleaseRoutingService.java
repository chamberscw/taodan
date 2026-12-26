package com.loomai.control.release;

import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Deterministic runtime traffic resolution. During a prod canary, a routing key
 * is hashed to a stable 0..99 bucket; bucket < traffic_percent selects the
 * canary, otherwise the previous production deployment. Paused canaries route
 * to the baseline. This is the actual runtime routing decision used when an
 * instance is started without an explicit releaseId.
 */
@Service
public class ReleaseRoutingService {
    public record RoutingRequest(String routingKey) {}
    public record RoutingDecision(UUID projectId, String routingKey, UUID releaseId, Integer releaseVersion,
                                  UUID deploymentId, String deploymentStatus, String releaseStatus,
                                  int trafficPercent, Integer bucket, boolean fallbackUsed, String reason) {}

    private final DSLContext db;
    private final WorkspaceContext workspace;
    private final ProjectService projects;
    public ReleaseRoutingService(DSLContext db, WorkspaceContext workspace, ProjectService projects) {
        this.db = db; this.workspace = workspace; this.projects = projects;
    }

    public RoutingDecision decide(UUID projectId, String routingKey) {
        Project project = projects.get(projectId);
        String key = routingKey == null || routingKey.isBlank() ? UUID.randomUUID().toString() : routingKey;
        Record dep = db.fetchOne("select d.id, d.release_id, d.status, d.traffic_percent, r.version_no, r.status as release_status "
                + "from control.deployment d join control.release r on r.id = d.release_id and r.tenant_id = d.tenant_id "
                + "where d.tenant_id = ? and d.project_id = ? and d.environment = 'prod' and d.status in ('active','canary','paused') "
                + "order by d.started_at desc, d.id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(projectId));
        if (dep == null) {
            if (project.activeReleaseId() == null) throw ApiException.conflict("NO_ACTIVE_RELEASE", "No active production release is bound to this project", null);
            Record r = db.fetchOne("select version_no, status from control.release where tenant_id = ? and id = ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(project.activeReleaseId()));
            return new RoutingDecision(projectId, key, project.activeReleaseId(), r.get("version_no", Integer.class), null,
                    "active", r.get("status", String.class), 100, null, false, "PROJECT_ACTIVE_RELEASE");
        }
        String status = dep.get("status", String.class);
        UUID releaseId = Ids.fromBytes(dep.get("release_id", byte[].class));
        int percent = dep.get("traffic_percent", Integer.class);
        if ("active".equals(status)) {
            return new RoutingDecision(projectId, key, releaseId, dep.get("version_no", Integer.class), Ids.fromBytes(dep.get("id", byte[].class)),
                    status, dep.get("release_status", String.class), 100, null, false, "ACTIVE_ALL_TRAFFIC");
        }
        int bucket = bucket(key, Ids.fromBytes(dep.get("id", byte[].class)));
        if ("canary".equals(status) && bucket < percent) {
            return new RoutingDecision(projectId, key, releaseId, dep.get("version_no", Integer.class), Ids.fromBytes(dep.get("id", byte[].class)),
                    status, dep.get("release_status", String.class), percent, bucket, false, "CANARY_BUCKET_SELECTED");
        }
        Record baseline = db.fetchOne("select d.id, d.release_id, d.traffic_percent, r.version_no, r.status as release_status "
                + "from control.deployment d join control.release r on r.id = d.release_id and r.tenant_id = d.tenant_id "
                + "where d.tenant_id = ? and d.project_id = ? and d.environment = 'prod' and d.status = 'rolled_back' and d.release_id <> ? "
                + "order by d.started_at desc, d.id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        if (baseline == null) {
            if ("paused".equals(status)) throw ApiException.conflict("NO_ACTIVE_ROUTE", "Production is paused and no previous release is available", null);
            return new RoutingDecision(projectId, key, releaseId, dep.get("version_no", Integer.class), Ids.fromBytes(dep.get("id", byte[].class)),
                    status, dep.get("release_status", String.class), percent, bucket, false, "CANARY_ONLY_NO_BASELINE");
        }
        return new RoutingDecision(projectId, key, Ids.fromBytes(baseline.get("release_id", byte[].class)), baseline.get("version_no", Integer.class),
                Ids.fromBytes(baseline.get("id", byte[].class)), "rolled_back", baseline.get("release_status", String.class), 100, bucket, true,
                "paused".equals(status) ? "CANARY_PAUSED_BASELINE" : "BASELINE_FALLBACK");
    }

    private int bucket(String key, UUID deploymentId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((key + ":" + deploymentId).getBytes(StandardCharsets.UTF_8));
            int n = ((digest[0] & 0xff) << 24) | ((digest[1] & 0xff) << 16) | ((digest[2] & 0xff) << 8) | (digest[3] & 0xff);
            return Math.floorMod(n, 100);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
}
