-- LoomAI · repair project ownership for projects created before creator auto-ownership (v0.21.0 bug fix)
-- Only backfill when the creator never had an app_owner row for that project; a deliberately revoked row is left alone.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

INSERT INTO project_role_assignment
  (tenant_id, project_id, user_id, role_code, granted_by, granted_at, revoked_at)
SELECT p.tenant_id, p.id, p.created_by, 'app_owner', p.created_by, p.created_at, NULL
FROM project p
WHERE p.created_by IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM project_role_assignment a
    WHERE a.tenant_id = p.tenant_id
      AND a.project_id = p.id
      AND a.user_id = p.created_by
      AND a.role_code = 'app_owner'
  );
