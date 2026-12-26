package com.loomai.control.release;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.loomai.control.access.AccessDecision;
import com.loomai.control.access.AccessService;
import com.loomai.control.artifact.ArtifactDetail;
import com.loomai.control.artifact.ArtifactRepository;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.CanonicalJson;
import com.loomai.control.common.Ids;
import com.loomai.control.common.PageResponse;
import com.loomai.control.common.SqlIn;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectRepository;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable release bundles and a minimal dev -> staging -> prod ladder.
 * A bundle is a snapshot of current artifact revisions, never recompiled on
 * promotion. Production promotion requires an independent approver with the
 * release.approve platform permission; rollback restores the previous prod bundle.
 */
@Service
public class ReleaseService {
    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ProjectService projects;
    private final ProjectRepository projectRepository;
    private final ArtifactRepository artifacts;
    private final AccessService access;
    private final ReleaseApprovalService approvals;

    public ReleaseService(DSLContext db, ObjectMapper json, WorkspaceContext workspace,
                          ProjectService projects, ProjectRepository projectRepository,
                          ArtifactRepository artifacts, AccessService access, ReleaseApprovalService approvals) {
        this.db = db;
        this.json = json;
        this.workspace = workspace;
        this.projects = projects;
        this.projectRepository = projectRepository;
        this.artifacts = artifacts;
        this.access = access;
        this.approvals = approvals;
    }

    public PageResponse<ReleaseView> list(UUID projectId) {
        projects.get(projectId);
        List<Record> rows = db.fetch("""
                        select id, project_id, version_no, status, manifest, bundle_digest, requested_by,
                               approved_by, approved_at, created_at
                        from control.release where tenant_id = ? and project_id = ?
                        order by version_no desc, id desc limit 100
                        """, Ids.binary(workspace.tenantId()), Ids.binary(projectId)).stream().toList();
        // Two queries for the whole page (releases + their deployments) instead of two per release.
        Map<UUID, List<ReleaseView.DeploymentView>> deployments = deploymentsFor(rows.stream()
                .map(r -> Ids.fromBytes(r.get("id", byte[].class))).toList());
        return PageResponse.of(rows.stream().map(r -> view(r,
                deployments.getOrDefault(Ids.fromBytes(r.get("id", byte[].class)), List.of()))).toList());
    }

    public ReleaseView get(UUID releaseId) {
        Record r = db.fetchOne("""
                select id, project_id, version_no, status, manifest, bundle_digest, requested_by,
                       approved_by, approved_at, created_at
                from control.release where tenant_id = ? and id = ?
                """, Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (r == null) throw ApiException.notFound("RELEASE_NOT_FOUND", "Release not found");
        List<ReleaseView.DeploymentView> deployments = db.fetch("""
                select id, release_id, environment, status, traffic_percent, started_at, finished_at
                from control.deployment where tenant_id = ? and release_id = ?
                order by started_at desc, id desc
                """, Ids.binary(workspace.tenantId()), Ids.binary(releaseId)).map(this::deploymentView);
        return view(r, deployments);
    }

    private Map<UUID, List<ReleaseView.DeploymentView>> deploymentsFor(List<UUID> releaseIds) {
        if (releaseIds.isEmpty()) return Map.of();
        Map<UUID, List<ReleaseView.DeploymentView>> grouped = new java.util.HashMap<>();
        db.fetch("select id, release_id, environment, status, traffic_percent, started_at, finished_at "
                        + "from control.deployment where tenant_id = ? and release_id in ("
                        + SqlIn.placeholders(releaseIds.size()) + ") order by started_at desc, id desc",
                SqlIn.bindLeading(Ids.binary(workspace.tenantId()), releaseIds))
                .forEach(d -> grouped.computeIfAbsent(Ids.fromBytes(d.get("release_id", byte[].class)), k -> new ArrayList<>())
                        .add(deploymentView(d)));
        return grouped;
    }

    private ReleaseView.DeploymentView deploymentView(Record d) {
        return new ReleaseView.DeploymentView(Ids.fromBytes(d.get("id", byte[].class)),
                Ids.fromBytes(d.get("release_id", byte[].class)), d.get("environment", String.class),
                d.get("status", String.class), d.get("traffic_percent", Integer.class),
                instant(d.get("started_at", LocalDateTime.class)), instant(d.get("finished_at", LocalDateTime.class)));
    }

    private ReleaseView view(Record r, List<ReleaseView.DeploymentView> deployments) {
        byte[] approved = r.get("approved_by", byte[].class);
        return new ReleaseView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("project_id", byte[].class)),
                r.get("version_no", Integer.class), r.get("status", String.class), r.get("bundle_digest", String.class),
                parse(r.get("manifest", String.class)), Ids.fromBytes(r.get("requested_by", byte[].class)),
                approved == null ? null : Ids.fromBytes(approved), instant(r.get("approved_at", LocalDateTime.class)),
                instant(r.get("created_at", LocalDateTime.class)), deployments);
    }

    @Transactional
    public ReleaseView create(UUID projectId, ReleaseRequests.CreateReleaseRequest request) {
        Project project = projects.get(projectId);
        List<ArtifactDetail> docs = artifacts.findAllDetails(workspace.tenantId(), projectId);
        if (docs.isEmpty()) throw ApiException.conflict("RELEASE_EMPTY", "Project has no artifacts to release", null);
        int nextVersion = db.fetchOne("select coalesce(max(version_no), 0) + 1 as v from control.release "
                + "where tenant_id = ? and project_id = ?", Ids.binary(workspace.tenantId()), Ids.binary(projectId))
                .get("v", Integer.class);
        ObjectNode manifest = json.createObjectNode();
        manifest.put("schema", "loom-release-manifest/v0");
        manifest.put("projectId", projectId.toString());
        manifest.put("draftRevision", project.draftRevision());
        manifest.put("note", request == null || request.note() == null ? "" : request.note());
        manifest.put("rollbackPlan", request == null || request.rollbackPlan() == null ? "" : request.rollbackPlan());
        ArrayNode list = manifest.putArray("artifacts");
        for (ArtifactDetail doc : docs) {
            ObjectNode item = list.addObject();
            item.put("artifactId", doc.id().toString());
            item.put("artifactKey", doc.artifactKey());
            item.put("kind", doc.kind());
            item.put("revisionId", doc.revisionId().toString());
            item.put("revisionNo", doc.revisionNo());
            item.put("digest", doc.digest());
        }
        String digest = CanonicalJson.sha256(manifest);
        UUID id = Ids.uuidv7();
        db.execute("insert into control.release (id, tenant_id, project_id, version_no, status, manifest, bundle_digest, "
                        + "requested_by, created_at, updated_at) values (?, ?, ?, ?, 'ready', ?, ?, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(workspace.tenantId()), Ids.binary(projectId), nextVersion,
                jsonString(manifest), digest, Ids.binary(workspace.actorId()));
        audit(projectId, "release.created", id, "v" + nextVersion + " " + digest);
        return get(id);
    }

    @Transactional
    public ReleaseView promote(UUID releaseId, ReleaseRequests.PromoteReleaseRequest request) {
        ReleaseView release = get(releaseId);
        String environment = request == null ? null : request.environment();
        if (!Set.of("dev", "staging", "prod").contains(environment)) {
            throw ApiException.badRequest("INVALID_ENVIRONMENT", "environment must be dev, staging or prod");
        }
        Project project = projects.get(release.projectId());
        ReleaseApprovalService.ApprovalView productionApproval = null;
        if (!"prod".equals(environment) && Set.of("deployed", "active").contains(release.status())
                && !"dev".equals(environment) && !"staging".equals(environment)) {
            throw ApiException.conflict("RELEASE_STATE_INVALID", "Release is not promotable", null);
        }
        if ("staging".equals(environment) && activeDeployment(release.projectId(), "dev", releaseId) == null) {
            throw ApiException.conflict("PROMOTION_ORDER", "Promote this release to dev before staging", null);
        }
        if ("prod".equals(environment)) {
            if (activeDeployment(release.projectId(), "staging", releaseId) == null) {
                throw ApiException.conflict("PROMOTION_ORDER", "Promote this release to staging before prod", null);
            }
            ReleasePreflightView preflight = latestPreflight(releaseId);
            if (preflight == null) {
                throw ApiException.conflict("PREFLIGHT_REQUIRED", "Run POST /preflight before production promotion", null);
            }
            if (!"passed".equals(preflight.status())) {
                List<String> blockers = preflight.checks().stream().filter(c -> "blocker".equals(c.status())).map(ReleasePreflightView.Check::key).toList();
                throw ApiException.conflict("PREFLIGHT_BLOCKED", "Release preflight has blockers", Map.of("checks", blockers));
            }
            ReleaseApprovalService.ApprovalView approval = approvals.requireApproved(releaseId,
                    request == null ? null : request.approvalId(), request == null ? null : request.approvedBy());
            requireProductionApprover(release, approval.decidedBy());
            if (!"ready".equals(release.status()) && !"approved".equals(release.status())) {
                throw ApiException.conflict("RELEASE_STATE_INVALID", "Release is not awaiting production approval", null);
            }
            productionApproval = approval;
        }
        int traffic = request == null || request.trafficPercent() == null ? 100 : request.trafficPercent();
        if (traffic < 1 || traffic > 100) throw ApiException.badRequest("INVALID_TRAFFIC_PERCENT", "trafficPercent must be 1..100");
        if (traffic < 100 && !"prod".equals(environment)) throw ApiException.badRequest("CANARY_ONLY_PROD", "canary trafficPercent is only supported for prod");
        ReleaseView.DeploymentView old = activeDeployment(release.projectId(), environment, null);
        if (old != null) {
            if (old.releaseId().equals(releaseId)) {
                throw ApiException.conflict("RELEASE_ALREADY_ACTIVE", "Release is already active in " + environment, null);
            }
            db.execute("update control.deployment set status = 'rolled_back', finished_at = current_timestamp(6) "
                    + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(old.id()));
            if ("prod".equals(environment)) {
                db.execute("update control.release set status = 'superseded', updated_at = current_timestamp(6) "
                        + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(old.releaseId()));
            }
        }
        UUID deploymentId = Ids.uuidv7();
        String deploymentStatus = traffic < 100 ? "canary" : "active";
        db.execute("insert into control.deployment (id, tenant_id, project_id, release_id, environment, status, "
                        + "traffic_percent, started_at, finished_at, created_at) values (?, ?, ?, ?, ?, ?, ?, "
                        + "current_timestamp(6), current_timestamp(6), current_timestamp(6))",
                Ids.binary(deploymentId), Ids.binary(workspace.tenantId()), Ids.binary(release.projectId()),
                Ids.binary(releaseId), environment, deploymentStatus, traffic);
        if ("prod".equals(environment)) {
            db.execute("update control.release set status = ?, approved_by = ?, approved_at = current_timestamp(6), "
                            + "approval_note = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                    traffic < 100 ? "canary" : "active", Ids.binary(productionApproval.decidedBy()), request.note(),
                    Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
            db.execute("update control.project set active_release_id = ?, updated_at = current_timestamp(6) "
                    + "where tenant_id = ? and id = ?", Ids.binary(releaseId), Ids.binary(workspace.tenantId()),
                    Ids.binary(release.projectId()));
        }
        if ("prod".equals(environment)) {
            approvals.consume(productionApproval.id());
            audit(release.projectId(), "release.h3_approval_consumed", releaseId, productionApproval.id().toString());
        }
        audit(release.projectId(), "release.promoted", releaseId, environment + " " + deploymentId + " traffic=" + traffic);
        return get(releaseId);
    }

    @Transactional
    public ReleaseView rollback(UUID releaseId, ReleaseRequests.RollbackReleaseRequest request) {
        ReleaseView release = get(releaseId);
        Project project = projects.get(release.projectId());
        if (project.activeReleaseId() == null || !project.activeReleaseId().equals(releaseId)) {
            throw ApiException.conflict("RELEASE_NOT_ACTIVE", "Only the active production release can be rolled back", null);
        }
        requireProductionApprover(release, request == null ? null : request.approvedBy());
        Record current = db.fetchOne("select id from control.deployment where tenant_id = ? and release_id = ? "
                + "and environment = 'prod' and status in ('active','canary','paused') limit 1", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (current == null) throw ApiException.conflict("RELEASE_NOT_ACTIVE", "No active prod deployment", null);
        Record previous = db.fetchOne("select id, release_id from control.deployment where tenant_id = ? and project_id = ? "
                + "and environment = 'prod' and status = 'rolled_back' and release_id <> ? "
                + "order by started_at desc, id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(release.projectId()),
                Ids.binary(releaseId));
        if (previous == null) throw ApiException.conflict("NO_ROLLBACK_TARGET", "No previous production release is available", null);
        UUID previousId = Ids.fromBytes(previous.get("release_id", byte[].class));
        db.execute("update control.deployment set status = 'rolled_back', finished_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(Ids.fromBytes(current.get("id", byte[].class))));
        db.execute("update control.release set status = 'rolled_back', updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        db.execute("update control.deployment set status = 'active', finished_at = null where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(Ids.fromBytes(previous.get("id", byte[].class))));
        db.execute("update control.release set status = 'active', updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(workspace.tenantId()), Ids.binary(previousId));
        db.execute("update control.project set active_release_id = ?, updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", Ids.binary(previousId), Ids.binary(workspace.tenantId()), Ids.binary(release.projectId()));
        audit(release.projectId(), "release.rolled_back", releaseId, "to " + previousId);
        return get(previousId);
    }

    public ReleasePreflightView preflight(UUID releaseId) {
        ReleaseView release = get(releaseId);
        Project project = projects.get(release.projectId());
        List<ReleasePreflightView.Check> checks = new ArrayList<>();
        Long specCount = db.fetchOne("select count(*) as n from control.app_spec where tenant_id = ? and project_id = ? and status = 'confirmed'",
                Ids.binary(workspace.tenantId()), Ids.binary(project.id())).get("n", Long.class);
        checks.add(new ReleasePreflightView.Check("SPEC_CONFIRMED", specCount != null && specCount > 0 ? "passed" : "blocker",
                specCount != null && specCount > 0 ? "a confirmed AppSpec exists" : "no confirmed AppSpec for this project"));
        long draftRevision = project.draftRevision();
        List<Record> openRows = db.fetch("""
                select id, base_revision, title, intent
                from control.change_set
                where tenant_id = ? and project_id = ? and status in ('open','in_review')
                order by created_at, id
                """, Ids.binary(workspace.tenantId()), Ids.binary(project.id()));
        List<Record> currentOpen = new ArrayList<>();
        List<Record> staleOpen = new ArrayList<>();
        for (Record row : openRows) {
            Long base = row.get("base_revision", Long.class);
            if (base != null && base == draftRevision) currentOpen.add(row);
            else staleOpen.add(row);
        }
        List<UUID> open = currentOpen.stream().map(r -> Ids.fromBytes(r.get("id", byte[].class))).toList();
        String openMessage;
        if (!currentOpen.isEmpty()) {
            String refs = currentOpen.stream()
                    .map(r -> Ids.fromBytes(r.get("id", byte[].class)).toString().substring(0, 8))
                    .reduce((a, b) -> a + ", " + b).orElse("");
            openMessage = "unreviewed ChangeSets on the current draft: " + currentOpen.size()
                    + " (" + refs + ") — review or reject them on the project page";
        } else if (!staleOpen.isEmpty()) {
            openMessage = "all current-draft ChangeSets are decided; " + staleOpen.size()
                    + " superseded ChangeSet(s) can be rejected on the project page";
        } else {
            openMessage = "all ChangeSets are decided";
        }
        checks.add(new ReleasePreflightView.Check("OPEN_ATOMIC_GROUPS", currentOpen.isEmpty() ? "passed" : "blocker",
                openMessage));
        boolean blocked = false;
        Map<UUID, String> latestValidation = ReleaseQueries.latestValidationStatuses(db, workspace.tenantId(), open);
        for (UUID cs : open) if ("blocked".equals(latestValidation.get(cs))) blocked = true;
        checks.add(new ReleasePreflightView.Check("BLOCKED_VALIDATION", blocked ? "blocker" : "passed",
                blocked ? "an open ChangeSet has a blocked G0–G4 validation" : "no open ChangeSet is blocked"));
        List<UUID> tests = db.fetch("select id from control.artifact where tenant_id = ? and project_id = ? and kind = 'testcase'",
                Ids.binary(workspace.tenantId()), Ids.binary(project.id())).map(r -> Ids.fromBytes(r.get("id", byte[].class)));
        boolean testFailed = tests.isEmpty();
        String testMessage = tests.isEmpty() ? "no TestCase artifact exists" : "all latest TestCase simulations passed";
        Map<UUID, String> latestSimulation = ReleaseQueries.latestSimulationStatuses(db, workspace.tenantId(), tests);
        for (UUID test : tests) {
            if (!"passed".equals(latestSimulation.get(test))) { testFailed = true; testMessage = "a TestCase has no passing simulation run"; break; }
        }
        checks.add(new ReleasePreflightView.Check("P0_TEST_RESULTS", testFailed ? "blocker" : "passed", testMessage));
        // G5 automated coverage gate: every confirmed AppSpec P0 acceptance requirementRef needs a TestCase.
        java.util.Set<String> p0Refs = new java.util.LinkedHashSet<>();
        java.util.Set<String> coveredRefs = new java.util.LinkedHashSet<>();
        Record specRow = db.fetchOne("select content from control.app_spec where tenant_id = ? and project_id = ? and status = 'confirmed' order by version_no desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(project.id()));
        try {
            if (specRow != null) {
                for (JsonNode a : json.readTree(specRow.get("content", String.class)).path("spec").path("acceptance"))
                    if ("P0".equals(a.path("priority").asText()) && !a.path("requirementRef").asText("").isBlank()) p0Refs.add(a.path("requirementRef").asText());
            }
            Map<UUID, String> latestContents = ReleaseQueries.latestRevisionContents(db, workspace.tenantId(), tests);
            for (UUID test : tests) {
                String content = latestContents.get(test);
                if (content == null) continue;
                for (JsonNode r : json.readTree(content).path("spec").path("requirementRefs")) coveredRefs.add(r.asText());
            }
        } catch (RuntimeException | JsonProcessingException ignored) { /* invalid documents are reported by G0-G4 */ }
        List<String> uncovered = p0Refs.stream().filter(ref -> !coveredRefs.contains(ref)).toList();
        checks.add(new ReleasePreflightView.Check("G5_P0_COVERAGE", uncovered.isEmpty() ? "passed" : "blocker",
                uncovered.isEmpty() ? (p0Refs.isEmpty() ? "no P0 acceptance refs to cover" : "all " + p0Refs.size() + " P0 acceptance refs are covered")
                        : "P0 acceptance refs without a TestCase: " + String.join(",", uncovered)));
        Long approvers = db.fetchOne("select count(*) as n from control.project_role_assignment where tenant_id = ? and project_id = ? and role_code = 'release_approver' and revoked_at is null",
                Ids.binary(workspace.tenantId()), Ids.binary(project.id())).get("n", Long.class);
        checks.add(new ReleasePreflightView.Check("RELEASE_APPROVER_PRESENT", approvers != null && approvers > 0 ? "passed" : "blocker",
                approvers != null && approvers > 0 ? "an active release_approver exists" : "no release_approver is assigned to this project (a platform admin must grant release_approver on the project access page)"));
        boolean rollback = !release.manifest().path("rollbackPlan").asText("").isBlank();
        if (!rollback) {
            Long previous = db.fetchOne("select count(*) as n from control.deployment where tenant_id = ? and project_id = ? and environment = 'prod' and release_id <> ?",
                    Ids.binary(workspace.tenantId()), Ids.binary(project.id()), Ids.binary(releaseId)).get("n", Long.class);
            rollback = previous != null && previous > 0;
        }
        Record erun = db.fetchOne("select r.gate_passed from control.evaluation_set_run r join control.evaluation_set s on s.id = r.evaluation_set_id "
                + "where r.tenant_id = ? and s.project_id = ? order by r.created_at desc, r.id desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(project.id()));
        Integer gatePassed = erun == null ? null : erun.get("gate_passed", Integer.class);
        checks.add(new ReleasePreflightView.Check("EVALUATION_REGRESSION", erun == null || (gatePassed != null && gatePassed == 1) ? "passed" : "blocker",
                erun == null ? "no project evaluation run; baseline 30-case gate remains available in CI"
                        : gatePassed != null && gatePassed == 1 ? "latest evaluation regression gate passed" : "latest evaluation run regressed or failed safety/critical checks"));
        checks.add(new ReleasePreflightView.Check("ROLLBACK_POINT", rollback ? "passed" : "blocker",
                rollback ? "rollback plan or previous production deployment exists" : "no rollback plan or previous production release"));
        String status = checks.stream().anyMatch(c -> "blocker".equals(c.status())) ? "blocked" : "passed";
        UUID id = Ids.uuidv7();
        db.execute("insert into control.release_preflight (id, tenant_id, project_id, release_id, status, checks, created_by, created_at) "
                + "values (?, ?, ?, ?, ?, ?, ?, current_timestamp(6))", Ids.binary(id), Ids.binary(workspace.tenantId()),
                Ids.binary(project.id()), Ids.binary(releaseId), status, jsonString(checks), Ids.binary(workspace.actorId()));
        audit(project.id(), "release.preflight", releaseId, status);
        return new ReleasePreflightView(id, releaseId, status, checks, Instant.now());
    }

    public ReleasePreflightView latestPreflight(UUID releaseId) {
        Record r = db.fetchOne("select id, release_id, status, checks, created_at from control.release_preflight where tenant_id = ? and release_id = ? order by created_at desc, id desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        return r == null ? null : preflightView(r);
    }

    private ReleasePreflightView preflightView(Record r) {
        try {
            List<ReleasePreflightView.Check> checks = json.convertValue(json.readTree(r.get("checks", String.class)),
                    new com.fasterxml.jackson.core.type.TypeReference<List<ReleasePreflightView.Check>>() {});
            return new ReleasePreflightView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("release_id", byte[].class)),
                    r.get("status", String.class), checks, instant(r.get("created_at", LocalDateTime.class)));
        } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }

    @Transactional
    public ReleaseView traffic(UUID releaseId, ReleaseRequests.TrafficRequest request) {
        if (request == null || request.trafficPercent() == null || request.trafficPercent() < 1 || request.trafficPercent() > 100)
            throw ApiException.badRequest("INVALID_TRAFFIC_PERCENT", "trafficPercent must be 1..100");
        Record dep = db.fetchOne("select id, status from control.deployment where tenant_id = ? and release_id = ? and environment = 'prod' "
                + "order by started_at desc, id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (dep == null) throw ApiException.conflict("NO_PROD_DEPLOYMENT", "Release has no production deployment", null);
        String status = request.trafficPercent() == 100 ? "active" : "canary";
        db.execute("update control.deployment set status = ?, traffic_percent = ?, paused_at = null where tenant_id = ? and id = ?",
                status, request.trafficPercent(), Ids.binary(workspace.tenantId()), Ids.binary(Ids.fromBytes(dep.get("id", byte[].class))));
        db.execute("update control.release set status = ?, updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                status, Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (request.trafficPercent() == 100) db.execute("update control.project set active_release_id = ? where tenant_id = ? and active_release_id = ?",
                Ids.binary(releaseId), Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        audit(get(releaseId).projectId(), "release.traffic_changed", releaseId, String.valueOf(request.trafficPercent()));
        return get(releaseId);
    }

    @Transactional
    public ReleaseView pause(UUID releaseId, ReleaseRequests.PauseRequest request) {
        Record dep = db.fetchOne("select id from control.deployment where tenant_id = ? and release_id = ? and environment = 'prod' and status in ('active','canary') "
                + "order by started_at desc, id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (dep == null) throw ApiException.conflict("NO_ACTIVE_DEPLOYMENT", "Release has no active/canary production deployment", null);
        db.execute("update control.deployment set status = 'paused', paused_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(Ids.fromBytes(dep.get("id", byte[].class))));
        db.execute("update control.release set status = 'paused', updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        audit(get(releaseId).projectId(), "release.paused", releaseId, request == null ? "" : request.reason());
        return get(releaseId);
    }

    @Transactional
    public ReleaseView health(UUID releaseId, ReleaseRequests.HealthRequest request) {
        Record dep = db.fetchOne("select id, status from control.deployment where tenant_id = ? and release_id = ? and environment = 'prod' "
                + "order by started_at desc, id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (dep == null) throw ApiException.conflict("NO_PROD_DEPLOYMENT", "Release has no production deployment", null);
        double rate = request == null || request.errorRate() == null ? 0 : request.errorRate();
        double threshold = request == null || request.threshold() == null ? 0.05 : request.threshold();
        ObjectNode health = json.createObjectNode();
        health.put("errorRate", rate); health.put("threshold", threshold);
        boolean active = "active".equals(dep.get("status", String.class)) || "canary".equals(dep.get("status", String.class));
        boolean rateBreach = rate > threshold;
        int blockingEvents = request == null || request.blockingEvents() == null ? 0 : Math.max(0, request.blockingEvents());
        int blockingThreshold = request == null || request.blockingThreshold() == null ? 1 : Math.max(1, request.blockingThreshold());
        boolean eventBreach = blockingEvents >= blockingThreshold;
        health.put("blockingEvents", blockingEvents); health.put("blockingThreshold", blockingThreshold);
        health.put("rateBreach", rateBreach); health.put("eventBreach", eventBreach);
        boolean pause = active && (rateBreach || eventBreach);
        db.execute("update control.deployment set health = ?, status = ? where tenant_id = ? and id = ?", jsonString(health),
                pause ? "paused" : dep.get("status", String.class), Ids.binary(workspace.tenantId()), Ids.binary(Ids.fromBytes(dep.get("id", byte[].class))));
        if (pause) db.execute("update control.release set status = 'paused', updated_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        audit(get(releaseId).projectId(), pause ? "release.auto_paused" : "release.health_reported", releaseId,
                "errorRate=" + rate + " threshold=" + threshold + " blockingEvents=" + blockingEvents + " blockingThreshold=" + blockingThreshold);
        return get(releaseId);
    }

    private void requireProductionApprover(ReleaseView release, UUID approvedBy) {
        if (approvedBy == null) throw ApiException.badRequest("APPROVER_REQUIRED", "Production action needs approvedBy");
        if (approvedBy.equals(release.requestedBy())) {
            throw ApiException.conflict("SOD_APPLICANT_APPROVER", "The release applicant cannot approve their own release", null);
        }
        AccessDecision decision = access.decide(workspace.tenantId(), approvedBy, release.projectId(),
                "release.approve", release.requestedBy());
        if (!decision.allowed()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "RELEASE_APPROVE_REQUIRED",
                    "Approver lacks release.approve permission or fails SoD", false,
                    Map.of("reason", decision.reason(), "traceId", traceId()));
        }
    }

    private ReleaseView.DeploymentView activeDeployment(UUID projectId, String environment, UUID releaseId) {
        String sql = "select id, release_id, environment, status, traffic_percent, started_at, finished_at "
                + "from control.deployment where tenant_id = ? and project_id = ? and environment = ? and status in ('active','canary') "
                + (releaseId == null ? "" : "and release_id = ? ")
                + "order by started_at desc, id desc limit 1";
        Record r = releaseId == null
                ? db.fetchOne(sql, Ids.binary(workspace.tenantId()), Ids.binary(projectId), environment)
                : db.fetchOne(sql, Ids.binary(workspace.tenantId()), Ids.binary(projectId), environment, Ids.binary(releaseId));
        if (r == null) return null;
        return new ReleaseView.DeploymentView(Ids.fromBytes(r.get("id", byte[].class)), Ids.fromBytes(r.get("release_id", byte[].class)),
                r.get("environment", String.class), r.get("status", String.class),
                r.get("traffic_percent", Integer.class), instant(r.get("started_at", LocalDateTime.class)),
                instant(r.get("finished_at", LocalDateTime.class)));
    }

    private void audit(UUID projectId, String action, UUID releaseId, String detail) {
        db.execute("insert into ops.audit_event (id, tenant_id, project_id, actor_type, actor_id, action, object_type, "
                        + "object_id, object_version, detail, trace_id, occurred_at) values (?, ?, ?, 'user', ?, ?, 'release', ?, null, ?, ?, current_timestamp(6))",
                Ids.binary(Ids.uuidv7()), Ids.binary(workspace.tenantId()), Ids.binary(projectId),
                workspace.actorId().toString(), action, releaseId.toString(), jsonString(detail), traceId());
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private String jsonString(Object value) {
        try { return json.writeValueAsString(value); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
    }
    private static String traceId() { return MDC.get("traceId") == null ? "" : MDC.get("traceId"); }
    private static Instant instant(LocalDateTime value) { return value == null ? null : value.toInstant(ZoneOffset.UTC); }
}
