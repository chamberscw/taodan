-- LoomAI · query-path indexes for project list endpoints, audit queries and worker polls.
-- Each index matches an existing WHERE + ORDER BY access path (see services/control queries);
-- all statements are additive and safe to apply on an existing database.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

-- Project task list: where tenant/project [status] order by created_at desc, id desc.
ALTER TABLE control.runtime_task
  ADD KEY ix_runtime_task_project_created (tenant_id, project_id, created_at, id);

-- Project notification feed: where tenant/project order by created_at desc, id desc.
ALTER TABLE control.runtime_notification
  ADD KEY ix_runtime_notification_project (tenant_id, project_id, created_at, id);

-- Process instance list: where tenant/project [status] order by started_at desc, id desc.
ALTER TABLE control.process_instance
  ADD KEY ix_process_instance_project_started (tenant_id, project_id, started_at, id);

-- Requirement list: where tenant/project order by created_at desc, id desc.
ALTER TABLE control.requirement
  ADD KEY ix_requirement_project_created (tenant_id, project_id, created_at, id);

-- Evaluation set run list: where tenant [project] order by created_at desc, id desc.
ALTER TABLE control.evaluation_set_run
  ADD KEY ix_eval_set_run_tenant_created (tenant_id, created_at, id);

-- Agent run list: where tenant/project order by created_at desc, id desc.
ALTER TABLE agent.agent_run
  ADD KEY ix_agent_run_project_created (tenant_id, project_id, created_at, id);

-- Audit trail: tenant-wide newest-first listing and per-actor data-subject exports.
-- audit_event is partitioned by occurred_at, which both indexes include.
ALTER TABLE ops.audit_event
  ADD KEY ix_audit_tenant_time (tenant_id, occurred_at, id),
  ADD KEY ix_audit_tenant_actor_time (tenant_id, actor_id, occurred_at);
