-- ============================================================================
-- LoomAI · Low-code metadata projection schema V1.0
-- Document: LMA-LC-011 / 低代码数据结构DDL说明书 V1.0
-- Target: MySQL 8.4 LTS · InnoDB · utf8mb4 / utf8mb4_0900_ai_ci · UTC
--
-- IMPORTANT
--   * Canonical low-code IR remains control.artifact_revision.content (JSON).
--     This schema is a rebuildable query projection, not a second fact source.
--   * No application write API targets these tables; LowcodeProjector writes
--     them from accepted ArtifactRevisions, idempotently and in one transaction.
--   * All tables include tenant_id. Cross-schema references are ID-only, no FK.
--   * Every child table's revision_id references lc_projection.revision_id.
--   * Projection tables use ON DELETE CASCADE so that a revision projection can
--     be rebuilt atomically. Core control.* tables never use ON DELETE CASCADE.
-- ============================================================================

SET NAMES utf8mb4;
SET time_zone = '+00:00';

CREATE SCHEMA IF NOT EXISTS lowcode CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE lowcode;

-- ----------------------------------------------------------------------------
-- 1. Projection root
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_projection — 投影根：每个已接受 revision 一行；状态、源 digest 与 artifact 身份从这里开始。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_projection (
  -- 投影主键；即 control.artifact_revision.id。投影 schema 内不自增、不重编。
  revision_id          BINARY(16)  NOT NULL,
  -- 租户 ID；租户隔离的唯一根字段。
  tenant_id            BINARY(16)  NOT NULL,
  -- 所属项目 ID，来自源 revision。
  project_id           BINARY(16)  NOT NULL,
  -- 源工件逻辑 ID（control.artifact.id），逻辑引用，不建跨 schema 外键。
  artifact_id          BINARY(16)  NOT NULL,
  -- 源工件的稳定 key；表单 / 流程引用时用这个 key 在对应 release 中定位具体 revision。
  artifact_key         VARCHAR(128) NOT NULL,
  -- 源工件的修订号；与 artifact_id 共同唯一确定一个 revision。
  artifact_revision_no INT UNSIGNED NOT NULL,
  -- 工件类型：form / process / rule / view / permission / testcase。
  kind                 VARCHAR(24) NOT NULL,
  -- 源 revision 的内容摘要（64 位小写 hex，不含 sha256: 前缀）；用于确认投影对应哪一份内容。
  digest               CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  -- 投影结构版本；本版 lc-v1。结构升级时按新版本全量重建。
  schema_version       VARCHAR(16) NOT NULL DEFAULT 'lc-v1',
  -- 投影状态：building 构建中 / ready 可读 / failed 失败；读取只接受 ready。
  status               VARCHAR(16) NOT NULL DEFAULT 'ready',
  -- 投影失败的稳定机器码；成功时为 NULL。
  error_code           VARCHAR(64) NULL,
  -- 投影失败的结构化上下文 JSON；不存敏感原文。
  error_detail         JSON NULL,
  -- 本投影成功生成的时间（UTC, DATETIME(6)）。
  built_at             DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (revision_id),
  UNIQUE KEY uq_lc_projection_artifact_revision (artifact_id, artifact_revision_no),
  KEY ix_lc_projection_lookup (tenant_id, project_id, kind, artifact_key),
  CONSTRAINT ck_lc_projection_kind CHECK (kind IN ('form','process','rule','view','permission','testcase')),
  CONSTRAINT ck_lc_projection_status CHECK (status IN ('building','ready','failed'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 2. FormDef projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_form — FormDef 头：标题、数据实体与策略引用。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_form (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id            BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id              BINARY(16) NOT NULL,
  -- 表单标题；可改展示名，不改工件 / 字段 ID。
  title                  VARCHAR(120) NOT NULL,
  -- AppSpec.data.entities[].id 的语义 ID；表单字段对应此实体的字段。
  data_entity_ref        VARCHAR(160) NOT NULL,
  -- 与该表单相关的 PermissionPolicy 语义 ID 数组（JSON）；不是授权本身。
  permission_policy_refs JSON NULL,
  PRIMARY KEY (revision_id),
  KEY ix_lc_form_tenant (tenant_id),
  CONSTRAINT fk_lc_form_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_form_section — 表单章节；field_ids 保留章节字段顺序。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_form_section (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取。时必须按已验证的租户过滤。
  tenant_id   BINARY(16) NOT NULL,
  -- 表单内章节的稳定语义 ID；重命名标题不改 ID。
  section_id  VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal     INT UNSIGNED NOT NULL,
  -- 章节标题。
  title       VARCHAR(120) NOT NULL,
  -- 章节包含的 fieldId 数组（JSON）；数组顺序即页面上的字段顺序。
  field_ids   JSON NOT NULL,
  PRIMARY KEY (revision_id, section_id),
  UNIQUE KEY uq_lc_form_section_ordinal (revision_id, ordinal),
  CONSTRAINT fk_lc_form_section_form FOREIGN KEY (revision_id)
    REFERENCES lc_form(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_form_field — 字段级投影：类型、必填、约束、可见 / 只读 / 必填条件与 provenance。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_form_field (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id     BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id       BINARY(16) NOT NULL,
  -- 字段稳定语义 ID；与 AppSpec 数据实体字段 id 一致；跨工件用此 ID 引用。
  field_id        VARCHAR(160) NOT NULL,
  -- 字段 key（form.<key> 中的 key）；同 revision 唯一；ASCII 区分大小写。
  field_key       VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal         INT UNSIGNED NOT NULL,
  -- 字段显示标签。
  label           VARCHAR(120) NOT NULL,
  -- 字段类型：text / textarea / number / currency / date / select / user / department / attachment。
  field_type      VARCHAR(20) NOT NULL,
  -- 静态必填标记（0/1）；与 required_when 是 OR 关系。
  required        TINYINT(1) NOT NULL DEFAULT 0,
  -- 是否允许多值（0/1）；用于 select / user / department / attachment。
  multiple        TINYINT(1) NOT NULL DEFAULT 0,
  -- 默认值的 JSON；必须符合字段类型与约束。
  default_value   JSON NULL,
  -- 输入框占位提示文本。
  placeholder     VARCHAR(160) NULL,
  -- 字段帮助说明（最多 2000 字符）。
  help_text       VARCHAR(2000) NULL,
  -- 最小值 / 最早日期 / 最小金额；为了兼容日期与金额，统一存字符串。
  min_value       VARCHAR(64) NULL,
  -- 最大值 / 最晚日期 / 最大金额；与 min_value 比较前按字段类型解释。
  max_value       VARCHAR(64) NULL,
  -- 文本最小长度（按 Unicode 码点）；仅 text / textarea 有意义。
  min_length      INT UNSIGNED NULL,
  -- 文本最大长度；仅 text / textarea 有意义。
  max_length      INT UNSIGNED NULL,
  -- 字段文本的正则约束；只允许受限正则语法。
  pattern         VARCHAR(512) NULL,
  -- ISO 4217 币种代码（如 CNY）；仅 currency 字段使用。
  currency        CHAR(3) NULL,
  -- select 字段的选项数组 JSON：{value,label,disabled}；value 唯一。
  options         JSON NULL,
  -- attachment 的文件类型白名单（JSON 数组）；不能是任意通配。
  accept          JSON NULL,
  -- 附件字段允许的文件数量上限。
  max_files       INT UNSIGNED NULL,
  -- 附件字段的单文件 / 总量上限（MB）。
  max_size_mb     INT UNSIGNED NULL,
  -- 可见性 ConditionExpr（JSON）；仅 UI 条件，不是安全边界。
  visible_when    JSON NULL,
  -- 只读 ConditionExpr（JSON）；只读条件不能代替 PermissionPolicy。
  read_only_when  JSON NULL,
  -- 动态必填 ConditionExpr（JSON）；与 required 形成 OR 关系。
  required_when   JSON NULL,
  -- Provenance JSON：需求引用、依据、假设 / 证据、agentRun / changeSet 等。
  provenance      JSON NULL,
  PRIMARY KEY (revision_id, field_id),
  UNIQUE KEY uq_lc_form_field_key (revision_id, field_key),
  UNIQUE KEY uq_lc_form_field_ordinal (revision_id, ordinal),
  KEY ix_lc_form_field_type (tenant_id, field_type),
  CONSTRAINT fk_lc_form_field_form FOREIGN KEY (revision_id)
    REFERENCES lc_form(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_form_field_type CHECK (field_type IN
    ('text','textarea','number','currency','date','select','user','department','attachment'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_form_field_validator — 字段校验器；ruleRef 与 expr 二选一，带可展示的 message。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_form_field_validator (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 所属字段 ID；与 lc_form_field 复合形成父子引用。
  field_id     VARCHAR(160) NOT NULL,
  -- 校验器稳定 ID（同一字段内唯一）。
  validator_id VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 引用 boolean 输出的 RuleSet 语义 ID；与 expr 二选一。
  rule_ref     VARCHAR(160) NULL,
  -- 内联的条件表达式 JSON（必须求值为 boolean）；与 rule_ref 二选一。
  expr         JSON NULL,
  -- 校验失败时展示给用户的说明文本。
  message      TEXT NOT NULL,
  -- 可选的稳定错误码，用于客户端文案映射与埋点。
  code         VARCHAR(64) NULL,
  PRIMARY KEY (revision_id, field_id, validator_id),
  UNIQUE KEY uq_lc_form_validator_ordinal (revision_id, field_id, ordinal),
  KEY ix_lc_form_validator_rule (tenant_id, rule_ref),
  CONSTRAINT fk_lc_form_validator_field FOREIGN KEY (revision_id, field_id)
    REFERENCES lc_form_field(revision_id, field_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_form_validator_source CHECK ((rule_ref IS NOT NULL) <> (expr IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_form_action — 提交 / 保存 / 撤回动作；动作按 kind 唯一。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_form_action (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id   BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id     BINARY(16) NOT NULL,
  -- 动作稳定 ID（例如 act.submit）。
  action_id     VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal       INT UNSIGNED NOT NULL,
  -- 按钮 / 动作的显示文本。
  label         VARCHAR(120) NOT NULL,
  -- 动作类型：submit 提交 / save 保存草稿 / withdraw 撤回。
  action_kind   VARCHAR(16) NOT NULL,
  -- 动作可见性 ConditionExpr（JSON）。
  visible_when  JSON NULL,
  -- 二次确认弹层文案；为空时使用系统默认。
  confirm_text  VARCHAR(200) NULL,
  PRIMARY KEY (revision_id, action_id),
  UNIQUE KEY uq_lc_form_action_ordinal (revision_id, ordinal),
  CONSTRAINT fk_lc_form_action_form FOREIGN KEY (revision_id)
    REFERENCES lc_form(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_form_action_kind CHECK (action_kind IN ('submit','save','withdraw'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 3. ProcessDef projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_process — ProcessDef 头：processKey 与流程变量声明。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_process (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 流程 key；发布时用于 BPMN process key，同一项目唯一；进入发布后不可改。
  process_key  VARCHAR(160) NOT NULL,
  -- ProcessDef.variables[] 的 JSON 快照（流程变量声明）；可为空。
  variables    JSON NULL,
  PRIMARY KEY (revision_id),
  KEY ix_lc_process_tenant (tenant_id),
  CONSTRAINT fk_lc_process_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_process_node — 流程节点：类型、用户任务分配、表单引用与网关默认流。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_process_node (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id          BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id            BINARY(16) NOT NULL,
  -- 节点稳定语义 ID（如 start / manager_approval / gm_gateway）。
  node_id              VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal              INT UNSIGNED NOT NULL,
  -- 节点类型：startEvent / endEvent / userTask / exclusiveGateway。
  node_type            VARCHAR(20) NOT NULL,
  -- 节点显示名；用户任务常填“部门经理审批”等。
  name                 VARCHAR(120) NULL,
  -- userTask 的分配方式：user / role / initiator；非 userTask 为 NULL。
  assignment_kind      VARCHAR(16) NULL,
  -- assignment_kind=user 时的组织用户 ID（BINARY(16)）；其余为空。
  assignment_user_id   BINARY(16) NULL,
  -- assignment_kind=role 时的应用角色语义 ID；与 AppSpec actors 对应。
  assignment_role_id   VARCHAR(160) NULL,
  -- userTask 使用的 FormDef 工件 key；可与 lc_projection.artifact_key 对应。
  form_ref             VARCHAR(160) NULL,
  -- exclusiveGateway 的默认出线 flowId；仅网关节点使用。
  default_flow_id      VARCHAR(160) NULL,
  PRIMARY KEY (revision_id, node_id),
  UNIQUE KEY uq_lc_process_node_ordinal (revision_id, ordinal),
  KEY ix_lc_process_node_type (tenant_id, node_type),
  KEY ix_lc_process_node_form (tenant_id, form_ref),
  KEY ix_lc_process_node_role (tenant_id, assignment_role_id),
  CONSTRAINT fk_lc_process_node_process FOREIGN KEY (revision_id)
    REFERENCES lc_process(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_process_node_type CHECK (node_type IN ('startEvent','endEvent','userTask','exclusiveGateway')),
  CONSTRAINT ck_lc_process_assignment CHECK (assignment_kind IS NULL OR assignment_kind IN ('user','role','initiator'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_process_flow — 顺序流：端点、顺序与 JSON 条件。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_process_flow (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 连线稳定语义 ID（如 f1 / no_gm）。
  flow_id      VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 上游 nodeId；外键到同 revision 的 lc_process_node。
  from_node_id VARCHAR(160) NOT NULL,
  -- 下游 nodeId；外键到同 revision 的 lc_process_node。
  to_node_id   VARCHAR(160) NOT NULL,
  -- 网关条件 ConditionExpr（JSON）；默认出线 / 无条件流为 NULL。
  `condition`    JSON NULL,
  PRIMARY KEY (revision_id, flow_id),
  UNIQUE KEY uq_lc_process_flow_ordinal (revision_id, ordinal),
  KEY ix_lc_process_flow_from (revision_id, from_node_id),
  KEY ix_lc_process_flow_to (revision_id, to_node_id),
  CONSTRAINT fk_lc_process_flow_process FOREIGN KEY (revision_id)
    REFERENCES lc_process(revision_id) ON DELETE CASCADE,
  CONSTRAINT fk_lc_process_flow_from FOREIGN KEY (revision_id, from_node_id)
    REFERENCES lc_process_node(revision_id, node_id) ON DELETE CASCADE,
  CONSTRAINT fk_lc_process_flow_to FOREIGN KEY (revision_id, to_node_id)
    REFERENCES lc_process_node(revision_id, node_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_process_timer — boundary timer：绑定 userTask 的 SLA 与 ISO 8601 时长。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_process_timer (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id        BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id          BINARY(16) NOT NULL,
  -- SLA timer 稳定语义 ID。
  timer_id           VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal            INT UNSIGNED NOT NULL,
  -- 绑定的 userTask nodeId；不是全局定时器。
  attached_to_node_id VARCHAR(160) NOT NULL,
  -- 正 ISO 8601 时长（如 PT24H）；从任务创建时间开始计时；由引擎异步作业触发。
  duration           VARCHAR(32) NOT NULL,
  PRIMARY KEY (revision_id, timer_id),
  UNIQUE KEY uq_lc_process_timer_ordinal (revision_id, ordinal),
  KEY ix_lc_process_timer_node (revision_id, attached_to_node_id),
  CONSTRAINT fk_lc_process_timer_process FOREIGN KEY (revision_id)
    REFERENCES lc_process(revision_id) ON DELETE CASCADE,
  CONSTRAINT fk_lc_process_timer_node FOREIGN KEY (revision_id, attached_to_node_id)
    REFERENCES lc_process_node(revision_id, node_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 4. RuleSet projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_rule_set — RuleSet 头：名称、命中策略与可选 expression。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_rule_set (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 规则集显示名；不用于跨工件引用。
  name         VARCHAR(120) NOT NULL,
  -- 命中策略：unique / first / collect。
  hit_policy   VARCHAR(16) NOT NULL,
  -- 可选 ConditionExpr（JSON）；expression 与 rows 二选一；本版优先 decision table。
  expression   JSON NULL,
  PRIMARY KEY (revision_id),
  KEY ix_lc_rule_set_tenant (tenant_id),
  CONSTRAINT fk_lc_rule_set_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_rule_set_hit_policy CHECK (hit_policy IN ('unique','first','collect'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_rule_input — 规则输入：类型与指向数据实体字段的 fieldRef。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_rule_input (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 规则输入 key；条件单元格 input_key 引用它；同一规则集内唯一。
  input_key    VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 输入展示名。
  label        VARCHAR(120) NOT NULL,
  -- 输入值类型；与 field_ref 对应字段的类型一致（可为 boolean）。
  value_type   VARCHAR(24) NOT NULL,
  -- 取值的 AppSpec 字段语义 ID；通常是 field.expense.amount。
  field_ref    VARCHAR(160) NOT NULL,
  PRIMARY KEY (revision_id, input_key),
  UNIQUE KEY uq_lc_rule_input_ordinal (revision_id, ordinal),
  KEY ix_lc_rule_input_field (tenant_id, field_ref),
  CONSTRAINT fk_lc_rule_input_set FOREIGN KEY (revision_id)
    REFERENCES lc_rule_set(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_rule_input_type CHECK (value_type IN
    ('text','textarea','number','currency','date','select','user','department','attachment','boolean'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_rule_output — 规则输出：类型与稳定 outputKey。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_rule_output (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 规则输出 key；outcomes JSON 的键。
  output_key   VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 输出展示名。
  label        VARCHAR(120) NOT NULL,
  -- 输出值类型：boolean / 标量 / 枚举；row outcomes 必须按此类型。
  value_type   VARCHAR(24) NOT NULL,
  PRIMARY KEY (revision_id, output_key),
  UNIQUE KEY uq_lc_rule_output_ordinal (revision_id, ordinal),
  CONSTRAINT fk_lc_rule_output_set FOREIGN KEY (revision_id)
    REFERENCES lc_rule_set(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_rule_output_type CHECK (value_type IN
    ('text','textarea','number','currency','date','select','user','department','attachment','boolean'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_rule_row — 规则行：顺序、备注与 outcomes JSON。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_rule_row (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 规则行稳定 ID；引用后不可复用或改含义。
  row_id       VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 行的业务说明 / 依据；不参与规则求值。
  note         TEXT NULL,
  -- 输出值对象 JSON：outputKey → 值；每个输出都必须填。
  outcomes     JSON NOT NULL,
  PRIMARY KEY (revision_id, row_id),
  UNIQUE KEY uq_lc_rule_row_ordinal (revision_id, ordinal),
  CONSTRAINT fk_lc_rule_row_set FOREIGN KEY (revision_id)
    REFERENCES lc_rule_set(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_rule_condition — 规则单元格：输入、运算符与字面量；缺省条件表示通配。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_rule_condition (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 所属规则行 ID。
  row_id       VARCHAR(160) NOT NULL,
  -- 被约束的输入 key；来自 lc_rule_input；同一行同一输入至多一条。
  input_key    VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  -- 比较操作：eq / ne / gt / gte / lt / lte / in / isNull / notNull。
  op           VARCHAR(16) NOT NULL,
  -- 条件字面量（JSON）；in 时为数组；isNull / notNull 时为 NULL。
  value        JSON NULL,
  PRIMARY KEY (revision_id, row_id, input_key),
  KEY ix_lc_rule_condition_input (revision_id, input_key),
  CONSTRAINT fk_lc_rule_condition_row FOREIGN KEY (revision_id, row_id)
    REFERENCES lc_rule_row(revision_id, row_id) ON DELETE CASCADE,
  CONSTRAINT fk_lc_rule_condition_input FOREIGN KEY (revision_id, input_key)
    REFERENCES lc_rule_input(revision_id, input_key) ON DELETE CASCADE,
  CONSTRAINT ck_lc_rule_condition_op CHECK (op IN
    ('eq','ne','gt','gte','lt','lte','in','isNull','notNull'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 5. ViewDef projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_view — ViewDef 头：类型、实体、过滤器、排序、行动作、角色绑定。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_view (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id            BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id              BINARY(16) NOT NULL,
  -- 视图标题。
  title                  VARCHAR(120) NOT NULL,
  -- 视图类型：list / detail / workbench。
  view_kind              VARCHAR(16) NOT NULL,
  -- 视图数据源的 AppSpec 数据实体 ID；不是 SQL / URL。
  data_entity_ref        VARCHAR(160) NOT NULL,
  -- 过滤条件定义数组 JSON（ViewFilter[]）；只能引用可读字段。
  filters                 JSON NULL,
  -- 排序定义数组 JSON（ViewSort[]）；fieldRef + direction。
  sorts                   JSON NULL,
  -- 行动作定义数组 JSON；openDetail / edit / startProcess / export。
  row_actions             JSON NULL,
  -- 角色默认绑定数组 JSON；只表示默认视图，不授予权限。
  role_bindings           JSON NULL,
  PRIMARY KEY (revision_id),
  KEY ix_lc_view_entity (tenant_id, data_entity_ref),
  CONSTRAINT fk_lc_view_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_view_kind CHECK (view_kind IN ('list','detail','workbench'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_view_column — 视图列：字段、格式、宽度、可排序与显示脱敏提示。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_view_column (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 显示列的字段语义 ID；必须属于该视图 dataSource 实体。
  field_ref    VARCHAR(160) NOT NULL,
  -- 列显示名；空时使用字段 label。
  label        VARCHAR(120) NULL,
  -- 列宽（像素的整数提示）；只用于显示。
  width        INT UNSIGNED NULL,
  -- 显示格式：text / number / amount / date / datetime / link / badge。
  format       VARCHAR(16) NULL,
  -- 是否允许用户按此列排序（0/1）；仍需后端排序白名单校验。
  sortable     TINYINT(1) NOT NULL DEFAULT 0,
  -- 显示脱敏提示；实际脱敏以 PermissionPolicy.fieldRules.mask 为准。
  mask         VARCHAR(16) NULL,
  PRIMARY KEY (revision_id, ordinal),
  KEY ix_lc_view_column_field (tenant_id, field_ref),
  CONSTRAINT fk_lc_view_column_view FOREIGN KEY (revision_id)
    REFERENCES lc_view(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 6. PermissionPolicy projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_permission_policy — PermissionPolicy：roles 与 grants 以规范化 JSON 保存。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_permission_policy (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 应用角色数组 JSON：{id,name}；必须来自 AppSpec.actors，不能含平台角色。
  roles        JSON NOT NULL,
  -- 授权数组 JSON：{roleId,resource,actions,fieldRules,rowFilter}；权限判断的权威载荷。
  grants       JSON NOT NULL,
  PRIMARY KEY (revision_id),
  KEY ix_lc_permission_tenant (tenant_id),
  CONSTRAINT fk_lc_permission_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ----------------------------------------------------------------------------
-- 7. TestCase projection
-- ----------------------------------------------------------------------------
-- ---------------------------------------------------------------------------
-- lc_test_case — TestCase 头：身份、输入、时钟、需求引用与期望。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_test_case (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id        BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id          BINARY(16) NOT NULL,
  -- 测试案例稳定语义 ID；与 revision 一起唯一。
  test_case_id       VARCHAR(160) NOT NULL,
  -- 测试案例名称。
  name               VARCHAR(160) NOT NULL,
  -- normal 正常 / boundary 边界 / exception 异常 / permission 权限。
  test_kind          VARCHAR(16) NOT NULL,
  -- 执行身份的 JSON：userId + roleIds[]；必须与权限、任务状态一致。
  identity           JSON NOT NULL,
  -- 测试输入 JSON；表单字段 key → 值，按 FormDef 类型约束。
  input              JSON NOT NULL,
  -- 测试注入的 UTC 假时钟；NULL 时用运行时间；为保证可复现应填。
  clock              DATETIME(6) NULL,
  -- 引用的 AppSpec 需求 / 验收 ID 数组（JSON）；P0 至少一个。
  requirement_refs   JSON NOT NULL,
  -- 期望结果 JSON：findings / tasks / processState / outcomes 等。
  expect             JSON NOT NULL,
  PRIMARY KEY (revision_id),
  UNIQUE KEY uq_lc_test_case_semantic (revision_id, test_case_id),
  CONSTRAINT fk_lc_test_case_projection FOREIGN KEY (revision_id)
    REFERENCES lc_projection(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_test_case_kind CHECK (test_kind IN ('normal','boundary','exception','permission'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- ---------------------------------------------------------------------------
-- lc_test_step — 测试步骤：动作、执行者、节点 / 表单引用与时序。
-- ---------------------------------------------------------------------------
CREATE TABLE lc_test_step (
  -- 所属投影的 artifact revision ID；与 lc_projection.revision_id 同值，是回指源内容的键。
  revision_id  BINARY(16) NOT NULL,
  -- 租户 ID；从源 artifact revision 继承；读取时必须按已验证的租户过滤。
  tenant_id    BINARY(16) NOT NULL,
  -- 步骤稳定 ID。
  step_id      VARCHAR(160) NOT NULL,
  -- 对应源 JSON 数组中的顺序，从 1 开始；同一 revision 内唯一。
  ordinal      INT UNSIGNED NOT NULL,
  -- 步骤动作：submitForm / approveTask / advanceTime / expectTask。
  action_kind  VARCHAR(24) NOT NULL,
  -- 本步骤执行者 JSON：userId + roleIds[]；与身份参考一致。
  actor        JSON NULL,
  -- 流程节点 ID；用于 approveTask / expectTask 定位。
  node_id      VARCHAR(160) NULL,
  -- 步骤使用的 FormDef key；submitForm 时有意义。
  form_ref     VARCHAR(160) NULL,
  -- 步骤输入数据 JSON（表单字段、变量等）。
  data         JSON NULL,
  -- advanceTime 的 ISO 8601 时长（如 PT24H）；其他动作为 NULL。
  duration     VARCHAR(32) NULL,
  PRIMARY KEY (revision_id, step_id),
  UNIQUE KEY uq_lc_test_step_ordinal (revision_id, ordinal),
  CONSTRAINT fk_lc_test_step_case FOREIGN KEY (revision_id)
    REFERENCES lc_test_case(revision_id) ON DELETE CASCADE,
  CONSTRAINT ck_lc_test_step_action CHECK (action_kind IN ('submitForm','approveTask','advanceTime','expectTask'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
