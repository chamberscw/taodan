-- ============================================================================
-- LoomAI · Platform roles & permissions projection
-- Document: LMA-PRD-002 §2.3 / FR-07-01
-- Scope: control schema only; generated application roles stay in AppSpec /
--        PermissionPolicy and never grant platform capabilities.
-- ============================================================================

SET NAMES utf8mb4;
USE control;

CREATE TABLE platform_role_assignment (
  tenant_id   BINARY(16)  NOT NULL,
  user_id     BINARY(16)  NOT NULL,
  role_code   VARCHAR(32) NOT NULL,
  granted_by  BINARY(16)  NOT NULL,
  granted_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  revoked_at  DATETIME(6) NULL,
  PRIMARY KEY (tenant_id, user_id, role_code),
  KEY ix_platform_role_tenant_role (tenant_id, role_code, user_id),
  CONSTRAINT ck_platform_role_code CHECK (role_code IN
    ('platform_admin','app_owner','builder','business_owner','release_approver','runtime_user','auditor'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='租户级平台角色分配；软撤销由 revoked_at 记录';

CREATE TABLE project_role_assignment (
  tenant_id    BINARY(16)  NOT NULL,
  project_id   BINARY(16)  NOT NULL,
  user_id      BINARY(16)  NOT NULL,
  role_code    VARCHAR(32) NOT NULL,
  granted_by   BINARY(16)  NOT NULL,
  granted_at   DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  revoked_at   DATETIME(6) NULL,
  PRIMARY KEY (tenant_id, project_id, user_id, role_code),
  KEY ix_project_role_project_role (tenant_id, project_id, role_code),
  KEY ix_project_role_user (tenant_id, user_id, role_code),
  CONSTRAINT fk_project_role_project FOREIGN KEY (project_id) REFERENCES project(id) ON DELETE CASCADE,
  CONSTRAINT ck_project_role_code CHECK (role_code IN
    ('platform_admin','app_owner','builder','business_owner','release_approver','runtime_user','auditor'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='项目级成员角色分配；项目所有者可在自身授权范围内授予';
