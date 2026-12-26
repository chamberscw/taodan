-- LoomAI · Phase 6 scale governance: curated project memory + per-project AI budgets
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE project_memory (
  id            BINARY(16)   NOT NULL,
  tenant_id     BINARY(16)   NOT NULL,
  project_id    BINARY(16)   NOT NULL,
  kind          VARCHAR(24)  NOT NULL,
  title         VARCHAR(200) NOT NULL,
  content       TEXT         NOT NULL,
  source_ref    VARCHAR(500) NOT NULL,
  status        VARCHAR(16)  NOT NULL DEFAULT 'proposed',
  created_by    BINARY(16)   NOT NULL,
  created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_by    BINARY(16)   NOT NULL,
  updated_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  confirmed_by  BINARY(16)   NULL,
  confirmed_at  DATETIME(6)  NULL,
  expires_at    DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_project_memory_project_status (tenant_id, project_id, status, kind),
  KEY ix_project_memory_expiry (tenant_id, project_id, expires_at),
  CONSTRAINT fk_project_memory_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_project_memory_kind CHECK (kind IN ('decision','term','constraint')),
  CONSTRAINT ck_project_memory_status CHECK (status IN ('proposed','confirmed','expired'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ai_budget_policy (
  project_id                     BINARY(16) NOT NULL,
  tenant_id                      BINARY(16) NOT NULL,
  enabled                        TINYINT(1) NOT NULL DEFAULT 1,
  monthly_budget_micros          BIGINT     NOT NULL DEFAULT 10000000,
  warning_percent                TINYINT UNSIGNED NOT NULL DEFAULT 80,
  max_concurrent_agent_runs      INT UNSIGNED NOT NULL DEFAULT 2,
  input_price_micros_per_million BIGINT     NOT NULL DEFAULT 500000,
  output_price_micros_per_million BIGINT    NOT NULL DEFAULT 1500000,
  updated_by                     BINARY(16) NOT NULL,
  updated_at                     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (project_id),
  KEY ix_ai_budget_tenant (tenant_id),
  CONSTRAINT fk_ai_budget_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_ai_budget_warning CHECK (warning_percent BETWEEN 1 AND 100),
  CONSTRAINT ck_ai_budget_conc CHECK (max_concurrent_agent_runs >= 1),
  CONSTRAINT ck_ai_budget_amounts CHECK (monthly_budget_micros >= 0 AND input_price_micros_per_million >= 0 AND output_price_micros_per_million >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ai_spend_ledger (
  id               BINARY(16)   NOT NULL,
  tenant_id        BINARY(16)   NOT NULL,
  project_id       BINARY(16)   NOT NULL,
  kind             VARCHAR(24)  NOT NULL,
  amount_micros    BIGINT       NOT NULL,
  prompt_tokens    INT UNSIGNED NULL,
  completion_tokens INT UNSIGNED NULL,
  provider         VARCHAR(100) NULL,
  model            VARCHAR(200) NULL,
  reference_id     VARCHAR(200) NULL,
  reason           VARCHAR(1000) NULL,
  created_by       BINARY(16)   NOT NULL,
  occurred_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_ai_spend_project_month (tenant_id, project_id, occurred_at),
  KEY ix_ai_spend_kind (tenant_id, project_id, kind),
  CONSTRAINT fk_ai_spend_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_ai_spend_kind CHECK (kind IN ('model_invocation','manual_adjustment'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
