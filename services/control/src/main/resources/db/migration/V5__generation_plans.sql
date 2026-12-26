-- ============================================================================
-- LoomAI · FR-02 generation plan & dependency-ordered tasks
-- ============================================================================

SET NAMES utf8mb4;
USE control;

CREATE TABLE generation_plan (
  id                    BINARY(16)  NOT NULL,
  tenant_id             BINARY(16)  NOT NULL,
  project_id            BINARY(16)  NOT NULL,
  app_spec_id           BINARY(16)  NOT NULL,
  app_spec_version_no   INT UNSIGNED NOT NULL,
  status                VARCHAR(16) NOT NULL DEFAULT 'queued',
  created_by            BINARY(16)  NOT NULL,
  created_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at            DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_generation_plan_project (tenant_id, project_id, created_at),
  KEY ix_generation_plan_appspec (tenant_id, app_spec_id, created_at),
  CONSTRAINT fk_generation_plan_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_generation_plan_appspec FOREIGN KEY (app_spec_id) REFERENCES app_spec(id),
  CONSTRAINT ck_generation_plan_status CHECK (status IN ('queued','running','completed','failed','cancelled'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='FR-02 生成计划：绑定已确认 AppSpec 版本';

CREATE TABLE generation_task (
  id                    BINARY(16)   NOT NULL,
  tenant_id             BINARY(16)   NOT NULL,
  plan_id               BINARY(16)   NOT NULL,
  task_key              VARCHAR(48)  NOT NULL,
  task_no               INT UNSIGNED NOT NULL,
  artifact_kind         VARCHAR(24)  NOT NULL,
  depends_on            JSON         NOT NULL,
  input_refs            JSON         NOT NULL,
  expected_artifact_key VARCHAR(128) NOT NULL,
  status                VARCHAR(16)  NOT NULL DEFAULT 'pending',
  artifact_id           BINARY(16)   NULL,
  revision_id           BINARY(16)   NULL,
  message               VARCHAR(1000) NULL,
  started_at            DATETIME(6)  NULL,
  finished_at           DATETIME(6)  NULL,
  created_at            DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_generation_task_key (plan_id, task_key),
  KEY ix_generation_task_plan_status (plan_id, status, task_no),
  CONSTRAINT fk_generation_task_plan FOREIGN KEY (plan_id) REFERENCES generation_plan(id) ON DELETE CASCADE,
  CONSTRAINT ck_generation_task_status CHECK (status IN ('pending','running','complete','failed','blocked','cancelled'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='按依赖排序的生成任务；kind 含 form/process/rule/view/permission';
