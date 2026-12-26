-- LoomAI · development identity adapter (production is fed by OIDC edge).
-- Only SHA-256 hashes of opaque bearer tokens are stored. Tenant never comes from a client header.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE identity_session (
  id          BINARY(16)  NOT NULL,
  tenant_id   BINARY(16)  NOT NULL,
  user_id     BINARY(16)  NOT NULL,
  token_hash  CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  expires_at  DATETIME(6) NOT NULL,
  revoked_at  DATETIME(6) NULL,
  created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_identity_session_token_hash (token_hash),
  KEY ix_identity_session_user (tenant_id, user_id, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
