-- LoomAI · Phase 3 agent run orchestration fields (agent.agent_run already stores lifecycle + budget)
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

ALTER TABLE agent.agent_run
  ADD COLUMN scope_id   BINARY(16) NULL AFTER budget,
  ADD COLUMN input_json JSON NULL AFTER scope_id,
  ADD COLUMN result_json JSON NULL AFTER input_json;
