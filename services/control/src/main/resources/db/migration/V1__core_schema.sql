-- ============================================================================
-- LoomAI · Database Schema V1.0
-- Document: LMA-DB-009 / 数据库表结构说明书 V1.0
-- Target: MySQL 8.4 LTS, InnoDB, utf8mb4 / utf8mb4_0900_ai_ci, session time_zone UTC
-- Scope: control / agent / assist / ops. The Flowable bpm schema is owned by
--        lowcode-bpm and is NOT created or altered by this file.
-- Notes:
--   * IDs are application-generated UUIDv7 (BINARY(16)).
--   * DIGEST columns store 64 lowercase hex characters; the API adds "sha256:".
--   * All JSON columns are validated by the application's JSON Schema 2020-12.
--   * This is a baseline V1 migration; it is not a repeatable/idempotent script.
-- ============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

CREATE SCHEMA IF NOT EXISTS control  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE SCHEMA IF NOT EXISTS agent    CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE SCHEMA IF NOT EXISTS assist   CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE SCHEMA IF NOT EXISTS ops      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

-- ============================================================================
-- control
-- ============================================================================
USE control;

CREATE TABLE project (
  id              BINARY(16)    NOT NULL,
  tenant_id       BINARY(16)    NOT NULL,
  name            VARCHAR(120)  NOT NULL,
  description     VARCHAR(2000) NULL,
  status          VARCHAR(16)   NOT NULL DEFAULT 'active',
  draft_revision  BIGINT UNSIGNED NOT NULL DEFAULT 0,
  active_release_id BINARY(16)  NULL,
  created_by      BINARY(16)    NOT NULL,
  created_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at      DATETIME(6)   NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_project_tenant_name (tenant_id, name),
  KEY ix_project_tenant_status (tenant_id, status),
  CONSTRAINT ck_project_status CHECK (status IN ('active','archived'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='项目聚合根；draft_revision 是 OCC 版本';

CREATE TABLE requirement (
  id                    BINARY(16)  NOT NULL,
  tenant_id             BINARY(16)  NOT NULL,
  project_id            BINARY(16)  NOT NULL,
  source_text           MEDIUMTEXT  NOT NULL,
  source_attachments    JSON        NULL,
  status                VARCHAR(16) NOT NULL DEFAULT 'draft',
  current_spec_version  INT UNSIGNED NULL,
  created_by            BINARY(16)  NOT NULL,
  created_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_requirement_project_status (tenant_id, project_id, status),
  CONSTRAINT fk_requirement_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_requirement_status CHECK (status IN ('draft','clarifying','confirmed','superseded'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE requirement_clarification (
  id             BINARY(16)  NOT NULL,
  tenant_id      BINARY(16)  NOT NULL,
  requirement_id BINARY(16)  NOT NULL,
  question       TEXT        NOT NULL,
  answer         TEXT        NULL,
  assumption     TEXT        NULL,
  status         VARCHAR(16) NOT NULL DEFAULT 'open',
  created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  answered_by    BINARY(16)  NULL,
  answered_at    DATETIME(6) NULL,
  PRIMARY KEY (id),
  KEY ix_clarification_requirement_status (tenant_id, requirement_id, status),
  CONSTRAINT fk_clarification_requirement FOREIGN KEY (requirement_id) REFERENCES requirement(id),
  CONSTRAINT ck_clarification_status CHECK (status IN ('open','answered','accepted','rejected'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE app_spec (
  id                     BINARY(16)  NOT NULL,
  tenant_id              BINARY(16)  NOT NULL,
  project_id             BINARY(16)  NOT NULL,
  requirement_id         BINARY(16)  NOT NULL,
  version_no             INT UNSIGNED NOT NULL,
  status                 VARCHAR(16) NOT NULL DEFAULT 'draft',
  content                JSON        NOT NULL,
  digest                 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  confirmed_by           BINARY(16)  NULL,
  confirmed_at           DATETIME(6) NULL,
  superseded_by_version_no INT UNSIGNED NULL,
  created_by             BINARY(16)  NOT NULL,
  created_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_appspec_project_version (project_id, version_no),
  KEY ix_appspec_requirement (requirement_id, version_no),
  CONSTRAINT fk_appspec_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_appspec_requirement FOREIGN KEY (requirement_id) REFERENCES requirement(id),
  CONSTRAINT ck_appspec_status CHECK (status IN ('draft','confirmed','superseded'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE artifact (
  id                  BINARY(16)   NOT NULL,
  tenant_id           BINARY(16)   NOT NULL,
  project_id          BINARY(16)   NOT NULL,
  kind                VARCHAR(24)  NOT NULL,
  artifact_key        VARCHAR(128) NOT NULL,
  current_revision_id BINARY(16)   NULL,
  created_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_artifact_project_key (project_id, kind, artifact_key),
  KEY ix_artifact_project_updated (tenant_id, project_id, updated_at),
  CONSTRAINT fk_artifact_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_artifact_kind CHECK (kind IN ('form','process','rule','view','permission','testcase'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE change_set (
  id              BINARY(16)  NOT NULL,
  tenant_id       BINARY(16)  NOT NULL,
  project_id      BINARY(16)  NOT NULL,
  base_revision   BIGINT UNSIGNED NOT NULL,
  candidate_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  origin          VARCHAR(16) NOT NULL DEFAULT 'manual',
  status          VARCHAR(16) NOT NULL DEFAULT 'open',
  review_mode     VARCHAR(12) NOT NULL DEFAULT 'explicit',
  title           VARCHAR(200) NULL,
  intent          TEXT        NOT NULL,
  agent_run_id    BINARY(16)  NULL,
  created_by      BINARY(16)  NOT NULL,
  reviewed_by     BINARY(16)  NULL,
  reviewed_at     DATETIME(6) NULL,
  created_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_changeset_project_status_created (tenant_id, project_id, status, created_at),
  KEY ix_changeset_agent_run (agent_run_id),
  CONSTRAINT fk_changeset_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_changeset_origin CHECK (origin IN ('manual','agent','template','import')),
  CONSTRAINT ck_changeset_status CHECK (status IN ('open','in_review','applied','rejected','stale')),
  CONSTRAINT ck_changeset_review_mode CHECK (review_mode IN ('explicit','implicit'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE atomic_group (
  id             BINARY(16)  NOT NULL,
  tenant_id      BINARY(16)  NOT NULL,
  change_set_id  BINARY(16)  NOT NULL,
  group_no       INT UNSIGNED NOT NULL,
  state          VARCHAR(16) NOT NULL DEFAULT 'pending',
  risk_level     VARCHAR(4)  NOT NULL DEFAULT 'R2',
  digest         CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  reason         TEXT        NULL,
  created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_atomic_group_changeset_no (change_set_id, group_no),
  KEY ix_atomic_group_changeset_state (change_set_id, state),
  CONSTRAINT fk_atomic_group_changeset FOREIGN KEY (change_set_id) REFERENCES change_set(id),
  CONSTRAINT ck_atomic_group_state CHECK (state IN ('pending','accepted','rejected')),
  CONSTRAINT ck_atomic_group_risk CHECK (risk_level IN ('R1','R2','R3'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE change_operation (
  id               BINARY(16)   NOT NULL,
  tenant_id        BINARY(16)   NOT NULL,
  change_set_id    BINARY(16)   NOT NULL,
  atomic_group_id  BINARY(16)   NOT NULL,
  artifact_id      BINARY(16)   NOT NULL,
  seq              INT UNSIGNED NOT NULL,
  op               VARCHAR(12)  NOT NULL,
  path             VARCHAR(512) NOT NULL,
  value            JSON         NULL,
  preconditions    JSON         NULL,
  state            VARCHAR(16)  NOT NULL DEFAULT 'pending',
  rationale_refs   JSON         NULL,
  created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_operation_changeset_seq (change_set_id, seq),
  KEY ix_operation_group (change_set_id, atomic_group_id),
  KEY ix_operation_artifact (artifact_id),
  CONSTRAINT fk_operation_changeset FOREIGN KEY (change_set_id) REFERENCES change_set(id),
  CONSTRAINT fk_operation_group FOREIGN KEY (atomic_group_id) REFERENCES atomic_group(id),
  CONSTRAINT fk_operation_artifact FOREIGN KEY (artifact_id) REFERENCES artifact(id),
  CONSTRAINT ck_operation_op CHECK (op IN ('add','replace','remove','move')),
  CONSTRAINT ck_operation_state CHECK (state IN ('pending','accepted','rejected'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE artifact_revision (
  id                    BINARY(16)   NOT NULL,
  tenant_id             BINARY(16)   NOT NULL,
  artifact_id           BINARY(16)   NOT NULL,
  revision_no           INT UNSIGNED NOT NULL,
  content               JSON         NOT NULL,
  digest                CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  origin                VARCHAR(16)  NOT NULL,
  source_change_set_id  BINARY(16)   NULL,
  created_by            BINARY(16)   NOT NULL,
  created_at            DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_artrev_artifact_revision (artifact_id, revision_no),
  KEY ix_artrev_artifact_digest (artifact_id, digest),
  KEY ix_artrev_source_changeset (source_change_set_id),
  CONSTRAINT fk_artrev_artifact FOREIGN KEY (artifact_id) REFERENCES artifact(id),
  CONSTRAINT fk_artrev_changeset FOREIGN KEY (source_change_set_id) REFERENCES change_set(id),
  CONSTRAINT ck_artrev_origin CHECK (origin IN ('manual','agent','template','import'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE validation_run (
  id               BINARY(16)   NOT NULL,
  tenant_id        BINARY(16)   NOT NULL,
  project_id       BINARY(16)   NOT NULL,
  change_set_id    BINARY(16)   NOT NULL,
  candidate_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'running',
  gates            JSON         NULL,
  created_by       BINARY(16)   NOT NULL,
  created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  finished_at      DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_validation_changeset_created (change_set_id, created_at),
  KEY ix_validation_project_status (tenant_id, project_id, status, created_at),
  CONSTRAINT fk_validation_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_validation_changeset FOREIGN KEY (change_set_id) REFERENCES change_set(id),
  CONSTRAINT ck_validation_status CHECK (status IN ('running','passed','warned','blocked'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE validation_finding (
  id                 BINARY(16)   NOT NULL,
  tenant_id          BINARY(16)   NOT NULL,
  validation_run_id  BINARY(16)   NOT NULL,
  gate               VARCHAR(8)   NOT NULL,
  code               VARCHAR(64)  NOT NULL,
  severity           VARCHAR(12)  NOT NULL,
  path               VARCHAR(512) NULL,
  message            TEXT         NOT NULL,
  details            JSON         NULL,
  created_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_finding_run_severity (validation_run_id, severity),
  CONSTRAINT fk_finding_run FOREIGN KEY (validation_run_id) REFERENCES validation_run(id),
  CONSTRAINT ck_finding_gate CHECK (gate IN ('G0','G1','G2','G3','G4','G5')),
  CONSTRAINT ck_finding_severity CHECK (severity IN ('blocker','error','warning','info'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `release` (
  id                    BINARY(16)   NOT NULL,
  tenant_id             BINARY(16)   NOT NULL,
  project_id            BINARY(16)   NOT NULL,
  version_no            INT UNSIGNED NOT NULL,
  status                VARCHAR(20)  NOT NULL DEFAULT 'candidate',
  manifest              JSON         NOT NULL,
  bundle_digest         CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  requested_by          BINARY(16)   NOT NULL,
  approved_by           BINARY(16)   NULL,
  approved_at           DATETIME(6)  NULL,
  approval_note         VARCHAR(2000) NULL,
  supersedes_release_id BINARY(16)   NULL,
  created_at            DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at            DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_release_project_version (project_id, version_no),
  KEY ix_release_project_status (tenant_id, project_id, status, created_at),
  KEY ix_release_supersedes (supersedes_release_id),
  CONSTRAINT fk_release_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_release_supersedes FOREIGN KEY (supersedes_release_id) REFERENCES `release`(id),
  CONSTRAINT ck_release_status CHECK (status IN ('candidate','validating','ready','approved','canary','active','paused','rolled_back','superseded'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE deployment (
  id               BINARY(16)   NOT NULL,
  tenant_id        BINARY(16)   NOT NULL,
  project_id       BINARY(16)   NOT NULL,
  release_id       BINARY(16)   NOT NULL,
  environment      VARCHAR(16)  NOT NULL,
  status           VARCHAR(16)  NOT NULL DEFAULT 'deploying',
  traffic_percent  TINYINT UNSIGNED NOT NULL DEFAULT 0,
  health           JSON         NULL,
  migration_preflight JSON      NULL,
  started_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  paused_at        DATETIME(6)  NULL,
  finished_at      DATETIME(6)  NULL,
  created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_deployment_project_env_status (project_id, environment, status),
  KEY ix_deployment_release (release_id, status),
  CONSTRAINT fk_deployment_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_deployment_release FOREIGN KEY (release_id) REFERENCES `release`(id),
  CONSTRAINT ck_deployment_environment CHECK (environment IN ('dev','staging','prod')),
  CONSTRAINT ck_deployment_status CHECK (status IN ('deploying','canary','active','paused','rolled_back','failed')),
  CONSTRAINT ck_deployment_traffic CHECK (traffic_percent <= 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Cycles are added after both tables exist. A revision/pointer may be null only
-- before the first revision/release; application code treats null as "not set".
ALTER TABLE artifact
  ADD CONSTRAINT fk_artifact_current_revision
  FOREIGN KEY (current_revision_id) REFERENCES artifact_revision(id);
ALTER TABLE project
  ADD CONSTRAINT fk_project_active_release
  FOREIGN KEY (active_release_id) REFERENCES `release`(id);

-- ============================================================================
-- agent
-- ============================================================================
USE agent;

CREATE TABLE agent_run (
  id             BINARY(16)  NOT NULL,
  tenant_id      BINARY(16)  NOT NULL,
  project_id     BINARY(16)  NOT NULL,
  kind           VARCHAR(32) NOT NULL,
  state          VARCHAR(24) NOT NULL DEFAULT 'queued',
  budget         JSON        NULL,
  created_by     BINARY(16)  NOT NULL,
  trace_id       VARCHAR(64) NULL,
  started_at     DATETIME(6) NULL,
  finished_at    DATETIME(6) NULL,
  error_code     VARCHAR(64) NULL,
  error_detail   JSON        NULL,
  created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_agent_run_project_state (project_id, state),
  KEY ix_agent_run_tenant_created (tenant_id, created_at),
  CONSTRAINT ck_agent_run_state CHECK (state IN ('queued','planning','generating','verifying','waiting_input','review_ready','applied','rejected','failed','cancelled','stale'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE agent_checkpoint (
  id          BINARY(16)   NOT NULL,
  tenant_id   BINARY(16)   NOT NULL,
  run_id      BINARY(16)   NOT NULL,
  seq         INT UNSIGNED NOT NULL,
  state       JSON         NOT NULL,
  digest      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_checkpoint_run_seq (run_id, seq),
  KEY ix_checkpoint_run_created (run_id, created_at),
  CONSTRAINT fk_checkpoint_run FOREIGN KEY (run_id) REFERENCES agent_run(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE tool_call_log (
  id              BINARY(16)   NOT NULL,
  tenant_id       BINARY(16)   NOT NULL,
  agent_run_id    BINARY(16)   NOT NULL,
  seq             INT UNSIGNED NOT NULL,
  tool_key        VARCHAR(64)  NOT NULL,
  effect          VARCHAR(16)  NOT NULL,
  request_digest  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  response_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  status          VARCHAR(16)  NOT NULL,
  duration_ms     INT UNSIGNED NULL,
  created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_tool_log_run_seq (agent_run_id, seq),
  KEY ix_tool_log_run_created (agent_run_id, created_at),
  CONSTRAINT fk_tool_log_run FOREIGN KEY (agent_run_id) REFERENCES agent_run(id),
  CONSTRAINT ck_tool_log_effect CHECK (effect IN ('read','candidate','none')),
  CONSTRAINT ck_tool_log_status CHECK (status IN ('ok','error','denied'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ============================================================================
-- assist
-- ============================================================================
USE assist;

CREATE TABLE assistant_suggestion (
  id          BINARY(16)   NOT NULL,
  tenant_id   BINARY(16)   NOT NULL,
  project_id  BINARY(16)   NOT NULL,
  task_id     VARCHAR(64)  NOT NULL,
  task_revision INT UNSIGNED NOT NULL,
  kind        VARCHAR(24)  NOT NULL,
  status      VARCHAR(16)  NOT NULL DEFAULT 'shown',
  content     JSON         NOT NULL,
  citations   JSON         NULL,
  missing_info JSON        NULL,
  trace_id    VARCHAR(64)  NULL,
  created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  expires_at  DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_suggestion_task_revision (tenant_id, task_id, task_revision),
  KEY ix_suggestion_project_created (project_id, created_at),
  CONSTRAINT ck_suggestion_kind CHECK (kind IN ('field_suggestion','task_summary','next_action','answer')),
  CONSTRAINT ck_suggestion_status CHECK (status IN ('shown','adopted','ignored','stale','error'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE feedback (
  id            BINARY(16)   NOT NULL,
  tenant_id     BINARY(16)   NOT NULL,
  suggestion_id BINARY(16)   NOT NULL,
  actor_id      BINARY(16)   NOT NULL,
  result        VARCHAR(20)  NOT NULL,
  reason_code   VARCHAR(32)  NULL,
  note          VARCHAR(2000) NULL,
  created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_feedback_suggestion_created (suggestion_id, created_at),
  CONSTRAINT fk_feedback_suggestion FOREIGN KEY (suggestion_id) REFERENCES assistant_suggestion(id),
  CONSTRAINT ck_feedback_result CHECK (result IN ('helpful','inaccurate','missing_evidence','other'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ============================================================================
-- ops
-- ============================================================================
USE ops;

CREATE TABLE outbox_event (
  id             BINARY(16)   NOT NULL,
  tenant_id      BINARY(16)   NOT NULL,
  aggregate_type VARCHAR(32)  NOT NULL,
  aggregate_id   BINARY(16)   NOT NULL,
  event_type     VARCHAR(64)  NOT NULL,
  payload        JSON         NOT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT 'NEW',
  attempt_count  INT UNSIGNED NOT NULL DEFAULT 0,
  available_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  published_at   DATETIME(6)  NULL,
  created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_outbox_pending (status, available_at),
  KEY ix_outbox_aggregate (aggregate_type, aggregate_id),
  CONSTRAINT ck_outbox_status CHECK (status IN ('NEW','PUBLISHED','FAILED')),
  CONSTRAINT ck_outbox_attempt_count CHECK (attempt_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE job (
  id             BINARY(16)   NOT NULL,
  tenant_id      BINARY(16)   NOT NULL,
  kind           VARCHAR(64)  NOT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT 'READY',
  payload        JSON         NOT NULL,
  run_after      DATETIME(6)  NOT NULL,
  lease_until    DATETIME(6)  NULL,
  lease_owner    VARCHAR(128) NULL,
  attempts       INT UNSIGNED NOT NULL DEFAULT 0,
  max_attempts   INT UNSIGNED NOT NULL DEFAULT 3,
  last_error     JSON         NULL,
  created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_job_ready (status, run_after),
  KEY ix_job_lease (lease_until),
  CONSTRAINT ck_job_status CHECK (status IN ('READY','LEASED','DONE','FAILED','DEAD'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE idempotency_key (
  tenant_id       BINARY(16)   NOT NULL,
  actor_id        BINARY(16)   NOT NULL,
  scope           VARCHAR(128) NOT NULL,
  key_value       VARCHAR(128) NOT NULL,
  request_hash    CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  response_status SMALLINT UNSIGNED NOT NULL,
  response_body   JSON         NULL,
  expires_at      DATETIME(6)  NOT NULL,
  created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (tenant_id, actor_id, scope, key_value),
  KEY ix_idempotency_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE audit_event (
  id             BINARY(16)   NOT NULL,
  tenant_id      BINARY(16)   NOT NULL,
  project_id     BINARY(16)   NULL,
  actor_type     VARCHAR(16)  NOT NULL,
  actor_id       VARCHAR(64)  NOT NULL,
  agent_run_id   BINARY(16)   NULL,
  action         VARCHAR(64)  NOT NULL,
  object_type    VARCHAR(32)  NOT NULL,
  object_id      VARCHAR(64)  NOT NULL,
  object_version VARCHAR(64)  NULL,
  detail         JSON         NULL,
  trace_id       VARCHAR(64)  NULL,
  occurred_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id, occurred_at),
  KEY ix_audit_tenant_project_time (tenant_id, project_id, occurred_at),
  KEY ix_audit_object (tenant_id, object_type, object_id),
  KEY ix_audit_trace (trace_id),
  CONSTRAINT ck_audit_actor_type CHECK (actor_type IN ('user','service','agent','system'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  PARTITION BY RANGE COLUMNS (occurred_at) (
    PARTITION p202612 VALUES LESS THAN ('2027-01-01 00:00:00.000000'),
    PARTITION pmax VALUES LESS THAN (MAXVALUE)
  );
