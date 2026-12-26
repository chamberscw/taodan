-- ============================================================================
-- LoomAI · FR-01 requirement intake, clarification metadata and attachments
-- ============================================================================

SET NAMES utf8mb4;
USE control;

ALTER TABLE requirement_clarification
  ADD COLUMN code        VARCHAR(64) NULL AFTER requirement_id,
  ADD COLUMN impact_score INT UNSIGNED NOT NULL DEFAULT 50 AFTER question,
  ADD COLUMN options_json JSON NULL AFTER impact_score,
  ADD COLUMN reason      TEXT NULL AFTER options_json,
  ADD COLUMN round_no    INT UNSIGNED NOT NULL DEFAULT 1 AFTER reason,
  ADD UNIQUE KEY uq_clarification_requirement_code (requirement_id, code);

CREATE TABLE requirement_attachment (
  id             BINARY(16)  NOT NULL,
  tenant_id      BINARY(16)  NOT NULL,
  project_id     BINARY(16)  NOT NULL,
  requirement_id BINARY(16)  NOT NULL,
  file_name      VARCHAR(255) NOT NULL,
  content_type   VARCHAR(128) NOT NULL,
  size_bytes     BIGINT UNSIGNED NOT NULL,
  sha256         CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  storage_key    VARCHAR(512) NOT NULL,
  parse_status   VARCHAR(16) NOT NULL DEFAULT 'pending',
  parse_error    VARCHAR(1000) NULL,
  parsed_segments JSON NULL,
  created_by     BINARY(16) NOT NULL,
  created_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_requirement_attachment (tenant_id, requirement_id, created_at),
  CONSTRAINT fk_requirement_attachment FOREIGN KEY (requirement_id) REFERENCES requirement(id) ON DELETE CASCADE,
  CONSTRAINT ck_requirement_attachment_status CHECK (parse_status IN ('pending','parsed','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='原始附件与带定位的解析片段（filename + page/paragraph/line）';
