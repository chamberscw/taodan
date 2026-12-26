-- LoomAI · phase-1 governance helpers (idempotency response type + outbox failure detail)
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

ALTER TABLE ops.idempotency_key
  ADD COLUMN response_content_type VARCHAR(128) NULL AFTER response_body;

ALTER TABLE ops.outbox_event
  ADD COLUMN last_error JSON NULL AFTER published_at,
  ADD COLUMN locked_until DATETIME(6) NULL AFTER last_error,
  ADD KEY ix_outbox_locked (status, available_at, locked_until);
