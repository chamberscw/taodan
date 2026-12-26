-- LoomAI · Phase 2 process runtime: real tasks, actions, SLA timers, notifications,
-- application-role memberships and instance initiator.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

ALTER TABLE process_instance
  ADD COLUMN initiator_id BINARY(16) NULL AFTER release_version,
  ADD KEY ix_process_instance_initiator (tenant_id, initiator_id);

CREATE TABLE application_role_assignment (
  tenant_id  BINARY(16) NOT NULL,
  project_id BINARY(16) NOT NULL,
  user_id    BINARY(16) NOT NULL,
  role_id    VARCHAR(160) NOT NULL,
  granted_by BINARY(16) NOT NULL,
  granted_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  revoked_at DATETIME(6) NULL,
  PRIMARY KEY (tenant_id, project_id, user_id, role_id),
  KEY ix_app_role_project_role (tenant_id, project_id, role_id),
  KEY ix_app_role_user (tenant_id, user_id),
  CONSTRAINT fk_app_role_project FOREIGN KEY (project_id) REFERENCES project(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE runtime_task (
  id               BINARY(16) NOT NULL,
  tenant_id        BINARY(16) NOT NULL,
  project_id       BINARY(16) NOT NULL,
  instance_id      BINARY(16) NOT NULL,
  release_id       BINARY(16) NULL,
  node_id          VARCHAR(128) NOT NULL,
  form_ref         VARCHAR(160) NULL,
  title            VARCHAR(200) NOT NULL,
  assignee_kind    VARCHAR(16) NOT NULL,
  assignee_role_id VARCHAR(160) NULL,
  assignee_user_id BINARY(16) NULL,
  status           VARCHAR(16) NOT NULL DEFAULT 'open',
  decision         VARCHAR(16) NULL,
  due_at           DATETIME(6) NULL,
  created_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  completed_at     DATETIME(6) NULL,
  completed_by     BINARY(16) NULL,
  PRIMARY KEY (id),
  KEY ix_runtime_task_project_status (tenant_id, project_id, status),
  KEY ix_runtime_task_instance_status (tenant_id, instance_id, status),
  KEY ix_runtime_task_role (tenant_id, project_id, assignee_role_id, status),
  KEY ix_runtime_task_user (tenant_id, project_id, assignee_user_id, status),
  KEY ix_runtime_task_due (status, due_at),
  CONSTRAINT fk_runtime_task_instance FOREIGN KEY (instance_id) REFERENCES process_instance(id),
  CONSTRAINT fk_runtime_task_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_runtime_task_status CHECK (status IN ('open','completed','rejected','cancelled')),
  CONSTRAINT ck_runtime_task_decision CHECK (decision IS NULL OR decision IN ('approved','rejected')),
  CONSTRAINT ck_runtime_task_assignee CHECK (assignee_kind IN ('user','role','initiator'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE runtime_task_action (
  id             BINARY(16) NOT NULL,
  tenant_id      BINARY(16) NOT NULL,
  project_id     BINARY(16) NOT NULL,
  instance_id    BINARY(16) NOT NULL,
  task_id        BINARY(16) NULL,
  actor_id       BINARY(16) NOT NULL,
  action         VARCHAR(24) NOT NULL,
  comment        TEXT NULL,
  data_json      JSON NULL,
  variables_json JSON NULL,
  result_json    JSON NULL,
  trace_id       VARCHAR(64) NULL,
  created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_runtime_action_task (tenant_id, task_id, created_at),
  KEY ix_runtime_action_instance (tenant_id, instance_id, created_at),
  CONSTRAINT fk_runtime_action_instance FOREIGN KEY (instance_id) REFERENCES process_instance(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE runtime_timer (
  id          BINARY(16) NOT NULL,
  tenant_id   BINARY(16) NOT NULL,
  project_id  BINARY(16) NOT NULL,
  instance_id BINARY(16) NOT NULL,
  task_id     BINARY(16) NOT NULL,
  node_id     VARCHAR(128) NOT NULL,
  timer_id    VARCHAR(160) NOT NULL,
  duration    VARCHAR(32) NOT NULL,
  due_at      DATETIME(6) NOT NULL,
  status      VARCHAR(16) NOT NULL DEFAULT 'scheduled',
  fired_at    DATETIME(6) NULL,
  created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_runtime_timer_task_timer (tenant_id, task_id, timer_id),
  KEY ix_runtime_timer_due (status, due_at),
  CONSTRAINT fk_runtime_timer_task FOREIGN KEY (task_id) REFERENCES runtime_task(id),
  CONSTRAINT ck_runtime_timer_status CHECK (status IN ('scheduled','fired','cancelled','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE runtime_notification (
  id                BINARY(16) NOT NULL,
  tenant_id         BINARY(16) NOT NULL,
  project_id        BINARY(16) NOT NULL,
  instance_id       BINARY(16) NOT NULL,
  task_id           BINARY(16) NULL,
  recipient_user_id BINARY(16) NULL,
  recipient_role_id VARCHAR(160) NULL,
  kind              VARCHAR(32) NOT NULL,
  title             VARCHAR(200) NOT NULL,
  message           TEXT NULL,
  source_key        VARCHAR(160) NULL,
  created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  read_at           DATETIME(6) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uq_runtime_notification_source (tenant_id, source_key),
  KEY ix_runtime_notification_user (tenant_id, recipient_user_id, created_at),
  KEY ix_runtime_notification_role (tenant_id, recipient_role_id, created_at),
  CONSTRAINT fk_runtime_notification_instance FOREIGN KEY (instance_id) REFERENCES process_instance(id),
  CONSTRAINT fk_runtime_notification_task FOREIGN KEY (task_id) REFERENCES runtime_task(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
