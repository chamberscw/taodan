-- LoomAI · FR-06-04 project/domain versioned evaluation sets and regression ledger.

SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE evaluation_set (
  id          BINARY(16)  NOT NULL,
  tenant_id   BINARY(16)  NOT NULL,
  project_id  BINARY(16)  NULL,
  set_key     VARCHAR(64) NOT NULL,
  version     VARCHAR(32) NOT NULL,
  definition  JSON        NOT NULL,
  digest      CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_by  BINARY(16)  NOT NULL,
  created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_evaluation_set_key_version (tenant_id, set_key, version),
  KEY ix_evaluation_set_project (tenant_id, project_id),
  CONSTRAINT fk_evaluation_set_project FOREIGN KEY (project_id) REFERENCES project(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE evaluation_set_run (
  id                BINARY(16)  NOT NULL,
  tenant_id         BINARY(16)  NOT NULL,
  evaluation_set_id BINARY(16)  NOT NULL,
  model_version     VARCHAR(64) NOT NULL,
  prompt_version    VARCHAR(64) NOT NULL,
  ir_version        VARCHAR(64) NOT NULL,
  engine_version    VARCHAR(64) NOT NULL,
  evaluator_version VARCHAR(32) NOT NULL,
  total             INT UNSIGNED NOT NULL,
  passed            INT UNSIGNED NOT NULL,
  score             DECIMAL(6,4) NOT NULL,
  critical_failed   INT UNSIGNED NOT NULL,
  safety_failed     INT UNSIGNED NOT NULL,
  gate_passed       TINYINT(1) NOT NULL,
  regression_blocked TINYINT(1) NOT NULL DEFAULT 0,
  baseline_run_id   BINARY(16) NULL,
  results           JSON        NOT NULL,
  trace_id          VARCHAR(64) NULL,
  created_by        BINARY(16)  NOT NULL,
  created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_eval_set_run_set_created (evaluation_set_id, created_at),
  CONSTRAINT fk_eval_set_run_set FOREIGN KEY (evaluation_set_id) REFERENCES evaluation_set(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
