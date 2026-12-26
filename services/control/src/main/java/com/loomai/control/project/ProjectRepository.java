package com.loomai.control.project;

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

/** Explicit SQL + jOOQ row mapping; full SQL remains visible for review. */
@Repository
public class ProjectRepository {
    private static final String COLS =
            "id, name, description, status, draft_revision, active_release_id, created_at, updated_at";
    private final DSLContext db;

    public ProjectRepository(DSLContext db) {
        this.db = db;
    }

    public List<Project> findAll(UUID tenantId) {
        return db.fetch("select " + COLS + " from control.project where tenant_id = ? "
                        + "order by created_at desc, id desc limit 100",
                Ids.binary(tenantId)).map(this::map);
    }

    public Optional<Project> findById(UUID tenantId, UUID id) {
        Record record = db.fetchOne("select " + COLS + " from control.project "
                + "where tenant_id = ? and id = ?", Ids.binary(tenantId), Ids.binary(id));
        return Optional.ofNullable(record).map(this::map);
    }

    /** Used by ChangeSet apply: lock the project row before comparing draft_revision. */
    public Optional<Project> lockById(UUID tenantId, UUID id) {
        Record record = db.fetchOne("select " + COLS + " from control.project "
                + "where tenant_id = ? and id = ? for update",
                Ids.binary(tenantId), Ids.binary(id));
        return Optional.ofNullable(record).map(this::map);
    }

    public void insert(UUID id, UUID tenantId, UUID actorId, String name, String description) {
        db.execute("insert into control.project "
                        + "(id, tenant_id, name, description, status, draft_revision, created_by, created_at, updated_at) "
                        + "values (?, ?, ?, ?, 'active', 0, ?, current_timestamp(6), current_timestamp(6))",
                Ids.binary(id), Ids.binary(tenantId), name, description, Ids.binary(actorId));
    }

    public boolean bumpDraftRevision(UUID tenantId, UUID projectId, long expectedRevision) {
        int updated = db.execute("update control.project set draft_revision = draft_revision + 1, "
                        + "updated_at = current_timestamp(6) "
                        + "where id = ? and tenant_id = ? and draft_revision = ?",
                Ids.binary(projectId), Ids.binary(tenantId), expectedRevision);
        return updated == 1;
    }

    /**
     * Hard-deletes a project and every row owned by it, in foreign-key order.
     *
     * <p>Must run inside a transaction. Tables whose FKs already cascade
     * ({@code generation_task}, {@code requirement_attachment} and the lowcode
     * projection children) are removed through their parent; everything else is
     * deleted explicitly, children before parents.
     * {@code ops.audit_event} is append-only and intentionally retained; the
     * caller records a {@code project.deleted} event after the cascade.</p>
     */
    public void deleteCascade(UUID tenantId, UUID projectId) {
        byte[] tenant = Ids.binary(tenantId);
        byte[] project = Ids.binary(projectId);

        // Break the circular pointers first: project -> release, artifact -> revision, release -> release.
        db.execute("update control.project set active_release_id = null where tenant_id = ? and id = ?", tenant, project);
        db.execute("update control.artifact set current_revision_id = null where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("update control.release set supersedes_release_id = null where tenant_id = ? and project_id = ?", tenant, project);

        // Process runtime: timers/notifications -> task actions -> tasks -> instances -> migrations.
        db.execute("delete from control.runtime_timer where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.runtime_notification where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.runtime_task_action where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.runtime_task where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.process_instance where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.instance_migration where tenant_id = ? and project_id = ?", tenant, project);

        // Releases: preflight / approvals / deployments -> release.
        db.execute("delete from control.release_preflight where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.release_approval where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.deployment where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.release where tenant_id = ? and project_id = ?", tenant, project);

        // Change sets: findings -> runs, operations / atomic groups / revisions -> change_set.
        db.execute("delete f from control.validation_finding f join control.validation_run r on r.id = f.validation_run_id "
                + "where r.tenant_id = ? and r.project_id = ?", tenant, project);
        db.execute("delete from control.validation_run where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete o from control.change_operation o join control.change_set cs on cs.id = o.change_set_id "
                + "where cs.tenant_id = ? and cs.project_id = ?", tenant, project);
        db.execute("delete g from control.atomic_group g join control.change_set cs on cs.id = g.change_set_id "
                + "where cs.tenant_id = ? and cs.project_id = ?", tenant, project);
        db.execute("delete ar from control.artifact_revision ar join control.artifact a on a.id = ar.artifact_id "
                + "where a.tenant_id = ? and a.project_id = ?", tenant, project);
        db.execute("delete from control.change_set where tenant_id = ? and project_id = ?", tenant, project);

        // Requirements: generation plans -> app specs -> clarifications -> requirements (attachments cascade).
        db.execute("delete from control.generation_plan where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.app_spec where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete c from control.requirement_clarification c join control.requirement r on r.id = c.requirement_id "
                + "where r.tenant_id = ? and r.project_id = ?", tenant, project);
        db.execute("delete from control.requirement where tenant_id = ? and project_id = ?", tenant, project);

        // Artifacts and their side tables.
        db.execute("delete from control.test_simulation_run where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.element_lock where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.local_suggestion where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.artifact where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from lowcode.lc_projection where tenant_id = ? and project_id = ?", tenant, project);

        // Agent and assist rows carry project_id without a foreign key; children first.
        db.execute("delete l from agent.tool_call_log l join agent.agent_run r on r.id = l.agent_run_id "
                + "where r.tenant_id = ? and r.project_id = ?", tenant, project);
        db.execute("delete c from agent.agent_checkpoint c join agent.agent_run r on r.id = c.run_id "
                + "where r.tenant_id = ? and r.project_id = ?", tenant, project);
        db.execute("delete from agent.agent_run where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete f from assist.feedback f join assist.assistant_suggestion s on s.id = f.suggestion_id "
                + "where s.tenant_id = ? and s.project_id = ?", tenant, project);
        db.execute("delete from assist.assistant_suggestion where tenant_id = ? and project_id = ?", tenant, project);

        // Project-scoped configuration and governance rows.
        db.execute("delete from control.agent_scope where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete r from control.evaluation_set_run r join control.evaluation_set s on s.id = r.evaluation_set_id "
                + "where s.tenant_id = ? and s.project_id = ?", tenant, project);
        db.execute("delete from control.evaluation_set where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.application_role_assignment where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.project_role_assignment where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.data_subject_request where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.project_memory where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.ai_spend_ledger where tenant_id = ? and project_id = ?", tenant, project);
        db.execute("delete from control.ai_budget_policy where tenant_id = ? and project_id = ?", tenant, project);

        db.execute("delete from control.project where tenant_id = ? and id = ?", tenant, project);
    }

    private Project map(Record r) {
        byte[] active = r.get("active_release_id", byte[].class);
        return new Project(
                Ids.fromBytes(r.get("id", byte[].class)),
                r.get("name", String.class),
                r.get("description", String.class),
                r.get("status", String.class),
                r.get("draft_revision", Long.class),
                active == null ? null : Ids.fromBytes(active),
                instant(r.get("created_at", LocalDateTime.class)),
                instant(r.get("updated_at", LocalDateTime.class))
        );
    }

    private static Instant instant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
