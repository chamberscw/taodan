package com.loomai.control.release;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.ApiException;
import com.loomai.control.common.Ids;
import com.loomai.control.common.WorkspaceContext;
import com.loomai.control.project.Project;
import com.loomai.control.project.ProjectService;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Auto-generated H3 release notes and impact previews; all read-only and derived from stored release/instances. */
@Service
public class ReleaseGovernanceService {
    public record ArtifactChange(String artifactKey, String kind, Integer fromRevisionNo, Integer toRevisionNo, String changeType) {}
    public record ReleaseNotes(UUID releaseId, UUID projectId, int versionNo, Integer previousVersionNo, String title,
                               String summary, List<ArtifactChange> changes, List<String> risks, List<String> testEvidence,
                               String rollbackPlan, String preflightStatus, Instant generatedAt) {}
    public record ReleaseImpact(UUID releaseId, UUID projectId, Integer previousVersionNo, int totalArtifacts,
                                int changedArtifacts, int runningInstancesOnRelease, int runningInstancesOnPrevious,
                                int openTasksOnRelease, int scheduledTimersOnRelease, List<String> warnings, Instant generatedAt) {}
    public record RollbackImpact(UUID releaseId, UUID targetReleaseId, Integer targetVersion, int runningInstancesOnCurrent,
                                 int runningInstancesOnTarget, int openTasksOnCurrent, int scheduledTimersOnCurrent,
                                 boolean instancesRemainPinned, List<String> warnings, Instant generatedAt) {}

    private final DSLContext db;
    private final ObjectMapper json;
    private final WorkspaceContext workspace;
    private final ProjectService projects;
    public ReleaseGovernanceService(DSLContext db, ObjectMapper json, WorkspaceContext workspace, ProjectService projects) {
        this.db = db; this.json = json; this.workspace = workspace; this.projects = projects;
    }

    public ReleaseNotes notes(UUID releaseId) {
        Record release = releaseRow(releaseId);
        UUID projectId = Ids.fromBytes(release.get("project_id", byte[].class));
        int version = release.get("version_no", Integer.class);
        JsonNode current = parse(release.get("manifest", String.class));
        Record previous = previousRelease(projectId, version);
        JsonNode prev = previous == null ? null : parse(previous.get("manifest", String.class));
        Integer prevVersion = previous == null ? null : previous.get("version_no", Integer.class);
        Map<String, JsonNode> old = byKey(prev), now = byKey(current);
        List<ArtifactChange> changes = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : now.entrySet()) {
            JsonNode a = e.getValue(), b = old.get(e.getKey());
            String kind = a.path("kind").asText();
            if (b == null) changes.add(new ArtifactChange(e.getKey(), kind, null, a.path("revisionNo").asInt(), "added"));
            else if (!a.path("digest").asText().equals(b.path("digest").asText()))
                changes.add(new ArtifactChange(e.getKey(), kind, b.path("revisionNo").asInt(), a.path("revisionNo").asInt(), "changed"));
        }
        for (String key : old.keySet()) if (!now.containsKey(key)) changes.add(new ArtifactChange(key, old.get(key).path("kind").asText(), old.get(key).path("revisionNo").asInt(), null, "removed"));
        List<String> risks = new ArrayList<>();
        if (changes.stream().anyMatch(c -> "process".equals(c.kind()))) risks.add("流程定义有变化：新实例使用新版本；在途实例仍固定启动版本，需显式迁移");
        if (changes.stream().anyMatch(c -> "permission".equals(c.kind()))) risks.add("权限策略有变化：需复核角色与行级过滤");
        if (changes.stream().anyMatch(c -> "rule".equals(c.kind()))) risks.add("规则定义有变化：需复核阈值与边界输入");
        if (changes.isEmpty()) risks.add("与上一版本相比无工件差异");
        List<String> testEvidence = new ArrayList<>();
        List<UUID> testCaseIds = new ArrayList<>();
        for (JsonNode a : current.path("artifacts")) if ("testcase".equals(a.path("kind").asText())) {
            testCaseIds.add(UUID.fromString(a.path("artifactId").asText()));
        }
        Map<UUID, String> latestRuns = ReleaseQueries.latestSimulationStatuses(db, workspace.tenantId(), testCaseIds);
        int tests = testCaseIds.size(), passed = 0;
        for (UUID testCaseId : testCaseIds) if ("passed".equals(latestRuns.get(testCaseId))) passed++;
        testEvidence.add("TestCases: " + tests + " (latest simulation passed: " + passed + ")");
        Record pf = db.fetchOne("select status from control.release_preflight where tenant_id = ? and release_id = ? order by created_at desc, id desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        String preflight = pf == null ? "not_run" : pf.get("status", String.class);
        String summary = "v" + version + (prevVersion == null ? "" : " ← v" + prevVersion) + ": " + changes.size() + " changed / " + now.size() + " artifacts; preflight " + preflight;
        return new ReleaseNotes(releaseId, projectId, version, prevVersion, "Release v" + version + " 发布说明", summary, changes, risks,
                testEvidence, current.path("rollbackPlan").asText(""), preflight, Instant.now());
    }

    public ReleaseImpact impact(UUID releaseId) {
        Record release = releaseRow(releaseId);
        UUID projectId = Ids.fromBytes(release.get("project_id", byte[].class));
        int version = release.get("version_no", Integer.class);
        Record previous = previousRelease(projectId, version);
        UUID prevId = previous == null ? null : Ids.fromBytes(previous.get("id", byte[].class));
        ReleaseNotes notes = notes(releaseId);
        int runningNow = countInstances(projectId, releaseId), runningPrev = prevId == null ? 0 : countInstances(projectId, prevId);
        int openTasks = count("select count(*) as n from control.runtime_task where tenant_id = ? and project_id = ? and release_id = ? and status = 'open'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        int timers = count("select count(*) as n from control.runtime_timer t join control.runtime_task k on k.id = t.task_id where t.tenant_id = ? and k.project_id = ? and k.release_id = ? and t.status = 'scheduled'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        List<String> warnings = new ArrayList<>(notes.risks());
        if (runningNow > 0) warnings.add(runningNow + " 个运行中实例固定在本 release 启动版本；发布不会改变其版本，除非执行实例迁移预检");
        if (openTasks > 0) warnings.add(openTasks + " 个 open task 需继续按原/迁移后的版本处理");
        if (timers > 0) warnings.add(timers + " 个 scheduled SLA timer 依赖在途任务");
        if (!"passed".equals(notes.preflightStatus())) warnings.add("最新 preflight 状态: " + notes.preflightStatus());
        return new ReleaseImpact(releaseId, projectId, notes.previousVersionNo(), notes.changes().size() + unchangedCount(release, previous),
                notes.changes().size(), runningNow, runningPrev, openTasks, timers, warnings, Instant.now());
    }

    public RollbackImpact rollbackImpact(UUID releaseId) {
        Record release = releaseRow(releaseId);
        UUID projectId = Ids.fromBytes(release.get("project_id", byte[].class));
        Project project = projects.get(projectId);
        if (project.activeReleaseId() == null || !project.activeReleaseId().equals(releaseId))
            throw ApiException.conflict("RELEASE_NOT_ACTIVE", "Only the active production release can be rolled back", null);
        Record previous = db.fetchOne("select d.release_id, r.version_no from control.deployment d join control.release r on r.id = d.release_id "
                        + "where d.tenant_id = ? and d.project_id = ? and d.environment = 'prod' and d.status = 'rolled_back' and d.release_id <> ? "
                        + "order by d.started_at desc, d.id desc limit 1", Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        if (previous == null) throw ApiException.conflict("NO_ROLLBACK_TARGET", "No previous production release is available", null);
        UUID targetId = Ids.fromBytes(previous.get("release_id", byte[].class));
        int currentInstances = countInstances(projectId, releaseId), targetInstances = countInstances(projectId, targetId);
        int openTasks = count("select count(*) as n from control.runtime_task where tenant_id = ? and project_id = ? and release_id = ? and status = 'open'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        int timers = count("select count(*) as n from control.runtime_timer t join control.runtime_task k on k.id = t.task_id where t.tenant_id = ? and k.project_id = ? and k.release_id = ? and t.status = 'scheduled'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
        List<String> warnings = new ArrayList<>();
        if (currentInstances > 0) warnings.add(currentInstances + " 个运行中实例仍固定在当前 release；回滚不会静默改绑，需显式实例迁移（预检→执行）");
        if (openTasks > 0) warnings.add(openTasks + " 个 open task / " + timers + " 个 scheduled timer 会受影响；回滚前确认是否迁移");
        if (targetInstances > 0) warnings.add("上一版本仍有 " + targetInstances + " 个运行中实例");
        return new RollbackImpact(releaseId, targetId, previous.get("version_no", Integer.class), currentInstances, targetInstances,
                openTasks, timers, true, warnings, Instant.now());
    }

    private Record releaseRow(UUID releaseId) {
        Record r = db.fetchOne("select id, project_id, version_no, manifest from control.release where tenant_id = ? and id = ?",
                Ids.binary(workspace.tenantId()), Ids.binary(releaseId));
        if (r == null) throw ApiException.notFound("RELEASE_NOT_FOUND", "Release not found");
        return r;
    }
    private Record previousRelease(UUID projectId, int version) {
        return db.fetchOne("select id, version_no, manifest from control.release where tenant_id = ? and project_id = ? and version_no < ? order by version_no desc limit 1",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), version);
    }
    private Map<String, JsonNode> byKey(JsonNode manifest) {
        Map<String, JsonNode> m = new LinkedHashMap<>();
        if (manifest != null) for (JsonNode a : manifest.path("artifacts")) m.put(a.path("artifactKey").asText(), a);
        return m;
    }
    private int unchangedCount(Record release, Record previous) {
        if (previous == null) return 0;
        Map<String, JsonNode> a = byKey(parse(release.get("manifest", String.class))), b = byKey(parse(previous.get("manifest", String.class)));
        int same = 0; for (String k : a.keySet()) if (b.containsKey(k) && a.get(k).path("digest").asText().equals(b.get(k).path("digest").asText())) same++;
        return same;
    }
    private int countInstances(UUID projectId, UUID releaseId) {
        return count("select count(*) as n from control.process_instance where tenant_id = ? and project_id = ? and release_id = ? and status = 'running'",
                Ids.binary(workspace.tenantId()), Ids.binary(projectId), Ids.binary(releaseId));
    }
    private int count(String sql, Object... args) {
        Number n = db.fetchOne(sql, args).get("n", Integer.class);
        return n == null ? 0 : n.intValue();
    }
    private JsonNode parse(String s) { try { return json.readTree(s); } catch (JsonProcessingException e) { throw new IllegalStateException(e); } }
}
