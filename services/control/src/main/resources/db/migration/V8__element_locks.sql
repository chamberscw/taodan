-- ============================================================================
-- LoomAI · FR-03-06 element locks (field / node / row / whole artifact)
-- A lock at path "/" locks the artifact; other paths are JSON Pointers.
-- Released locks remain for audit/history; active locks are checked by validate.
-- ============================================================================
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE element_lock (
  id            BINARY(16)   NOT NULL,
  tenant_id     BINARY(16)   NOT NULL,
  project_id    BINARY(16)   NOT NULL,
  artifact_id   BINARY(16)   NOT NULL,
  element_path  VARCHAR(512) NOT NULL DEFAULT '/',
  reason        VARCHAR(500) NULL,
  status        VARCHAR(16)  NOT NULL DEFAULT 'active',
  locked_by     BINARY(16)   NOT NULL,
  locked_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  released_by   BINARY(16)   NULL,
  released_at   DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_element_lock_project_status (tenant_id, project_id, status),
  KEY ix_element_lock_artifact_path (artifact_id, element_path, status),
  CONSTRAINT fk_element_lock_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_element_lock_artifact FOREIGN KEY (artifact_id) REFERENCES artifact(id),
  CONSTRAINT ck_element_lock_status CHECK (status IN ('active','released'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
