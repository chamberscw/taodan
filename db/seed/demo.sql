-- LoomAI demo seed · optional, uses the fixed local tenant/actor from application.yml.
-- Load after V1/V2 migrations:  mysql -uroot -p control < db/seed/demo.sql
-- All ids use UUID_TO_BIN so the Java/MySQL BINARY(16) representation matches.
SET NAMES utf8mb4;
SET time_zone = '+00:00';
USE control;

INSERT IGNORE INTO project (id, tenant_id, name, description, status, draft_revision, created_by, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        '采购付款申请（演示）', 'Phase-0 walking skeleton demo · FormDef → ChangeSet → apply',
        'active', 0, UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'),
        current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO requirement (id, tenant_id, project_id, source_text, source_attachments, status, created_by, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000012'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        '采购付款需要在线申请与分级审批。先做最小表单与一条可审的标题变更。',
        JSON_ARRAY(), 'draft', UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'),
        current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000010'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'form', 'form.expense.purchase',
        NULL,
        current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000011'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000010'),
        1, '{"apiVersion":"loom.dev/v1","kind":"FormDef","appSpecRef":"appspec.expense@1.2","spec":{"title":"采购付款申请","dataEntity":"entity.expense_claim","layout":{"sections":[{"id":"sec.base","title":"基本信息","fieldIds":["field.expense.amount","field.expense.type"]}]},"fields":[{"id":"field.expense.amount","key":"amount","label":"付款金额","type":"currency","currency":"CNY","required":true,"validators":[{"id":"v.amount.positive","expr":{"op":"gt","left":{"var":"form.amount"},"right":{"lit":"0.00"}},"message":"金额必须大于 0"}]},{"id":"field.expense.type","key":"expenseType","label":"费用类型","type":"select","required":true,"options":[{"value":"goods","label":"货款"},{"value":"service","label":"服务费"}]}],"actions":[{"id":"act.submit","label":"提交申请","kind":"submit"}],"permissionPolicyRefs":["perm.expense.v3"]}}', '6d1a6a9374567e867899bfc97466809c44c22eb64129c49732ec20d6b700b48a', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000011'),
    updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000010');

INSERT IGNORE INTO change_set (id, tenant_id, project_id, base_revision, candidate_digest, origin, status, review_mode, title, intent, created_by, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000020'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        0, '929e1f3621c21f7ee93459a7fe40a62e2c3a047cb76278fe4c9a14389e866762', 'manual', 'in_review', 'explicit', '演示：修改表单标题',
        '把表单标题改为“采购付款申请（修订）”以验证 H2 apply。',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO atomic_group (id, tenant_id, change_set_id, group_no, state, risk_level, reason, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000021'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000020'),
        1, 'pending', 'R2', '演示单操作原子组',
        current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO change_operation (id, tenant_id, change_set_id, atomic_group_id, artifact_id, seq, op, path, value, state, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000022'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000020'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000021'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000010'),
        1, 'replace', '/spec/title', '"采购付款申请（修订）"', 'pending', current_timestamp(6));

INSERT IGNORE INTO validation_run (id, tenant_id, project_id, change_set_id, candidate_digest, status, gates, created_by, created_at, finished_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000023'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000020'),
        '929e1f3621c21f7ee93459a7fe40a62e2c3a047cb76278fe4c9a14389e866762', 'warned', '{"G0":"passed","G1":"passed","G2":"skipped","G3":"skipped","G4":"skipped"}',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'),
        current_timestamp(6), current_timestamp(6));

-- Phase 1: low-code demo artifacts (FormDef already above)
-- rule · rule.threshold
INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000030'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'rule', 'rule.threshold', NULL, current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000031'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000030'),
        1, '{"apiVersion":"loom.dev/v1","appSpecRef":"appspec.expense@1.2","kind":"RuleSet","spec":{"hitPolicy":"unique","inputs":[{"fieldRef":"field.expense.amount","key":"amount","label":"付款金额","type":"currency"}],"name":"费用阈值规则","outputs":[{"key":"requiresGm","label":"需总经理审批","type":"boolean"}],"rows":[{"conditions":[{"input":"amount","op":"gte","value":"50000.00"}],"id":"row.gm.01","outcomes":{"requiresGm":true}},{"conditions":[{"input":"amount","op":"lt","value":"50000.00"}],"id":"row.gm.02","outcomes":{"requiresGm":false}}]}}', '857710ed83629b40b26430bbda402dfde6c3560346024231e1dbc894420f823a', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000031'), updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000030');
-- process · process.expense.purchase
INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000040'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'process', 'process.expense.purchase', NULL, current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000041'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000040'),
        1, '{"apiVersion":"loom.dev/v1","appSpecRef":"appspec.expense@1.2","kind":"ProcessDef","spec":{"flows":[{"from":"start","id":"f1","to":"manager_approval"},{"from":"manager_approval","id":"f2","to":"gm_gateway"},{"condition":{"left":{"var":"form.amount"},"op":"gte","right":{"lit":"50000.00"}},"from":"gm_gateway","id":"f3","to":"gm_approval"},{"from":"gm_gateway","id":"no_gm","to":"end"},{"from":"gm_approval","id":"f5","to":"end"}],"nodes":[{"id":"start","type":"startEvent"},{"assignment":{"kind":"role","roleId":"role.department_manager"},"formRef":"form.expense.purchase","id":"manager_approval","name":"部门经理审批","type":"userTask"},{"defaultFlow":"no_gm","id":"gm_gateway","type":"exclusiveGateway"},{"assignment":{"kind":"role","roleId":"role.general_manager"},"formRef":"form.expense.purchase","id":"gm_approval","name":"总经理审批","type":"userTask"},{"id":"end","type":"endEvent"}],"processKey":"expense.purchase","timers":[{"attachedTo":"manager_approval","duration":"PT24H","id":"sla_manager_24h"}],"variables":[{"key":"requiresGm","type":"boolean"}]}}', 'b2ec93f948f7cb54e47aa0b967d89746fb54bf8b57e4ca00a6b46cf885f24d46', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000041'), updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000040');
-- view · view.expense.list
INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000050'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'view', 'view.expense.list', NULL, current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000051'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000050'),
        1, '{"apiVersion":"loom.dev/v1","appSpecRef":"appspec.expense@1.2","kind":"ViewDef","spec":{"columns":[{"fieldRef":"field.expense.amount","format":"amount","label":"付款金额","sortable":true},{"fieldRef":"field.expense.type","format":"badge","label":"费用类型"}],"dataSource":{"entityId":"entity.expense_claim"},"filters":[{"control":"select","fieldRef":"field.expense.type","id":"filter.type","label":"费用类型"}],"kind":"list","roleBindings":[{"isDefault":true,"roleId":"role.purchase_specialist"}],"sort":[{"direction":"desc","fieldRef":"field.expense.amount"}],"title":"付款申请列表"}}', '5358ab909de01759c1083d9d0c4c5ddb5c4bef9bcfdd63c9b089cf7050acd3f3', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000051'), updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000050');
-- permission · perm.expense.v3
INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000060'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'permission', 'perm.expense.v3', NULL, current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000061'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000060'),
        1, '{"apiVersion":"loom.dev/v1","appSpecRef":"appspec.expense@1.2","kind":"PermissionPolicy","spec":{"grants":[{"actions":["read","create","update","submit"],"fieldRules":[{"access":"read","fieldRef":"field.expense.amount"},{"access":"write","fieldRef":"field.expense.type"}],"id":"grant.claim.read","resource":{"id":"entity.expense_claim","kind":"entity"},"roleId":"role.purchase_specialist","rowFilter":{"left":{"var":"record.submitter"},"op":"eq","right":{"var":"actor.id"}}}],"roles":[{"id":"role.purchase_specialist","name":"采购专员"}]}}', '2d155635a17338bd5c8246d99f922dfe7f6c971118afa05e53374f17a8ebc6ec', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000061'), updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000060');
-- testcase · test.amount.threshold
INSERT IGNORE INTO artifact (id, tenant_id, project_id, kind, artifact_key, current_revision_id, created_at, updated_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000070'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
        'testcase', 'test.amount.threshold', NULL, current_timestamp(6), current_timestamp(6));

INSERT IGNORE INTO artifact_revision (id, tenant_id, artifact_id, revision_no, content, digest, origin, created_by, created_at)
VALUES (UUID_TO_BIN('019b1000-0000-7000-8000-000000000071'),
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
        UUID_TO_BIN('019b1000-0000-7000-8000-000000000070'),
        1, '{"apiVersion":"loom.dev/v1","appSpecRef":"appspec.expense@1.2","kind":"TestCase","spec":{"expect":{"findings":[],"outcomes":{"requiresGm":true},"tasks":[{"assigneeRoleId":"role.department_manager","count":1,"nodeId":"manager_approval"}]},"id":"test.amount.threshold","identity":{"roleIds":["role.purchase_specialist"],"userId":"user.demo.manager"},"input":{"amount":"50000.00","expenseType":"goods"},"kind":"boundary","name":"五万元阈值边界","requirementRefs":["REQ-002"],"steps":[{"action":"submitForm","formRef":"form.expense.purchase"},{"action":"expectTask","nodeId":"manager_approval"}]}}', '75e2fe22d83133440e930cd36f65893349c8bd4a5813ff0c067cebcc6c276347', 'manual',
        UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6));

UPDATE artifact
SET current_revision_id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000071'), updated_at = current_timestamp(6)
WHERE id = UUID_TO_BIN('019b1000-0000-7000-8000-000000000070');

-- FR-07-01 demo platform/project role assignments.
-- demo actor ...0002 is platform_admin (tenant) and app_owner (demo project).
-- Additional personas let the access evaluation API demonstrate default-deny / SoD.
INSERT IGNORE INTO control.platform_role_assignment
  (tenant_id, user_id, role_code, granted_by, granted_at, revoked_at)
VALUES
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), 'platform_admin',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000006'), 'auditor',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL);

INSERT IGNORE INTO control.project_role_assignment
  (tenant_id, project_id, user_id, role_code, granted_by, granted_at, revoked_at)
VALUES
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), 'app_owner',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000003'), 'builder',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000004'), 'business_owner',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000005'), 'release_approver',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000007'), 'runtime_user',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL);

-- Phase-2 runtime personas: role assignment is separate from platform RBAC.
-- 0007 purchase specialist starts the form; 0008 department manager; 0009 general manager.
INSERT IGNORE INTO control.project_role_assignment
  (tenant_id, project_id, user_id, role_code, granted_by, granted_at, revoked_at)
VALUES
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'), UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000008'), 'runtime_user',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'), UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000009'), 'runtime_user',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL);

INSERT IGNORE INTO control.application_role_assignment
  (tenant_id, project_id, user_id, role_id, granted_by, granted_at, revoked_at)
VALUES
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'), UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000007'), 'role.purchase_specialist',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'), UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000008'), 'role.department_manager',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL),
  (UUID_TO_BIN('019b0000-0000-7000-8000-000000000001'), UUID_TO_BIN('019b1000-0000-7000-8000-000000000001'),
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000009'), 'role.general_manager',
   UUID_TO_BIN('019b0000-0000-7000-8000-000000000002'), current_timestamp(6), NULL);
