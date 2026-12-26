-- ============================================================================
-- LoomAI · FR-04-02 deterministic test simulation ledger
-- Results are bound to test-case digest + project IR digest + simulated clock.
-- ============================================================================
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE test_simulation_run (
  id                     BINARY(16)  NOT NULL,
  tenant_id              BINARY(16)  NOT NULL,
  project_id             BINARY(16)  NOT NULL,
  test_case_artifact_id  BINARY(16)  NOT NULL,
  test_case_revision_id  BINARY(16)  NOT NULL,
  test_case_digest       CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  ir_digest              CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status                 VARCHAR(16) NOT NULL,
  clock_start            VARCHAR(64) NOT NULL,
  clock_end              VARCHAR(64) NOT NULL,
  dry_run                TINYINT(1)  NOT NULL DEFAULT 1,
  result                 JSON        NOT NULL,
  trace_id               VARCHAR(64) NULL,
  created_by             BINARY(16)  NOT NULL,
  created_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_sim_run_project_created (tenant_id, project_id, created_at),
  KEY ix_sim_run_test_case (test_case_artifact_id, created_at),
  CONSTRAINT fk_sim_run_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_sim_run_artifact FOREIGN KEY (test_case_artifact_id) REFERENCES artifact(id),
  CONSTRAINT ck_sim_run_status CHECK (status IN ('passed','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
