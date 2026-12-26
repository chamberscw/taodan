-- 审批节点分配给应用角色（如 role.approver），但项目内没有任何用户持有该角色时，
-- 生成的 runtime_task 对所有人不可见，任务中心「待办任务」为空。
-- 运行时的修复是在创建任务时回退为「审批人为发起人」；本迁移回填已存在的孤儿待办：
-- 1) 待办通知改投发起人；2) 任务分配改为 initiator + 发起人，使发起人可在待办中看到并办理。
-- 已有持有人的角色任务、非 open 任务保持不变。

UPDATE control.runtime_notification n
JOIN control.runtime_task t ON t.id = n.task_id AND t.tenant_id = n.tenant_id
JOIN control.process_instance i ON i.id = t.instance_id AND i.tenant_id = t.tenant_id
SET n.recipient_user_id = i.initiator_id,
    n.recipient_role_id = NULL
WHERE n.kind = 'task_assigned'
  AND n.recipient_user_id IS NULL
  AND n.recipient_role_id IS NOT NULL
  AND t.status = 'open'
  AND i.initiator_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM control.application_role_assignment a
    WHERE a.tenant_id = t.tenant_id
      AND a.project_id = t.project_id
      AND a.role_id = t.assignee_role_id
      AND a.revoked_at IS NULL);

UPDATE control.runtime_task t
JOIN control.process_instance i ON i.id = t.instance_id AND i.tenant_id = t.tenant_id
SET t.assignee_kind = 'initiator',
    t.assignee_user_id = i.initiator_id,
    t.assignee_role_id = NULL,
    t.updated_at = current_timestamp(6)
WHERE t.status = 'open'
  AND t.assignee_role_id IS NOT NULL
  AND t.assignee_user_id IS NULL
  AND i.initiator_id IS NOT NULL
  AND NOT EXISTS (
    SELECT 1 FROM control.application_role_assignment a
    WHERE a.tenant_id = t.tenant_id
      AND a.project_id = t.project_id
      AND a.role_id = t.assignee_role_id
      AND a.revoked_at IS NULL);
