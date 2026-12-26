-- ============================================================================
-- LoomAI · platform baseline v1.0
-- Agent scope authorization, tenant model-gateway policy, evaluation runs.
-- Release/deployment/outbox/audit tables already exist in V1.
-- ============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE agent_scope (
  id            BINARY(16)   NOT NULL,
  tenant_id     BINARY(16)   NOT NULL,
  project_id    BINARY(16)   NOT NULL,
  user_id       BINARY(16)   NOT NULL,
  task_id       VARCHAR(128) NOT NULL,
  agent_role    VARCHAR(64)  NOT NULL,
  capabilities  JSON         NOT NULL,
  status        VARCHAR(16)  NOT NULL DEFAULT 'active',
  expires_at    DATETIME(6)  NOT NULL,
  created_by    BINARY(16)   NOT NULL,
  created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  revoked_by    BINARY(16)   NULL,
  revoked_at    DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_agent_scope_tenant_project (tenant_id, project_id, status, expires_at),
  KEY ix_agent_scope_user (tenant_id, user_id, status),
  CONSTRAINT fk_agent_scope_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_agent_scope_status CHECK (status IN ('active','revoked','expired'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Short-lived Agent authorization envelope: user ∩ project ∩ task capabilities ∩ policy';

CREATE TABLE model_gateway_policy (
  tenant_id  BINARY(16)   NOT NULL,
  policy     JSON         NOT NULL,
  version    INT UNSIGNED NOT NULL DEFAULT 1,
  updated_by BINARY(16)   NOT NULL,
  updated_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Tenant model route policy. No credentials: endpoint secret references are resolved out of band.';

CREATE TABLE evaluation_run (
  id                BINARY(16)   NOT NULL,
  tenant_id         BINARY(16)   NOT NULL,
  dataset_key       VARCHAR(64)  NOT NULL,
  dataset_digest    CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  evaluator_version VARCHAR(32)  NOT NULL,
  model_version     VARCHAR(64)  NOT NULL,
  total             INT UNSIGNED NOT NULL,
  passed            INT UNSIGNED NOT NULL,
  score             DECIMAL(6,4) NOT NULL,
  results           JSON         NOT NULL,
  trace_id          VARCHAR(64)  NULL,
  created_by        BINARY(16)   NOT NULL,
  created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_eval_run_tenant_created (tenant_id, created_at),
  KEY ix_eval_run_dataset (tenant_id, dataset_key, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='Reproducible baseline evaluation ledger, keyed by dataset digest + evaluator/model versions';
