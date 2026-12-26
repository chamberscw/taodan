-- LoomAI · Phase 4 H3 release approval record (snapshot of auto notes + impact preview)
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE release_approval (
  id             BINARY(16)  NOT NULL,
  tenant_id      BINARY(16)  NOT NULL,
  project_id     BINARY(16)  NOT NULL,
  release_id     BINARY(16)  NOT NULL,
  status         VARCHAR(16) NOT NULL DEFAULT 'pending',
  requested_by   BINARY(16)  NOT NULL,
  requested_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  summary        JSON        NOT NULL,
  decided_by     BINARY(16)  NULL,
  decided_at     DATETIME(6) NULL,
  decision_note  VARCHAR(2000) NULL,
  consumed_at    DATETIME(6) NULL,
  PRIMARY KEY (id),
  KEY ix_release_approval_release (tenant_id, release_id, requested_at),
  KEY ix_release_approval_status (tenant_id, project_id, status),
  CONSTRAINT fk_release_approval_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_release_approval_release FOREIGN KEY (release_id) REFERENCES `release`(id),
  CONSTRAINT ck_release_approval_status CHECK (status IN ('pending','approved','rejected','cancelled'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
