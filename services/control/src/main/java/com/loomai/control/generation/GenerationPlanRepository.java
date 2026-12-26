package com.loomai.control.generation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.loomai.control.common.Ids;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class GenerationPlanRepository {
    private static final String PLAN_COLS = "id, project_id, app_spec_id, app_spec_version_no, status, "
            + "created_by, created_at, updated_at";
    private static final String TASK_COLS = "id, plan_id, task_key, task_no, artifact_kind, depends_on, input_refs, "
            + "expected_artifact_key, status, artifact_id, revision_id, message, started_at, finished_at, created_at";

    private final DSLContext db;
    private final ObjectMapper json;

    public GenerationPlanRepository(DSLContext db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public void insertPlan(UUID id, UUID tenantId, UUID projectId, UUID appSpecId, int appSpecVersionNo,
                           UUID createdBy) {
        db.execute("insert into control.generation_plan "
                        + "(id, tenant_id, project_id, app_spec_id, app_spec_version_no, status, created_by, "
                        + "created_at, updated_at) values (?, ?, ?, ?, ?, 'queued', ?, current_timestamp(6), "
                        + "current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(projectId), Ids.binary(appSpecId),
                appSpecVersionNo, Ids.binary(createdBy));
    }

    public void insertTask(UUID id, UUID tenantId, UUID planId, String taskKey, int taskNo, String artifactKind,
                           List<String> dependsOn, List<String> inputRefs, String expectedArtifactKey) {
        db.execute("insert into control.generation_task "
                        + "(id, tenant_id, plan_id, task_key, task_no, artifact_kind, depends_on, input_refs, "
                        + "expected_artifact_key, status, created_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', "
                        + "current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), Ids.binary(planId), taskKey, taskNo, artifactKind,
                jsonString(dependsOn), jsonString(inputRefs), expectedArtifactKey);
    }

    public Optional<GenerationPlan> findById(UUID tenantId, UUID planId) {
        Record row = db.fetchOne("select " + PLAN_COLS + " from control.generation_plan "
                + "where tenant_id = ? and id = ?", Ids.binary(tenantId), Ids.binary(planId));
        return Optional.ofNullable(row).map(r -> plan(r, listTasks(tenantId, planId)));
    }

    public List<GenerationPlan> findByProject(UUID tenantId, UUID projectId) {
        return db.fetch("select " + PLAN_COLS + " from control.generation_plan "
                        + "where tenant_id = ? and project_id = ? order by created_at desc, id desc limit 50",
                Ids.binary(tenantId), Ids.binary(projectId))
                .map(r -> plan(r, listTasks(tenantId, Ids.fromBytes(r.get("id", byte[].class)))));
    }

    public List<GenerationPlan> findByAppSpec(UUID tenantId, UUID appSpecId) {
        return db.fetch("select " + PLAN_COLS + " from control.generation_plan "
                        + "where tenant_id = ? and app_spec_id = ? order by created_at desc, id desc",
                Ids.binary(tenantId), Ids.binary(appSpecId))
                .map(r -> plan(r, listTasks(tenantId, Ids.fromBytes(r.get("id", byte[].class)))));
    }

    public List<GenerationTask> listTasks(UUID tenantId, UUID planId) {
        return db.fetch("select " + TASK_COLS + " from control.generation_task "
                + "where tenant_id = ? and plan_id = ? order by task_no, id",
                Ids.binary(tenantId), Ids.binary(planId)).map(this::task);
    }

    public void markPlanStatus(UUID tenantId, UUID planId, String status) {
        db.execute("update control.generation_plan set status = ?, updated_at = current_timestamp(6) "
                + "where tenant_id = ? and id = ?", status, Ids.binary(tenantId), Ids.binary(planId));
    }

    public void markTaskRunning(UUID tenantId, UUID taskId) {
        db.execute("update control.generation_task set status = 'running', "
                        + "started_at = coalesce(started_at, current_timestamp(6)), finished_at = null "
                        + "where tenant_id = ? and id = ?", Ids.binary(tenantId), Ids.binary(taskId));
    }

    public void markTaskComplete(UUID tenantId, UUID taskId, UUID artifactId, UUID revisionId) {
        db.execute("update control.generation_task set status = 'complete', artifact_id = ?, revision_id = ?, "
                        + "message = null, finished_at = current_timestamp(6) where tenant_id = ? and id = ?",
                Ids.binary(artifactId), Ids.binary(revisionId), Ids.binary(tenantId), Ids.binary(taskId));
    }

    public void markTaskFailed(UUID tenantId, UUID taskId, String message) {
        db.execute("update control.generation_task set status = 'failed', message = ?, "
                        + "finished_at = current_timestamp(6) where tenant_id = ? and id = ?",
                truncate(message), Ids.binary(tenantId), Ids.binary(taskId));
    }

    public void markTaskBlocked(UUID tenantId, UUID taskId, String message) {
        db.execute("update control.generation_task set status = 'blocked', message = ?, "
                        + "finished_at = current_timestamp(6) where tenant_id = ? and id = ?",
                truncate(message), Ids.binary(tenantId), Ids.binary(taskId));
    }

    public int cancelPendingTasks(UUID tenantId, UUID planId) {
        return db.execute("update control.generation_task set status = 'cancelled', message = 'Plan cancelled', "
                        + "finished_at = current_timestamp(6) "
                        + "where tenant_id = ? and plan_id = ? and status = 'pending'",
                Ids.binary(tenantId), Ids.binary(planId));
    }

    private GenerationPlan plan(Record row, List<GenerationTask> tasks) {
        return new GenerationPlan(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("project_id", byte[].class)),
                Ids.fromBytes(row.get("app_spec_id", byte[].class)),
                row.get("app_spec_version_no", Integer.class),
                row.get("status", String.class),
                Ids.fromBytes(row.get("created_by", byte[].class)),
                instant(row.get("created_at", LocalDateTime.class)),
                instant(row.get("updated_at", LocalDateTime.class)),
                tasks);
    }

    private GenerationTask task(Record row) {
        byte[] artifact = row.get("artifact_id", byte[].class);
        byte[] revision = row.get("revision_id", byte[].class);
        return new GenerationTask(
                Ids.fromBytes(row.get("id", byte[].class)),
                Ids.fromBytes(row.get("plan_id", byte[].class)),
                row.get("task_key", String.class),
                row.get("task_no", Integer.class),
                row.get("artifact_kind", String.class),
                jsonList(row.get("depends_on", String.class)),
                jsonList(row.get("input_refs", String.class)),
                row.get("expected_artifact_key", String.class),
                row.get("status", String.class),
                artifact == null ? null : Ids.fromBytes(artifact),
                revision == null ? null : Ids.fromBytes(revision),
                row.get("message", String.class),
                instant(row.get("started_at", LocalDateTime.class)),
                instant(row.get("finished_at", LocalDateTime.class)),
                instant(row.get("created_at", LocalDateTime.class)));
    }

    private List<String> jsonList(String raw) {
        if (raw == null) return List.of();
        try {
            return json.readValue(raw, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("generation JSON array is invalid", e);
        }
    }

    private String jsonString(List<String> values) {
        try {
            return json.writeValueAsString(values == null ? List.of() : values);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("generation JSON is not serializable", e);
        }
    }

    private static String truncate(String value) {
        if (value == null) return null;
        return value.length() > 1000 ? value.substring(0, 1000) : value;
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
