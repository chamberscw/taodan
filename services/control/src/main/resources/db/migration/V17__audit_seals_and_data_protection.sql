-- LoomAI · Phase 5 audit seals + data-subject requests + consent + append-only audit guard
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

DROP TRIGGER IF EXISTS ops.audit_event_no_update;
DROP TRIGGER IF EXISTS ops.audit_event_no_delete;

CREATE TRIGGER ops.audit_event_no_update BEFORE UPDATE ON ops.audit_event FOR EACH ROW
SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_event is append-only';

CREATE TRIGGER ops.audit_event_no_delete BEFORE DELETE ON ops.audit_event FOR EACH ROW
SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_event is append-only';

CREATE TABLE ops.audit_seal (
  id                 BINARY(16)  NOT NULL,
  tenant_id          BINARY(16)  NOT NULL,
  event_count        INT UNSIGNED NOT NULL,
  root_hash          CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  sealed_at          DATETIME(6) NOT NULL,
  created_by         BINARY(16)  NOT NULL,
  created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY ix_audit_seal_tenant_created (tenant_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE data_subject_request (
  id              BINARY(16)  NOT NULL,
  tenant_id       BINARY(16)  NOT NULL,
  project_id      BINARY(16)  NOT NULL,
  subject_user_id BINARY(16)  NOT NULL,
  kind            VARCHAR(24) NOT NULL,
  status          VARCHAR(16) NOT NULL DEFAULT 'pending',
  reason          VARCHAR(1000) NULL,
  requested_by    BINARY(16)  NOT NULL,
  requested_at    DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  executed_by     BINARY(16)  NULL,
  executed_at     DATETIME(6) NULL,
  result          JSON        NULL,
  PRIMARY KEY (id),
  KEY ix_data_subject_request_project (tenant_id, project_id, requested_at),
  KEY ix_data_subject_request_subject (tenant_id, subject_user_id, requested_at),
  CONSTRAINT fk_data_subject_request_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_data_subject_request_kind CHECK (kind IN ('export','delete','withdraw_consent')),
  CONSTRAINT ck_data_subject_request_status CHECK (status IN ('pending','processing','completed','rejected','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE data_consent (
  tenant_id       BINARY(16)  NOT NULL,
  subject_user_id BINARY(16)  NOT NULL,
  purpose         VARCHAR(64) NOT NULL,
  status          VARCHAR(16) NOT NULL,
  recorded_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  withdrawn_at    DATETIME(6) NULL,
  PRIMARY KEY (tenant_id, subject_user_id, purpose),
  CONSTRAINT ck_data_consent_status CHECK (status IN ('granted','withdrawn'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
