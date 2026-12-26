-- LoomAI · FR-04-03..06 release preflight, canary-aware deployments and in-flight instance policy.

SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE release_preflight (
  id          BINARY(16)  NOT NULL,
  tenant_id   BINARY(16)  NOT NULL,
  project_id  BINARY(16)  NOT NULL,
  release_id  BINARY(16)  NOT NULL,
  status      VARCHAR(16) NOT NULL,
  checks      JSON        NOT NULL,
  created_by  BINARY(16)  NOT NULL,
  created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_release_preflight_release (tenant_id, release_id, created_at),
  CONSTRAINT fk_release_preflight_release FOREIGN KEY (release_id) REFERENCES `release`(id),
  CONSTRAINT ck_release_preflight_status CHECK (status IN ('passed','blocked'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE process_instance (
  id               BINARY(16)  NOT NULL,
  tenant_id        BINARY(16)  NOT NULL,
  project_id       BINARY(16)  NOT NULL,
  process_key      VARCHAR(128) NOT NULL,
  release_id       BINARY(16)  NULL,
  release_version  INT UNSIGNED NULL,
  current_node_id  VARCHAR(128) NULL,
  status           VARCHAR(16) NOT NULL DEFAULT 'running',
  data_json        JSON        NULL,
  variables_json   JSON        NULL,
  started_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  finished_at      DATETIME(6) NULL,
  PRIMARY KEY (id),
  KEY ix_process_instance_project_status (tenant_id, project_id, status),
  KEY ix_process_instance_release (tenant_id, release_id),
  CONSTRAINT fk_process_instance_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_process_instance_release FOREIGN KEY (release_id) REFERENCES `release`(id),
  CONSTRAINT ck_process_instance_status CHECK (status IN ('running','completed','cancelled'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='FR-04-06: instance keeps the release_id and version it started with; migration is explicit and preflighted';

CREATE TABLE instance_migration (
  id               BINARY(16)  NOT NULL,
  tenant_id        BINARY(16)  NOT NULL,
  project_id       BINARY(16)  NOT NULL,
  target_release_id BINARY(16) NOT NULL,
  status           VARCHAR(16) NOT NULL DEFAULT 'preflight',
  eligible_count   INT UNSIGNED NOT NULL DEFAULT 0,
  ineligible_count INT UNSIGNED NOT NULL DEFAULT 0,
  result           JSON        NOT NULL,
  created_by       BINARY(16)  NOT NULL,
  created_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  executed_by      BINARY(16)  NULL,
  executed_at      DATETIME(6) NULL,
  PRIMARY KEY (id),
  KEY ix_instance_migration_project (tenant_id, project_id, created_at),
  CONSTRAINT fk_instance_migration_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_instance_migration_release FOREIGN KEY (target_release_id) REFERENCES `release`(id),
  CONSTRAINT ck_instance_migration_status CHECK (status IN ('preflight','migrated','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
