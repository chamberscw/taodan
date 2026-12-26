-- 一期会签/或签/比例会签：同一 userTask 节点按审批策略生成多条待办并归为一组。
-- 单审批人（approvalMode 缺省或 single）不建组，group_id 为 NULL，行为与之前完全一致。
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

CREATE TABLE runtime_task_group (
  id                 BINARY(16) NOT NULL,
  tenant_id          BINARY(16) NOT NULL,
  project_id         BINARY(16) NOT NULL,
  instance_id        BINARY(16) NOT NULL,
  node_id            VARCHAR(128) NOT NULL,
  mode               VARCHAR(16) NOT NULL,
  required_approvals INT NOT NULL,
  total_tasks        INT NOT NULL,
  approved_count     INT NOT NULL DEFAULT 0,
  rejected_count     INT NOT NULL DEFAULT 0,
  status             VARCHAR(16) NOT NULL DEFAULT 'open',
  created_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at         DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  completed_at       DATETIME(6) NULL,
  PRIMARY KEY (id),
  KEY ix_task_group_instance_node (tenant_id, instance_id, node_id),
  KEY ix_task_group_instance_status (tenant_id, instance_id, status),
  CONSTRAINT fk_task_group_instance FOREIGN KEY (instance_id) REFERENCES process_instance(id),
  CONSTRAINT fk_task_group_project FOREIGN KEY (project_id) REFERENCES project(id),
  CONSTRAINT ck_task_group_mode CHECK (mode IN ('all','any','ratio')),
  CONSTRAINT ck_task_group_status CHECK (status IN ('open','completed','rejected','cancelled'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE runtime_task
  ADD COLUMN group_id BINARY(16) NULL AFTER instance_id,
  ADD KEY ix_runtime_task_group (tenant_id, group_id),
  ADD CONSTRAINT fk_runtime_task_group FOREIGN KEY (group_id) REFERENCES runtime_task_group(id);
