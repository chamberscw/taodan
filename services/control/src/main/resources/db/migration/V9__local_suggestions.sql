-- LoomAI · FR-03-04 deterministic conversational local suggestions.
-- Suggestions are proposals only; accepting creates a normal ChangeSet (H2), never edits artifacts.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE local_suggestion (
  id             BINARY(16)   NOT NULL,
  tenant_id      BINARY(16)   NOT NULL,
  project_id     BINARY(16)   NOT NULL,
  artifact_id    BINARY(16)   NOT NULL,
  base_digest    CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  selection_path VARCHAR(512) NOT NULL,
  instruction    TEXT         NOT NULL,
  status         VARCHAR(16)  NOT NULL DEFAULT 'open',
  title          VARCHAR(300) NOT NULL,
  rationale      TEXT         NOT NULL,
  impact         TEXT         NOT NULL,
  risk           VARCHAR(4)   NOT NULL DEFAULT 'R1',
  proposal       JSON         NOT NULL,
  change_set_id  BINARY(16)   NULL,
  created_by     BINARY(16)   NOT NULL,
  created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  decided_by     BINARY(16)   NULL,
  decided_at     DATETIME(6)  NULL,
  PRIMARY KEY (id),
  KEY ix_local_suggestion_artifact_status (tenant_id, artifact_id, status),
  CONSTRAINT fk_local_suggestion_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT fk_local_suggestion_artifact FOREIGN KEY (artifact_id) REFERENCES artifact(id),
  CONSTRAINT ck_local_suggestion_status CHECK (status IN ('open','accepted','ignored','stale')),
  CONSTRAINT ck_local_suggestion_risk CHECK (risk IN ('R1','R2','R3'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
