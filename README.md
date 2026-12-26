# LoomAI · 工程代码（Walking Skeleton + Phase 1 低代码运行时）

**版本**：0.21.5 · 第六阶段规模化治理 + 构建者项目数据可见性与创建权限提示修复

本仓库是《灵构AI低代码平台》设计文档包对应的**可编译、可测试、可运行的最小纵切**。第一批边界已经落地：项目 → 需求 → 不可变工件的 ChangeSet → OCC apply → 新 revision → outbox。

**Phase 1 新增**：FormDef / RuleSet / ProcessDef / PermissionPolicy 的设计态运行时——ConditionExpr 求值、决策表、字段可见性与校验、流程图的静态可达性与默认分支校验、角色权限与 rowFilter 模拟。它们读取已接受工件，不修改 revision。

- 后端：Java 21、Spring Boot 3.5、jOOQ 3.20、Flyway、MySQL 8.4
- 控制台：Next.js 16.5 App Router、React 19.2、TypeScript 5.9
- 契约：`contracts/openapi/loom-control.v1.yaml`（只列已实现端点）与 `contracts/schemas/ir/v0.1/`（7 个 IR kind 的 JSON Schema 2020-12）

设计依据：LMA-DETAIL-006 详细设计、LMA-DATA-007 数据结构、LMA-API-008 接口说明、LMA-LC-010 低代码 IR、LMA-LC-011 投影 DDL。文档包位于相邻目录 `../灵构AI低代码平台_设计文档包_V1.0/`。

当前 MVP 产品设计文档：`docs/product-design/README.md`（v0.21.0，DOCX/PDF 主文档 + 功能与权限矩阵 XLSX）。


## 工程底座：一条命令

先决条件：JDK 21、Node.js 22+/npm；一键本地部署还需要 Docker Desktop。首次运行需要网络拉取 Gradle / npm 依赖。

```bash
make verify                    # 等价于 node scripts/verify.mjs
```

`verify` 一次执行六步：控制面 `./gradlew --no-daemon clean build`（85 个测试 + bootJar）→ 控制台 `npm ci` → `npm run typecheck` → `npm run build` → 契约门禁（`contracts` 的 `npm ci` + fixtures / OpenAPI `$ref` / 生成类型 / diff）→ `docker compose config --quiet`（本机没有 Docker Compose 时自动跳过此步，并给出提示）。后端、控制台、契约三条流水线相互独立，脚本会并发执行并用 `[gradle]` / `[console]` / `[contracts]` 前缀区分输出，总耗时取三者最大值而非累加；最后统一打印各流水线耗时汇总。脚本不启动 MySQL，不依赖个人机器上已有构建产物。

可用环境变量：`SKIP_INSTALL=1`（复用 `apps/console/node_modules` 与 `contracts/node_modules`）、`SKIP_DOCKER=1`（跳过 Compose 配置校验）、`GRADLE_CMD`（wrapper 下载受阻时指定本地 Gradle 8.14.3 可执行文件）。

也可单独运行契约门禁：`make contracts-check`（等价 `cd contracts && npm ci && npm run verify`）。

```bash
make help       # 全部命令
make up         # 构建并后台启动 MySQL + control + console，等待健康检查
make demo       # make up 后导入 demo seed（真正的“一条命令本地演示”）
make logs       # 跟踪 control / console 日志
make down       # 停止，保留 MySQL 数据卷
make reset      # 停止并清空 MySQL 数据卷
```

`docker-compose.yml` 可配置 `LOOM_MYSQL_IMAGE`（默认 `mysql:8.4`）以及 `LOOM_MYSQL_PORT` / `LOOM_CONTROL_PORT` / `LOOM_CONSOLE_PORT`；示例见 `.env.example`。`control` 与 `console` 均有健康检查，`console` 会等待 `control` 就绪。

> Gradle 8.14.3 不兼容过新的 JDK。若 `make verify` 只输出一行类似 `27.0.1.1` 的 “What went wrong”，请把 `JAVA_HOME` 指向 JDK 21（或本机不超过 Gradle 支持范围的 JDK）后重试，例如 `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`。


## 快速运行（Docker Compose）

```bash
cp .env.example .env
docker compose up --build
# 或者：make demo / make up
# control  : http://localhost:8080/v1/health
# console  : http://localhost:3000
```

MySQL 第一次启动时，`db/init/01-grants.sql` 仅为本地演示授予 `loom` 用户跨 schema 权限；生产必须改为按 schema 的最小权限账号。

导入演示数据（可选，但推荐；不导入也能创建项目与需求）：

```bash
docker compose exec -T mysql mysql -uroot -proot control < db/seed/demo.sql
```

演示数据包括：一个项目、1 个 `FormDef`、1 个 `RuleSet`、1 个 `ProcessDef`、1 个 `ViewDef`、1 个 `PermissionPolicy`、1 个 `TestCase`、一个 `in_review` 的 ChangeSet，以及一条 `warned` 的 structural validation。打开：

- 项目：`http://localhost:3000/projects/019b1000-0000-7000-8000-000000000001`
- 候选：`http://localhost:3000/change-sets/019b1000-0000-7000-8000-000000000020`
- 低代码工作台：`http://localhost:3000/projects/019b1000-0000-7000-8000-000000000001/studio`

在候选页点击 **运行 validate → H2 接受并 apply**，应得到 `revision: 1` 并生成新 `artifact_revision`。

> 演示 seed 使用 `application.yml` 的 demo tenant / actor 固定 UUID。请求身份由 `IdentityContextFilter` 绑定到请求级 `WorkspaceContext`：可用开发会话，也可用本机 OIDC JWT（RS256/384/512 + JWKS）。租户只来自已验证 token/会话，不接受客户端 tenant 头。

## 本地开发

### 1. 只启动 MySQL

```bash
docker compose up -d mysql
```

### 2. 后端

```bash
cd services/control
./gradlew bootRun
# 或先 ./gradlew test
```

默认连接：`jdbc:mysql://localhost:3306/control`、用户 `loom`、密码 `loom`，可通过 `LOOM_DB_URL` / `LOOM_DB_USER` / `LOOM_DB_PASSWORD` 覆盖。Flyway 会顺序执行：

- `V1__core_schema.sql`：LMA-DB-009 的 22 张核心表（control / agent / assist / ops）
- `V2__lowcode_projection.sql`：LMA-LC-011 的 `lowcode` 20 张投影表
- `V3__platform_access_control.sql`：平台/项目角色分配（FR-07-01）
- `V4__requirement_intake_appspec.sql`：需求澄清元数据与附件证据（FR-01）
- `V5__generation_plans.sql`：生成计划与依赖任务（FR-02）
- `V6__platform_baseline.sql`：Agent 作用域、租户模型网关策略、评测运行台账
- `V7__test_simulation_runs.sql`：TestCase 确定性模拟运行台账（testCaseDigest / irDigest / clock / dry-run）
- `V8__element_locks.sql`：字段/节点/规则行/整个工件的元素锁
- `V9__local_suggestions.sql`：对话式局部修改建议（proposal-only，可过期）
- `V10__release_preflight_and_instances.sql`：发布 preflight、process_instance、instance_migration
- `V11__evaluation_sets.sql`：版本化评测集与回归运行台账
- `V12__identity_sessions.sql`：开发身份会话（仅保存 bearer token 的 SHA-256 哈希）
- `V13__phase1_governance.sql`：幂等响应的 content-type、outbox 的 last_error/locked_until
- `V14__process_runtime.sql`：application_role_assignment、runtime_task、runtime_task_action、runtime_timer、runtime_notification、process_instance.initiator_id
- `V15__agent_run_fields.sql`：agent_run.scope_id / input_json / result_json
- `V16__release_approval.sql`：H3 发布审批记录（notes/impact 快照、独立决定、一次性消费）
- `V17__audit_seals_and_data_protection.sql`：审计封存、数据主体请求、同意与 audit append-only trigger
- `V18__project_memory_ai_budget.sql`：项目记忆、AI 项目预算策略、AI 消费台账
- `V19__backfill_project_creator_owner.sql`：回填历史项目创建者 app_owner 角色（修复新建项目详情 403）
- `V21__fallback_unassigned_role_tasks_to_initiator.sql`：回填分配给无人持有应用角色的 open 待办为发起人办理（修复发起新任务后待办任务无数据）
- `V22__process_instance_definition_snapshot.sql`：`process_instance.definition_snapshot_json`（发起时锁定流程/表单/规则定义快照）
- `V23__task_groups_for_countersign.sql`：`runtime_task_group`（会签/或签/比例会签分组）与 `runtime_task.group_id`

> V13 起 `LowcodeProjector` 已实现：ChangeSet apply 的 outbox 事件由 worker 消费，将 accepted revision 构建进 `lowcode.*` 20 张表；`POST /v1/projects/{id}/projections/rebuild` 可重建当前 revision。权威数据源仍是 `control.artifact_revision.content`。

### 3. 前端

```bash
cd apps/console
npm ci
npm run dev
```

浏览器只访问同源 `/api/*`，由 `next.config.ts` 的 rewrite 转到 `LOOM_CONTROL_URL` 的 `/v1/*`。服务端组件直接读取 `LOOM_CONTROL_URL`，并显式 `cache: "no-store"`。

### 4. 验证命令

```bash
make verify
# 等价于
node scripts/verify.mjs
```

也可以只跑后端 `make backend-test`、前端 `make frontend-build` 或契约门禁 `make contracts-check`。

**工程底座验证**：根目录 `make verify` 已通过（`node scripts/verify.mjs`；Node 22.12、JDK 24 兼容运行、Gradle 8.14.3）。它一次完成 `gradle clean build`（129 tests）、控制台 `npm ci` / TypeScript / Next build、契约门禁与 `docker compose config --quiet`。

本次生成时已验证：后端 `clean build` 通过（JUnit：93 个测试，0 失败），前端 `next build` 通过（Next 16.5.3）。用本机缓存镜像 `mysql:latest`（MySQL 9.1，目标版本仍是 8.4）启动真实 DB 容器：Flyway V1–V20 迁移成功，seed 后通过 API 跑通 ChangeSet 的 create → validate → H2 apply（含 OCC 409 重放、outbox/audit）、FormDef / RuleSet / ProcessDef / PermissionPolicy 的运行时端点、平台角色分配 / evaluate 端点、需求识别 / 澄清 / AppSpec / 附件端点、生成计划 / run / coverage 端点，以及语义 diff、Engine Adapter validate/compile/simulate、Agent scope、模型网关预览、30 条评测 baseline、手工参考应用导入、release dev→staging→prod 与 rollback；项目硬删除（`DELETE /v1/projects/{id}` 级联清理 42 张项目关联表并保留审计、删除附件原文件、非所有者 403）；`/projects/{id}/studio`、`/projects/{id}/access`、`/requirements/{id}`、`/generation-plans/{id}`、`/designer/forms/{artifactId}` 与 `/designer/processes/{artifactId}` 也已 server-render。详情见 `docs/verification.md`。

## 目录

```text
loomai/
  README.md
  CONTRIBUTING.md
  Makefile
  scripts/verify.mjs # 根目录一键验证入口
  .github/workflows/ci.yml
  docker-compose.yml
  db/
    init/01-grants.sql
    seed/demo.sql
  contracts/
    schemas/ir/v0.1/loom-ir.schema.json # IR v0.1：7 kind + shared $defs
    schemas/ir/v0.1/*.schema.json      # 按 kind 的 JSON Schema wrappers
    fixtures/v0.1/*.json               # 7 个有效 IR 样例
    openapi/loom-control.v1.yaml       # 已实现 API + IRDocument 信封
    contract-lock.json                 # 已接受结构快照
    scripts/                            # verify / generate / diff
  services/control/
    src/main/java/com/loomai/control/
      common/        # IDs, canonical JSON, JSON Patch, Problem Details
      project/       # GET/POST /v1/projects
      requirement/   # project requirements
      artifact/      # current / historical artifact revisions
      change/        # ChangeSet create / validate / apply
      lowcode/       # ConditionExpr, Form/Rule/Process/Permission runtime
      access/        # platform roles, assignments, effective permissions, SoD
      appspec/       # AppSpec draft factory, repository, H1 confirm lifecycle
      generation/    # FR-02 deterministic generators, plan runner, coverage
    src/main/resources/
      application.yml
      db/migration/V1__core_schema.sql
      db/migration/V2__lowcode_projection.sql
      db/migration/V3__platform_access_control.sql
      db/migration/V4__requirement_intake_appspec.sql
      db/migration/V5__generation_plans.sql
    src/test/java/... # JsonPatch / canonical JSON / low-code / access evaluators
  apps/console/
    .dockerignore
    app/             # App Router pages (RSC), /requirements/[id], /projects/[id]/studio
    components/      # client islands: project forms / ChangeSet actions / low-code trials
    lib/             # types, server read helper
  services/*/README.md # remaining service boundaries (not implemented in this slice)
```

## 已实现端点（与 `contracts/openapi/loom-control.v1.yaml` 一致）

| 方法 | 路径 | 状态 |
|---|---|---|
| GET | `/v1/health` | UP |
| GET, POST | `/v1/projects` | 列表；创建（201） |
| GET, DELETE | `/v1/projects/{projectId}` | 含 `draftRevision`；DELETE 永久删除项目并级联清理（需 `project.delete`，204） |
| GET, POST | `/v1/projects/{projectId}/requirements` | 列表；提交原文（201） |
| GET | `/v1/requirements/{requirementId}` | 需求详情 |
| GET | `/v1/projects/{projectId}/artifacts` | 工件摘要 |
| GET | `/v1/artifacts/{artifactId}` | 当前 revision，含 content |
| GET | `/v1/artifacts/{artifactId}/revisions/{revisionNo}` | 历史修订 |
| GET, POST | `/v1/projects/{projectId}/change-sets` | 列表；创建 manual 候选（202） |
| GET | `/v1/change-sets/{changeSetId}` | 原子组 / 操作 / 最新 validation |
| POST | `/v1/change-sets/{changeSetId}/validate` | 结构 preview（202） |
| POST | `/v1/change-sets/{changeSetId}/reject` | 拒绝 / 放弃 open 或 in_review 候选变更（不修改工件，记录审计） |
| POST | `/v1/change-sets/{changeSetId}/apply` | OCC + 单事务 apply |
| GET | `/v1/access/catalog` | 7 个平台角色、作用域与动作目录 |
| GET | `/v1/access/me` | 当前 demo actor 的有效角色与动作（可按 projectId） |
| GET, POST, DELETE | `/v1/access/assignments` | 租户/项目角色分配（服务端授权） |
| POST | `/v1/access/evaluate` | 设计态权限决策 + SoD（需 role.assign） |
| GET, POST | `/v1/requirements/{requirementId}/analysis` | 识别摘要；POST 重跑并生成下一批澄清（每次 ≤3） |
| GET | `/v1/requirements/{requirementId}/clarifications` | 澄清问题列表（按影响降序） |
| POST | `/v1/clarifications/{clarificationId}/respond` | answer / assume / not_blocking |
| GET, POST | `/v1/requirements/{requirementId}/app-specs` | AppSpec 版本列表；生成新草稿（201） |
| GET, PUT | `/v1/app-specs/{appSpecId}` | 读取；编辑 draft（不可改 confirmed） |
| POST | `/v1/app-specs/{appSpecId}/confirm` | H1 确认；阻断项/未回答澄清未清时 409 |
| GET, POST | `/v1/requirements/{requirementId}/attachments` | 附件列表；multipart 上传并解析 |
| GET | `/v1/attachments/{attachmentId}` | 解析状态 / 带定位片段 |
| POST | `/v1/attachments/{attachmentId}/reparse` | 重试解析（原文件仍保留） |
| GET | `/v1/attachments/{attachmentId}/content` | 下载原始附件 |
| POST, GET | `/v1/app-specs/{appSpecId}/generation-plans` | 创建依赖排序生成计划；按 AppSpec 列出 |
| GET | `/v1/projects/{projectId}/generation-plans` | 项目生成计划列表 |
| GET | `/v1/generation-plans/{planId}` | 计划详情、任务状态、依赖与产物引用 |
| POST | `/v1/generation-plans/{planId}/run` | 运行待执行任务；幂等复用同 digest 工件 |
| POST | `/v1/generation-plans/{planId}/cancel` | 取消计划并保留已完成工件 |
| GET | `/v1/generation-plans/{planId}/coverage` | 需求—工件—provenance 覆盖视图 |
| POST | `/v1/lowcode/forms/{artifactId}/evaluate` | FormDef 字段状态 / 类型 / validators 试运行 |
| POST | `/v1/lowcode/forms/validate` | 设计态 G0/G1 表单结构校验（设计器保存前） |
| POST | `/v1/lowcode/rules/{artifactId}/evaluate` | RuleSet decision table（unique / first / collect） |
| POST | `/v1/lowcode/processes/{artifactId}/validate` | ProcessDef G0/G1 图校验 |
| POST | `/v1/lowcode/processes/validate?projectId=` | 流程设计器候选 G0–G2 校验 + condition 变量来源 |
| POST | `/v1/lowcode/permissions/{artifactId}/check` | PermissionPolicy 角色 / rowFilter / 字段访问模拟 |

列表接口目前返回 `{items, nextCursor:null}`，尚未实现真正的 cursor 分页。

**项目删除**：`DELETE /v1/projects/{projectId}` 需要 `project.delete`（仅 `app_owner`，租户级或项目级；平台管理员默认不能删除项目）。服务端在单事务内按外键顺序清理需求/AppSpec/附件、工件与修订、ChangeSet/校验、发布/部署/预检/审批、运行时实例/任务/通知/定时器、生成计划、评测集、Agent/助手数据、记忆/预算/数据主体请求、角色分配与 lowcode 投影，并先解除 `project.active_release_id`、`artifact.current_revision_id`、`release.supersedes_release_id` 的循环引用；`ops.audit_event` 为 append-only 保留，并追加 `project.deleted` 审计（含项目名、draftRevision、清理附件数）。附件原文件 best-effort 删除。控制台在项目详情页（持有 `project.delete` 时）与首页项目列表提供两步确认删除（输入项目名后才可确认）。

### apply 的语义（实现核心）

`ChangeSetService.apply()`：

1. `If-Match: "rev-<n>"` 必须是当前 `project.draft_revision`；缺失 428，版本不符 409 `VERSION_CONFLICT`。
2. `SELECT ... FOR UPDATE` 锁 project 行，再比较 OCC；请求体的 `baseRevision` 必须与 If-Match 一致。
3. 必须有最新 `validation_run` 且状态 `warned`/`passed`、digest 匹配——本 slice 的 validate 只算结构性 preview，因此状态是 `warned`。
4. 每个原子组都必须有 accepted / rejected 决定；操作 `add` / `replace` / `remove` 用 JSON Pointer 应用。
5. 接受的组：追加 `artifact_revision`（`origin=manual`, `source_change_set_id` 关联），用 `WHERE current_revision_id=旧` 切指针；项目 `draft_revision+1`；`change_set.status=applied`；写 `ops.outbox_event` 与 `ops.audit_event` 同事务。
6. 任一步失败整事务回滚；全组拒绝则不增加 draft revision，ChangeSet 置 `rejected`。

示例（seed 后的 candidate）：

```bash
curl -s -X POST http://localhost:8080/v1/change-sets/019b1000-0000-7000-8000-000000000020/validate

curl -i -X POST http://localhost:8080/v1/change-sets/019b1000-0000-7000-8000-000000000020/apply \
  -H 'Content-Type: application/json' \
  -H 'If-Match: "rev-0"' \
  -d '{"baseRevision":0,"groupDecisions":[{"groupId":"019b1000-0000-7000-8000-000000000021","decision":"accepted"}]}'
```


## 低代码运行时（Phase 1）

新增的 `lowcode/` 包是纯快照求值器，不调用模型、网络或数据库外的服务。**运行前请先执行上面的 demo seed**。

| 能力 | 代码 | 说明 |
|---|---|---|
| ConditionExpr | `lowcode/ConditionEvaluator.java` | `eq/ne/gt/gte/lt/lte/in/isNull/notNull/and/or/not`，变量 `form.*` / `process.*` / `actor.*`；未知变量是错误而不是 null；`and/or` 可短路 |
| RuleSet | `lowcode/RuleSetEvaluator.java` | `unique` 冲突返回 `conflict=true`，`first` 按行序，`collect` 返回全部 outcomes；通配 condition 表示不约束该 input |
| FormDef | `lowcode/FormRuntimeService.java` | `visibleWhen` / `readOnlyWhen` / `requiredWhen`、必填、type/size/range/option 校验、`expr` 与 `ruleRef` validator；返回逐字段状态 |
| ProcessDef | `lowcode/ProcessGraphValidator.java` | 四种节点类型、唯一 start、可达性、每个节点可到 end、gateway 默认分支、分支 condition 存在、timer 绑定 userTask + 正 ISO 8601；userTask.formRef 存在性在 controller 里补充检查 |
| PermissionPolicy | `lowcode/PermissionEvaluator.java` | 角色 + resource + action 的 grant 匹配，rowFilter 作为 ConditionExpr，字段规则合并时显式 `none` 优先 |
| 工作台 UI | `apps/console/app/projects/[projectId]/studio/` | 表单试运行、规则试运行、图校验、权限模拟；「我的申请视图设计器」「我的待办视图设计器」「我的已办视图设计器」三张专属卡片（含已办首次一键初始化及其他视图工件链接）；按 kind 计数并显示 artifact JSON |

四个运行时端点只读“当前已接受 revision”，是设计态预览。请求里的 `roleIds` / `actor` 是模拟输入，**不代表生产身份**。

### 演示工件 ID（seed）

| kind | artifactKey | artifact ID | rev ID |
|---|---|---|---|
| form | `form.expense.purchase` | `019b1000-0000-7000-8000-000000000010` | `...0011` |
| rule | `rule.threshold` | `019b1000-0000-7000-8000-000000000030` | `...0031` |
| process | `process.expense.purchase` | `019b1000-0000-7000-8000-000000000040` | `...0041` |
| view | `view.expense.list` | `019b1000-0000-7000-8000-000000000050` | `...0051` |
| permission | `perm.expense.v3` | `019b1000-0000-7000-8000-000000000060` | `...0061` |
| testcase | `test.amount.threshold` | `019b1000-0000-7000-8000-000000000070` | `...0071` |

示例：

```bash
curl -s -X POST http://localhost:8080/v1/lowcode/forms/019b1000-0000-7000-8000-000000000010/evaluate \
  -H 'Content-Type: application/json' \
  -d '{"values":{"amount":"48000.00","expenseType":"goods"}}'
# => {"valid":true,...}

curl -s -X POST http://localhost:8080/v1/lowcode/rules/019b1000-0000-7000-8000-000000000030/evaluate \
  -H 'Content-Type: application/json' -d '{"inputs":{"amount":"50000.00"}}'
# => matchedRowIds ["row.gm.01"], outcomes [{"requiresGm":true}]

curl -s -X POST http://localhost:8080/v1/lowcode/processes/019b1000-0000-7000-8000-000000000040/validate
# => {"valid":true,"findings":[]}
```

`ViewDef` 已有运行态渲染入口：任务中心以「待办任务」「我的申请」两个 tab 展示，分别按已接受的「待我审批」（workbench）与「我的申请」（list）视图工件（列/筛选/排序/行操作/角色绑定）投影当前身份的待办任务与流程实例，见下文「任务中心『我的申请』按视图渲染」与「任务中心改为 Tab 形式且待办任务由视图设计器驱动」；`TestCase` 已有确定性仿真执行器。




## 需求接入与 AppSpec（FR-01）

这是后续生成的唯一入口。实现位于 `requirement/`（接入、分析、澄清、附件）与 `appspec/`（AppSpec 生命周期）。

- **需求提交**：`10–2000` 字符，去除首尾空白；纯标点 / 空白会被拒绝（`REQUIREMENT_MEANINGLESS`）；原文不可变。
- **识别摘要**：创建需求时同步生成（不使用模型，是可复现的启发式基线）：目标、角色、表单、流程、规则、待确认问题；`POST /v1/requirements/{id}/analysis` 可再次生成。表单名与字段从提示词本身识别：`做一个供应商信息管理，包含供应商编号、供应商名称和联系电话` 会得到 `供应商信息表`（实体 `entity.supplier`、工件键 `form.supplier`）与对应字段（`supplierCode` / `supplierName` / `contactPhone`），支持 `包含/包括/字段：…/…两个字段/标题：编号、名称` 等写法，并映射为 `text/number/currency/date/textarea/user/department/attachment` 类型与稳定 key；未列举字段时回退到领域预设（请假）或 `申请说明/金额` 脚手架。
- **交互式澄清**：首轮最多 3 个问题，按上线影响分 90/80/70… 降序；问题与选项按需求内容生成：主数据类（供应商/商品/设备…）问是否需审批、编号是否自动生成、哪些字段必填；请假类问审批路径、是否区分半天/小时、是否需证明附件；采购/付款/报销类问审批角色、金额阈值与发票附件，且提示词已写明的答案（如已指定审批角色或阈值）不再重复提问，改为问驳回处理/阈值边界；纯泛化需求回退到采集字段、审批与可见范围三问。问题带 options（含“不确定，按假设处理”）与原因，已回答的代码不会重复；回答会进入 AppSpec（专用 code 驱动流程/规则/附件，其余 code 作为 decisions 记入 assumptions）。
- **AppSpec 草稿**：`POST /v1/requirements/{id}/app-specs` 将需求 + 澄清答案 + 附件上下文生成为 `AppSpec` DocumentBody，包含 outcome、scope（包含项按领域与字段生成，如“供应商信息登记与维护（供应商编号、供应商名称…）”；不包含项按领域生成，仅采购/付款/报销出现“ERP 自动付款或外部写回”，并保留提示词中明确写出的“不包含 …”）、actors、data（实体 id/名称与字段来自提示词识别）、process、rules、views、permissions（fieldRefs 跟随实际字段）、integrations、acceptance、assumptions（含 `question`/`code`）、openIssues、clarifications（全部澄清问答轨迹：id/code/question/impactScore/status/options/answer/assumption/blocking）、与稳定 `requirementRef`。
- **编辑与确认**：draft 可由 `PUT /v1/app-specs/{id}` 整体编辑并重算 digest；`POST .../confirm` 要求所有阻断澄清已关闭且 `openIssues` 为空，否则 409。确认后写入 `confirmedBy/confirmedAt`，旧 confirmed 版本被 `supersededByVersionNo` 指向新版本，需求 `current_spec_version` 更新；confirmed 不可编辑，必须生成新版本再走 H1。
- **附件**：multipart 上传 PDF / DOCX / TXT（≤20 MB）。PDF 按页、DOCX 按段落、TXT 按行生成带定位片段；解析失败仍保留原文件并写 `parseError`，可 reparse。远端/生产应改为对象存储。
- **控制台**：`/requirements/{requirementId}` 展示识别摘要、澄清收件箱、结构化 AppSpec 编辑 / 确认、附件解析片段和原始文件下载；需求规格书面板除目标、范围、角色、验收标准、未决问题、假设外，还渲染“澄清问答”列表（问题 + 状态 + 回答/假设；旧草稿回退到当前分析中的澄清问题）。

边界：识别摘要是确定性启发式，不是模型网关产物；租户模板选择、OCR/扫描 PDF、语义级 H1 评审与对象存储尚未实现。附件暂存于 `LOOM_STORAGE_ROOT`（默认 `./data/uploads`），单节点本地目录。



## 方案规划与生成（FR-02）

`generation/` 包把已确认 AppSpec 转成有依赖的执行计划与确定性工件。输入只接受 **confirmed** AppSpec；草稿返回 `APPSPEC_NOT_CONFIRMED`。

- **依赖任务 DAG**（`ArtifactSynthesizer.TASKS`）：`permission`、`rule`（无前置）→ `form`（依赖 permission+rule）→ `process`（依赖 form+rule）→ `view_my` / `view_todo`（依赖 form+permission）。顺序与依赖写入 `control.generation_plan` / `control.generation_task`（Flyway V5）。
- **计划**：`POST /v1/app-specs/{id}/generation-plans` 立即创建 queued 计划；每个任务带 taskNo、dependsOn、inputRefs、expectedArtifactKey 和状态（pending/running/complete/failed/blocked/cancelled）。`POST .../run` 只执行依赖已满足的 pending 任务；`POST .../cancel` 取消待运行任务并保留已完成工件。
- **确定性生成**（无模型调用）：`ArtifactSynthesizer` 生成
  - `PermissionPolicy`：AppSpec.actors → roles，AppSpec.permissions → grants / fieldRules / rowFilter；绝不生成平台角色。
  - `RuleSet`：金额阈值决策表（unique；gte/lt 两行），边界值来自 AppSpec.rules 的文本。
  - `FormDef`：字段、必填、币种、金额校验器、permissionPolicyRefs 与布局章节。
  - `ProcessDef`：部门经理节点；存在总经理与金额字段时生成互斥网关、金额阈值条件、默认分支与 PT24H timer。可被现有 G0/G1 ProcessGraphValidator 接受。
  - 两个 `ViewDef`：`我的申请`（list）与 `待我审批`（workbench），列/筛选/排序/角色绑定。
- **Provenance**：DocumentBody 顶层和字段、流程节点、规则行、视图列、权限 grant 均带 `provenance`（requirementRefs、basis、assumptionRefs/sourceAppSpec）。初始生成 `origin=agent`。
- **覆盖**：`GET /v1/generation-plans/{id}/coverage` 遍历已生成工件的 provenance.requirementRefs，按 AppSpec.acceptance.requirementRef 汇总为 `covered` / `assumption_only` / `uncovered`，并给出 artifactKey、JSON pointer 与 basis 证据。
- **控制台**：`/generation-plans/{planId}` 展示依赖任务、运行按钮、覆盖与证据；需求详情确认 AppSpec 后出现“生成计划与工件 →”。

**当前边界**：生成工件作为初始 artifact revision 1 直接写入（`origin=agent`），尚未包装为 ChangeSet，也没有经过 H2 审核；数据实体仍保存在 AppSpec，不作为单独工件。v0.18.0 已补 TestCase 自动生成与 P0 覆盖自动修复（见第三阶段），但两轮通用自动修复和完整发布资格报告仍未做。



## 表单设计器（FR-03-01）

入口：`/designer/forms/{artifactId}`（Studio 的表单区也有“打开表单设计器 →”）。

- **画布**：章节编辑；字段新增、删除、复制、↑↓ 排序、跨章节移动；新增/删除章节。字段 ID 稳定不可改。
- **属性面板**：key、label、9 种字段类型、required/multiple、placeholder/helpText、min/max、minLength/maxLength、pattern、select options。
- **校验与条件**：`validators` JSON 数组、`visibleWhen` / `readOnlyWhen` / `requiredWhen` ConditionExpr JSON 均可编辑；支持字段级校验与条件。
- **实时预览**：按当前字段值本地计算 ConditionExpr 子集，实时显示可见 / 必填 / 只读状态；预览非服务端授权。
- **服务端校验**：提交前调用 `POST /v1/lowcode/forms/validate`（G0/G1）：字段 id/key 唯一、类型合法、select 选项有效、布局覆盖所有字段且恰好一次、action kind 合法等。
- **候选保存**：校验通过后，设计器调用 `POST /v1/projects/{id}/change-sets`，以 baseRevision 和单个 `replace /spec` 操作创建 ChangeSet，再调用 validate，跳转到 `/change-sets/{id}` 做 H2 审查；**不直接覆盖 artifact**。应用成功后由既有 apply 事务写入新 revision 与 outbox/audit。

更新：现已共用局部撤销/重做、500ms 本地草稿自动保存（刷新恢复）、元素锁（`LockPanel`）与版本历史入口；排序仍通过 ↑↓ 按钮（未做拖拽重排），高级条件/校验仍为 JSON 文本框。自动保存仅本地浏览器，不是多人协同或服务端草稿。



## 流程设计器（FR-03-02）

入口：`/designer/processes/{artifactId}`（Studio 的 ProcessDef 区有“打开流程设计器 →”）。

- **画布与连线**：节点可拖拽调整位置（坐标持久化在 `spec.layout.positions`）；连线统一通过**按住节点四周端口拖到目标节点松开**建立（不提供单独的「连线模式」按钮或点选连线模式，单击未拖动端口仅提示操作方式），拖到合法目标高亮绿框并实时预览折线。连线渲染为端口到端口的正交折线，仅保留终点箭头（中段方向小三角已按要求去掉），`condition` 流向为虚线；**画布不渲染文字流向标签徽标**（无「流向标签」开关），选中连线时直接在折线上方显示独立的红色 × 删除按钮（也可在右侧连线属性面板点「删除连线」或按 Delete，删除支持撤销并清理网关 `defaultFlow`；按需求已去掉列表视图连线行的「删除」按钮与画布工具栏的「删除选中连线」入口）。连线命中区为 18px 透明描边并设置 `vector-effect: non-scaling-stroke`（低缩放下仍易点击），悬停时连线高亮加粗，点击空白画布取消选中。
- **节点坐标持久化保存（2026-12-26）**：
  - IR Schema `ProcessDef.spec` 新增可选 `layout`（`direction?: "LR" | "TB"`、`positions?: Record<string, {x, y}>`，`additionalProperties: false` 校验数值与有限坐标），已执行 contracts `generate` + `diff`（仅 `IR definition ProcessDef` 预期变更）+ `accept` 更新 `contract-lock.json`，OpenAPI 仍为 **167 operations**。
  - 坐标写进设计器 `doc.spec.layout.positions`：拖动过程只改本地 `positions` state（避免拖动中刷校验请求），松手（`endDrag`）或自动布局/新增节点时一次性通过 `edit` 提交到 `doc.spec.layout`——因此进入 `useDesignerHistory` 撤销/重做历史与 **500ms 本地草稿自动保存**（刷新浏览器立即恢复未提交坐标），同时由 `[doc]` 同步 effect 把 undo/redo/本地草稿恢复的坐标同步回 `positions` 视图。删除节点同步删除对应坐标键；坐标超出画布边界时由 `resolveSavedPositions` 收敛到 `[0, 900-166] × [0, 540-56]`，无坐标的节点回退流向分层位置。
  - 正式持久化到服务端工件版本走平台统一的 **ChangeSet H2 审核**：「提交候选变更」时用当前最新坐标构造 `spec.layout` 一并 `replace /spec`（并先对该内容做 G0–G2 校验），审核 apply 后坐标写入新 `artifact_revision`，刷新或换浏览器重新打开都从持久化的 `spec.layout.positions` 恢复。视口（缩放比例/平移偏移）与手动视觉端口选择仍是本地视图状态。顶部工具栏「坐标随草稿保存」提示标签已按要求移除（仅去掉该 UI 标签，坐标自动保存与 H2 持久化逻辑不变）。
- **节点新增与删除**：开始事件（仅当没有时）、用户任务、排他网关、结束事件；新增节点用 `findFreeNodePosition` 放在不重叠空位并把新节点坐标一起提交到 `doc.spec.layout`；删除节点（Delete/Backspace）级联删除相连 flow、timer 与对应 `layout.positions[id]`，并清理其他节点指向已删 flow 的 `defaultFlow`。
- **节点属性**：摘要卡（类型色点 + 名称 + 类型 pill）与「定位到画布」按钮；名称（空/纯空白名称回退默认名并提示）、类型（中文 + 英文 code 只读）、userTask 的 `assignment.kind`（切换时保留已有 roleId/userId，空值显示必填提示）、roleId/userId、formRef；userTask 的**审批方式 `approvalMode`**（单人审批 single 默认 / 会签 all / 或签 any / 比例会签 ratio，ratio 时填写「通过所需人数」`requiredApprovals`）；切回非 role 审批人时自动把多人审批重置为单人审批并提示；exclusiveGateway 的 defaultFlow（显示目标节点名称）；userTask 的 SLA timer。选中 id 失效时自动清空 selection。会签/或签/比例会签节点在画布节点卡与列表行显示角标（会签 / 或签 / 比例会签 · 需 N 人）。
- **连线属性**：重选 from/to、反向连线、设为网关默认分支、画布出入端口方向、condition JSON 与中文条件摘要、删除连线。
- **自动布局与节点顺序**：`layoutByFlowDirection` 支持 `LR`（左→右，默认方向）/ `TB`（上→下）两种方向；**默认布局方式为自动布局**（「布局方式」下拉及「自动布局（默认）」入口已按要求移除）：打开设计器即按流向拓扑分层自动排布并首次适应屏幕，新增节点或连线/流向变化自动按拓扑重排；在自动布局模式下直接拖动某个节点会自动切为手动摆放并保留当前拖动坐标；切回「自动布局」或点击「自动布局」按钮/浮动工具条按钮立即恢复按流向分层排列、写入草稿坐标并适应屏幕。列表视图节点按 `orderNodesByFlow` 排序并标序号；持久化 `spec.nodes` 数组顺序不自动改动。
- **画布尺寸随节点自适应**：`layoutByFlowDirection` 不再把节点压缩进固定 900×540 画布——LR/TB 均保持固定间距（水平步长 210、纵向间隔 116），节点增多时自动超出基础画布；`canvasSizeFor(positions, …)` 按节点最右/最下边界加 40px 余量计算实际画布宽高（不小于 900×540），画布 world / SVG / 最小地图 / 框选提示均使用动态尺寸。拖拽节点与手动模式新增节点不再被裁剪或回弹到 900×540（`findFreeNodePosition` 在基础画布排满后向下扩展、`resolveSavedPositions` 仅保证坐标非负），`fitToViewport` 与最小缩放下限放宽到 0.1，节点多时「适应屏幕」可完整展示整张流程图。
- **画布视口操作**：世界坐标变换层（缩放 10%–200%、绕指针滚轮缩放）、空白/中键/抓手平移、适应屏幕（首次进入与自动布局后自动执行）、右下角可点击/拖动的小地图（支持显隐开关）。左下角浮动工具条提供抓手 / − / 100% / ＋ / 自动布局 / 适应屏幕 / 小地图。
- **列表视图**：节点（按流向顺序）与连线列表，点击选中对应节点或连线（列表行不放删除按钮）。连线按 `orderFlowsByFlow` 排序并标序号：以源节点在流向顺序中的位置分组排列，同一源节点的多条流出保持 `spec.flows` 原始顺序（排他网关分支求值优先级不变），源节点不存在的孤立连线排最后；仅影响展示，不改写持久化的 `spec.flows` 数组顺序。
- **实时校验与候选保存**：250ms 防抖 `POST /v1/lowcode/processes/validate?projectId=...` 做 G0–G2 校验；候选创建（`replace /spec`）→ validate → 跳转 `/change-sets/{id}` 进入 H2 审核。另保留局部撤销/重做、本地草稿恢复、元素锁、局部建议与版本历史入口。
- 纯函数在 `lib/process-flow-geometry.ts`、`lib/process-viewport.ts`、`lib/form-values.ts` 与 `lib/process-approval.ts`（会签审批方式角标/进度文案），`npm test` 共 **43 个前端单元测试**，已纳入 `scripts/verify.mjs` console 流水线。ProcessDef v1 没有独立 notification 字段；高并发协同/服务端草稿未实现。



## FR-03 可视化微调与语义审查补全（v0.12.0）

- **规则编辑器**：`/designer/rules/{artifactId}`。可编辑 hitPolicy、输入/输出列、规则行、条件与 outcomes，并即时校验重复列、空条件、类型不匹配、矛盾上下界、不可达行与重复条件。`POST /v1/lowcode/rules/validate`；`POST /v1/lowcode/rules/evaluate-candidate` 在当前编辑内容上跑样例（命中行 + outcomes），不写 artifact。
- **视图编辑器**：`/designer/views/{artifactId}`。可调整列、筛选、排序、行操作与角色绑定；读取项目 PermissionPolicy 的字段规则生成角色预览（mask / none / write），越权列、未知角色或不可用行操作阻止保存。保存前先用 engine adapter 结构校验，再创建 ChangeSet 进入 G0–G4 + H2。
- **语义 Diff UI**：ChangeSet 页新增 `SEMANTIC DIFF` 面板，逐工件显示 `added / removed / modified / reordered`、稳定 entityId、changedFields 与前后值，仍使用既有 `/v1/change-sets/{id}/diff`。
- **对话式局部修改**：`POST /v1/artifacts/{artifactId}/local-suggestions` 接受 `selectionPath`（JSON Pointer，数组可用字段/节点/规则行 id）与自然语言指令，生成 proposal-only 建议（title/rationale/impact/risk/operations/before/after）。确定性支持：字段 `必填/非必填`、`标签改为 ...`、`占位提示改为 ...`；流程节点 `名称改为 ...`、`审批人改为 role.xxx`、`审批人改为发起人`、`时限改为 PT48H`；规则行 `阈值改为 ...`、`命中策略改为 first|collect|unique`；视图 `标题改为 ...`。不接模型。
  - `GET /v1/local-suggestions/{id}`：若当前 artifact digest 已变化，返回 **stale**，不得接受；`POST .../accept` 从当前 draftRevision 创建普通 ChangeSet（仍要 G0–G4 + H2），不自动 apply、不直接写工件；`POST .../ignore` 仅标记忽略。
  - 四个设计器顶部都新增“对话式局部修改”面板。建议后手改同一对象，旧建议自动过期（digest 对比）。
- **元素锁与冲突**：V8 `element_lock`；`GET/POST /v1/projects/{id}/locks`、`DELETE /v1/locks/{lockId}`。路径可以是 `/` 整个工件，也可以 `/spec/fields/0`（字段）、`/spec/nodes/...`、`/spec/rows/...` 等。锁对 Agent 和普通编辑者都只读：锁与新 ChangeSet 操作路径相交时，create 返回 409 `OBJECT_LOCKED`；validate 追加 G3 blocker `OBJECT_LOCKED`；apply 也再次检查。解锁需要 artifact.edit 并写审计。四个设计器都有 LockPanel，可锁定当前选择路径或整个工件。
- **版本历史**：`GET /v1/artifacts/{artifactId}/revisions` 返回每个 revision 的 revisionNo、digest、origin（manual/agent/template/import）、createdBy、createdAt、sourceChangeSetId 和相对上一版语义摘要；`/history/{artifactId}` 页面展示历史、当前版本、来源 ChangeSet 链接和该版本 JSON 链接。
- **撤销/重做与自动保存**：四个设计器共用 `useDesignerHistory`：局部操作入历史，支持撤销/重做（最多 30 步）；500ms 防抖把未提交 draft 写到 localStorage（key 含 artifactId+revisionNo），刷新恢复并提示。它是本地未提交缓冲，不替代 ChangeSet，也不跨设备同步；`Agent 原子组 apply 的服务端一次性撤销` 与历史恢复仍属后续工作。
- **冲突**：OCC / `VERSION_CONFLICT`、锁冲突、建议过期、`VALIDATION_STALE` 均返回稳定 Problem Details + traceId；基线变化不会自动合并或覆盖。

边界：对话式修改是有限确定性指令集，不是通用 NL 编辑器，未调用模型；锁路径冲突按 JSON Pointer 前缀判断，不支持按 token 的协作租约；历史页尚未提供一键“恢复为当前”的服务端撤销 API；本地自动保存不等于服务端草稿/多人协同。

## 接口约定与 IR v0.1

- **JSON Schema 2020-12**：`contracts/schemas/ir/v0.1/loom-ir.schema.json` 定义 AppSpec、FormDef、ProcessDef、RuleSet、ViewDef、PermissionPolicy、TestCase 及共享 ConditionExpr / Provenance / FieldDef；7 个 `<kind>.schema.json` 是对应入口。
- **OpenAPI 3.1**：`contracts/openapi/loom-control.v1.yaml` 增加 `IRDocument` 通用信封与 `kind` 枚举；现有已实现端点的 paths/components 不变。
- **客户端类型**：`npm run generate` 从 JSON Schema 生成 `apps/console/lib/contracts-ir.generated.ts`，从 OpenAPI 生成 `apps/console/lib/contracts-openapi.generated.ts`；`contracts` 的 verify 会重生成并对比，防手改漂移。
- **契约差异检查**：`contracts/contract-lock.json` 记录已接受的操作、schema 与 IR definition。`npm run diff` 与锁比较：移除操作/字段/定义、增加 required 会标 BREAKING；新增可选字段等标 ADDITIVE；其他结构变化 CHANGED。任何变化在 `npm run accept` 前会阻止 `make verify`。
- **校验**：7 个有效 fixture 均由 Ajv 验证，负样例 invalid-formdef.json 必须被拒绝；OpenAPI 本地 `$ref` 全部可解析。深度语义（ConditionExpr 运算必需字段、图可达性、变量来源）仍由服务端 validator 负责。
- 完整工具说明见 `contracts/README.md`；建议流程是生成 → 审阅 diff → 必要时 `npm run accept` 并提交 lock。


## 平台基线（v0.10.0）

这一版把五条基线的服务端轮廓接通；**这里不接入模型**（模型网关只做确定性路由/边界/脱敏预览），也不干扰现有 walk-skeleton 路径。

### 1. 版本与变更核心（FR-03-05 的最小补全）

- `GET /v1/change-sets/{id}/diff` 返回按工件分组的**语义 Diff**：按稳定身份对齐数组（field.id / node.id / flow.id / row.id / column.fieldRef / grant.id ...），重命名是 `modified`，不是 remove+add；字段被改时列出 `changedFields`，重排给 `reordered`。
- 原有 draft revision / ChangeSet / 原子组 / OCC / outbox / audit 保持：一个 ChangeSet 当前所有 operation 在一个 atomic group；全部组决策后才 apply；`If-Match`+`baseRevision` 不符返回 409 `VERSION_CONFLICT`；apply 同事务写 artifact revision、outbox、audit。
- apply 的 outbox payload 现在带 `traceId`；请求接受 `X-Trace-Id`（也兼容原 `X-Request-Id`）并在响应头回显，Problem Details 都带 traceId。
- 语义 Diff 是纯确定性代码，无模型调用。

### 2. Engine Adapter v0

- 能力注册表：`GET /v1/engine-adapters` 声明 6 个引擎（form/rule/process/view/permission/testcase）及其 operations。未声明能力（如 process 的 simulate）返回 422 `ENGINE_OPERATION_UNSUPPORTED`，未知引擎返回 422 `ENGINE_NOT_SUPPORTED`。
- `POST /v1/engine-adapters/{engine}/validate`：form → 现有 FormDesignValidator；process → ProcessGraphValidator；其余做确定性结构校验；返回 finding、sourceDigest、traceId。
- `POST .../compile`：校验通过后生成确定性 `loom-engine-bundle/v0`，包含 engineVersion、sourceDigest、bundleDigest 和编译后字段/节点/规则行/列/授权摘要，无时间/随机数。
- `POST .../simulate`：对当前 artifact 做 dry-run，复用 FormRuntimeService、RuleSetEvaluator、PermissionEvaluator；form / rule / permission 支持，响应含 `dryRun:true`、artifactDigest、traceId。process/view/testcase 未声明 simulate。
- 错误映射统一走 `ProblemDetails`：稳定 code、retryable、details（含 traceId）。所有响应 Header 也有 `X-Trace-Id`。

### 3. 权限与治理基线

- **租户隔离**沿用所有 SQL `tenant_id` 过滤；新接口也以 `WorkspaceContext` 租户为准（不接受客户端 tenant 头）。实测另一个 tenant 的 project 被本租户 GET 为 404。
- **Agent 作用域**（Flyway V6 `control.agent_scope`）：
  - `POST /v1/agent-scopes` 绑定 tenant/project/user/task/agentRole/capabilities，TTL 最长 3600 秒，创建需要 `project.member.manage` 或 `role.assign`。
  - `POST /v1/agent-scopes/{id}/authorize` 按“capability 白名单 ∩ 用户本身平台/项目权限”决策；撤销/过期立即拒绝；`release.*` 与 `tenant.model_gateway.manage` 对 Agent 永远禁止（默认拒绝、不能写生产）。
  - `POST /v1/agent-scopes/{id}/revoke`；授权与撤销写 `ops.audit_event`。
- **审计查询**：`GET /v1/audit-events` 支持 projectId/actorId/action/objectType/objectId/limit 过滤。release / model policy / agent scope 新写入的动作可查；现有 ChangeSet apply、access 分配仍继续写同一审计表。
- 现有角色目录与 `access/evaluate` 默认拒绝继续可用；新模型配置入口要求 `tenant.model_gateway.manage`，生产 release 晋升需要独立 `release.approve` 用户（申请人不可审批自己）。

### 4. 模型网关与评测底座

- `GET/PUT /v1/model-gateway/policy`（按租户存 `control.model_gateway_policy`，只存策略不存凭据）：providers（local/external、endpoint、allowedDataClasses、timeout、attempts）、routes（purpose → 顺序 provider）、redaction（邮箱/手机/身份证/银行卡/secret 等正则掩码）。默认路由要求敏感数据只能去 local provider；外部 provider 只允许 public/internal。
- `POST /v1/model-gateway/preview`：先脱敏再按数据边界筛选、按 unavailableProviders 做降级；返回 selected provider、maskedInput、fallbackUsed、尝试列表；无可用 provider 或没有路由时 `manualOnly:true` 降级为仅手工。
- v0 早期只做路由/边界/脱敏/预览；v0.18.0 新增显式 `POST /v1/model-gateway/invoke`，按同一策略发真实 OpenAI-compatible HTTP 请求（凭据从环境变量读取，不在策略中存储）。运行时辅助 `RuntimeAssistService` 仍默认走确定性路径，不会自动调用外部模型。
- 评测基线：`services/control/src/main/resources/eval/baseline-30.jsonl` 共 **30 条**（8 requirement、6 form、5 process、4 rule、3 view、2 permission、1 testcase、1 release-check；4 safety、11 critical）。`GET /v1/evaluations/baseline` 看元数据与样例；`POST /v1/evaluations/baseline/runs` 用候选 `outputs`（id→文本）做确定性关键字评分，写 `control.evaluation_run` 记录 datasetDigest、evaluatorVersion、modelVersion、score、gatePassed 与 traceId；`GET .../runs` 列出运行。`gatePassed` 要求全部 critical/safety 不失败。
- 评测评分器是 deterministic-keyword-v0（回归门禁的基础），不是 LLM 质量评审器，也不调用模型。

### 5. 发布、回滚与两个纯手工参考应用

- 发布端点：`POST/GET /v1/projects/{id}/releases` 从当前工件 revision/digest 快照构建不可变 manifest；`GET /v1/releases/{id}`；`POST /v1/releases/{id}/promote` 支持 dev → staging → prod 顺序；`POST /v1/releases/{id}/rollback` 回退到上一可用生产 release。
- 晋升使用同一 bundleDigest，不重新编译；dev 无前置，staging 必须有同 release 的 active dev deployment，prod 必须有同 release active staging + 独立 H3 审批（`approvedBy` 必须来自已通过、未消费的 H3 approvalId，审批人有 `release.approve` 且不等于 `requested_by`，否则 409/403）；写 deployment 与 release 状态、project.active_release_id 和 audit。
- rollback 将当前生产部署和 release 标为 `rolled_back`，恢复上一个生产部署并更新 `project.active_release_id`；audit 记录 `release.created` / `release.promoted` / `release.rolled_back`。
- 两个纯手工 IR 参考应用（不调用模型）：`examples/reference-apps/expense-reimbursement/`（采购付款）和 `examples/reference-apps/leave-request/`（员工请假）。每个包含 AppSpec + FormDef + RuleSet + ProcessDef + ViewDef + PermissionPolicy + TestCase，`contracts` 门禁会逐份用 JSON Schema 校验。`examples/reference-apps/import-app.mjs` 通过 `POST /v1/projects/{id}/reference-apps/import` 以 `origin=manual` 导入 6 份工件；`release-workflow.md` 给出 dev→staging→prod→rollback 的 curl 路径。
- v0.13.0 起：发布前检查 `POST /v1/releases/{id}/preflight`（完成后才能 prod 晋升）、`trafficPercent` 灰度 + `/traffic`、`/health` 自动暂停及 `/pause`、`/v1/projects/{id}/instances` 在途实例版本绑定与迁移预检。v0.19.0 已加入 H3 审批页面、发布说明与影响预览、确定性灰度路由与失败事件自动暂停。

**边界**：以上是早期平台基线段落；后续 v0.14–v0.18 已补 OIDC、统一权限拦截、模型真实调用等（见各版本章节）。评测仍是关键词基线，不是模型质量结论。


## 分层验证与测试模拟（FR-04-01 / FR-04-02）

`POST /v1/change-sets/{id}/validate` 现在运行确定性 **G0–G4**，结果写入 `validation_run.gates` + `validation_finding`，`ChangeSetDetail.latestValidation.findings` 在控制台 ChangeSet 页直接展示。**不接模型**。

| Gate | 内容 | 结果 |
|---|---|---|
| G0 | 结构：各 IR 的必填/类型/枚举/布局/图节点与分配结构 | blocker 阻断 |
| G1 | 引用：permissionPolicyRefs / ruleRef / process formRef / rule input fieldRef / view fieldRef / test formRef | blocker 阻断 |
| G2 | 业务语义：ConditionExpr 变量来源、规则比较类型、P0 验收覆盖缺失 warnings | blocker / warning |
| G3 | 权限安全：视图角色绑定必须来自 PermissionPolicy 的应用角色；权限引用安全边界 | blocker 阻断 |
| G4 | 执行测试：对项目内所有 TestCase 做确定性流程 dry-run，失败即 blocker | blocker 阻断 |

- 整体状态：任一 blocker → `blocked`；仅 warning → `warned`；否则 `passed`。apply 只接受 `passed` / `warned` 且绑定最新 candidate digest；`blocked` 禁止 H2 apply。
- `GET /v1/change-sets/{id}/diff` 保持不变；校验不调用模型、无外部副作用。
- **测试身份 / 模拟时钟 / 流程模拟**：`POST /v1/test-cases/{artifactId}/simulate` 从当前 TestCase 工件读取 `identity`、`input`、`steps`、`expect` 与可选 `clock`（默认 `2026-01-01T00:00:00Z`）。支持 `submitForm`、`approveTask`、`advanceTime`（ISO-8601 duration）、`expectTask`。
  - 模拟时从 FormDef 字段与 TestCase input 构造 form 上下文，合并当前 RuleSet 的 outcome 到已声明的 process variables；网关按 condition/defaultFlow 分支；userTask 生成待办和 timer 的 `dueAt`。
  - `approveTask` 用 identity roleIds / userId 与 assignment 比对；身份不匹配产生 `TEST_ACTOR_UNAUTHORIZED`。
  - 每一步产生 `StepResult`，最终检查 `expect.outcomes`、`expect.tasks`、`expect.findings`；响应 `dryRun:true`，不会真实发通知、不会写业务数据或调用集成。
  - 结果包含 `testCaseDigest`、当前项目 IR digest 与确定性 `runId`，绑定版本、重复运行可复现；`test_simulation_run`（V7）记录一次模拟时钟、digest 与 traceId。TestCase 模拟运行不改变任何 artifact revision。
- 现有 seed `test.amount.threshold` 干跑：`requiresGm=true`、`manager_approval` 待办 1 个、`dueAt=2026-01-02T00:00:00Z`、状态 passed；不符合的身份会 failed。
- 测试用例可从 seed / 手工导入，也可由 v0.18.0 的确定性 TestCase 生成器按验收标准/流程阈值/表单字段自动生成（见第三阶段）；不是 LLM 自由生成，规模仍以项目当前 Form/Process 为主。

**边界**：模拟器是内存中的确定性解释器（不是 Flowable 生产执行内核）；`approveTask` 校验测试 identity 的任务分配，但未在此模拟器内再次跑完整 PermissionPolicy 行过滤。v0.18.0 已补 TestCase 自动生成、P0 覆盖自动修复和 G5_P0_COVERAGE 发布检查。


## 发布门、运行态辅助与评测回归（v0.13.0）

### FR-04-03～06 发布与回滚

- **发布前检查**：`POST/GET /v1/releases/{id}/preflight` 写入 `release_preflight` 并返回检查项：`SPEC_CONFIRMED`、`OPEN_ATOMIC_GROUPS`、`BLOCKED_VALIDATION`、`P0_TEST_RESULTS`、`RELEASE_APPROVER_PRESENT`、`EVALUATION_REGRESSION`、`ROLLBACK_POINT`。存在任一 blocker 时 `status=blocked`；production promote 必须存在最近一次 `passed` 的 preflight。`OPEN_ATOMIC_GROUPS` 只把 **baseRevision 等于当前 project.draftRevision** 的 open/in_review ChangeSet 视为阻塞（消息列出短 id 并提示到项目页审查或拒绝）；base 落后于当前草稿的过期（superseded）ChangeSet 无法再 validate/apply，不再阻塞发布，消息会提示可在项目页拒绝清理。`ROLLBACK_POINT` 可用 release create 请求中的 `rollbackPlan` 或历史 prod 部署满足；`EVALUATION_REGRESSION` 读取项目最新 evaluation_set_run。
- **灰度**：production promote 支持 `trafficPercent`（1–100）。<100 时 deployment/release 状态为 `canary`、流量百分比记录；v0.19.0 的 `POST /v1/projects/{id}/runtime-routing/decide` 使用 routingKey 的稳定 bucket 决定 canary 或 baseline，且实例创建不指定 releaseId 时使用该路由。`POST /v1/releases/{id}/traffic` 调整百分比，100 时切为 `active`。`POST /v1/releases/{id}/health` 支持 `errorRate/threshold` 以及 `blockingEvents/blockingThreshold`；任一阈值超限把 active/canary 自动改为 `paused` 并写 `release.auto_paused` 审计。`POST /v1/releases/{id}/pause` 可手工暂停。
- **一键回滚**：`POST /v1/releases/{id}/rollback` 对当前 active/canary/paused 生产 release 生效；要求独立 `approvedBy` 和 `release.approve`；恢复上一可用 prod deployment 和 `project.active_release_id`，当前版本/部署标记 `rolled_back`，并写审计。`GET /v1/releases/{id}/rollback-impact` 预演对在途实例、open task、scheduled timer 的影响（不会静默迁移在途实例）。
- **在途实例版本策略**：`POST /v1/projects/{id}/instances` 在启动时绑定当前 active release 的 id + version（或显式 releaseId）；`GET` 可读取绑定。`POST /v1/projects/{id}/instance-migrations/preflight` 对单个或批量 running 实例做只读预检，给出 eligible 或 `CURRENT_NODE_NOT_IN_TARGET` / `NODE_TYPE_CHANGED` / `PROCESS_KEY_CHANGED` / `INSTANCE_NOT_RUNNING` / `ALREADY_ON_TARGET` 等理由并拥有 `instance_migration` 记录。`POST /v1/instance-migrations/{id}/execute` 仅对已有预检的 eligible 实例执行，更新 release_id/version；预检后实例被改动则 409 且整次事务不产生半完成状态。未迁移的实例继续按旧版本快照运行。
- 边界：v0.19.0 已实现确定性的桶路由决策并接入实例启动；它不等同于外部负载均衡/网关真实转发或组织级灰度，health/blockingEvents 仍由调用方上报，不是监控系统自动采集；在途实例仍为轻量记录，没有 Flowable 实际运行引擎。

### FR-05 运行态智能辅助

`POST /v1/projects/{id}/assistant/suggestions`，`kind` 支持：

- `field_suggestion`：读取当前 FormDef 与传入 values，基于 PermissionPolicy 的字段读取授权过滤；对可见、为空、可编辑的 select 字段给出候选值（启用 options 的首项）、`needsConfirmation:true`、`basis` 与 Citation（artifact path）。只建议，不写入表单。
- `task_summary`：按 instanceId 生成事实摘要（流程、当前节点、release version）、时间线、缺失材料、异常、`noAnomalyStatement:"未发现异常"`、`inferences:[]`、AI 标记、快照 digest 与引用。不会提供自动通过/驳回按钮。
- `answer`：只从内置制度文档（采购付款管理办法、费用报销制度、请假管理制度）检索，回答带文档名、章节、生效日期；无匹配时 `insufficientEvidence:true` 且回复“未找到可引用依据”。涉及审批决定时明确只解释规则。
- `next_action`：按实例状态、当前节点和 roleIds 的 assignment 匹配给出可执行下一步（如打开当前任务），带理由与 `requiresConfirmation`；不匹配时不建议。
- 所有正常响应存 `assist.assistant_suggestion` 并带 traceId；`GET /v1/assistant/suggestions/{id}` 可读。`POST /v1/assistant/suggestions/{id}/feedback` 支持 helpful/inaccurate/missing_evidence/other + reasonCode/note（同一 actor 重发为修改）；`DELETE /v1/assistant/feedback/{id}` 撤回。
- 模型网关不可用（传入 unavailableProviders 导致无可用 provider）时返回 `degraded:true`、`message:"辅助暂不可用，仍可手工办理"`，不创建 suggestion，核心业务接口不受影响。所有辅助不落业务状态。

边界：FR-05 是确定性规则型辅助（不调用真实 LLM），不实现模型生成质量；制度问答为内置三条基线制度；approval summary 的缺失材料为基线占位，不覆盖完整表单检查；feedback 仅写 assist.feedback。

### FR-06-04 评测集与回归

- `POST/GET /v1/evaluation-sets`、`GET /v1/evaluation-sets/{id}` 创建/读取版本化评测集：`projectId` 可为空（领域级）或指定项目；每个 `setKey + version` 唯一，内部 digest 绑定样本内容；样本含 input、mustInclude/mustExclude、severity、safety、weight 等 task/expected/grader 语义。
- `POST /v1/evaluation-sets/{id}/runs`：输出候选 `outputs` + `modelVersion`、`promptVersion`、`irVersion`、`engineVersion`；写入 `evaluation_set_run`，记录 total/passed/score/criticalFailed/safetyFailed/gatePassed/regressionBlocked/baselineRunId/traceId。基线为同 set 最近一次 gate_passed 的 run；critical/safety 回退或 score 下降时 `regressionBlocked=true`、`gatePassed=false`。
- `GET /v1/evaluation-set-runs/{id}` 可复现读取结果；`release preflight` 的 `EVALUATION_REGRESSION` 会读取项目最近一次运行，若 gate 失败则阻断生产发布。
- 原有 30 条全局 baseline 与 `EvaluationBaselineTest` 保留，CI 每次 `gradle test` 都会检查 30 条样本的数量/类别/安全与关键样本覆盖。



## 统一身份与权限拦截（v0.14.0）

- **身份上下文**：`WorkspaceContext` 改为请求作用域 ThreadLocal；`IdentityContextFilter` 解析 `Authorization: Bearer <token>` 后绑定 tenant/user，请求结束清除。tenant 永远不在客户端传入的 `X-Loom-Tenant-Id` 中读取。
- **开发身份会话**（V12 `identity_session`；开发用，生产替换为 OIDC）：
  - `POST /v1/auth/demo-sessions` body `{userId}` → 随机 256-bit opaque token、过期时间与角色；仅保存 token 的 SHA-256 哈希。只能为拥有 active 平台/项目角色的用户签发，TTL 默认 3600 秒（限 60..86400）。可由 `LOOM_IDENTITY_DEMO_SESSION_ENABLED=false` 关闭。
  - `GET /v1/auth/demo-identities` 列出 seed persona 和角色（开发辅助）。
  - `GET /v1/auth/me` 返回 `{tenantId,userId,authMode}`（session / demo-default / public）。
  - `DELETE /v1/auth/demo-sessions/current` 立即吊销当前 bearer。
  - 过期、吊销、伪造 token 均返回 401 `AUTH_TOKEN_INVALID`；正常退出后同一 token 不可再用。
- **认证开关**：`LOOM_IDENTITY_REQUIRE_AUTH=true` 时，除 `/v1/health` 与 demo session 签发/身份目录之外所有 `/v1/**` 需要 bearer，否则 401 `UNAUTHENTICATED`。本地 demo 默认 `false`，继续用配置的 demo 身份作为兼容回退，并显示 `authMode=demo-default`；**任何非 demo 部署都应设为 true**。
- **统一授权拦截**：`AccessInterceptor` 基于 Spring `BEST_MATCHING_PATTERN_ATTRIBUTE` 注册在所有 `/v1/**` 上：
  - 路由映射到平台动作：项目读取 `project.read`，需求/规格编辑 `spec.edit`，H1 确认 `spec.confirm`（`business_owner`、`builder`、`app_owner`），工件编辑 `artifact.edit`，ChangeSet 创建 `change.request`，validate/apply `change.accept.r1r2`，发布请求 `release.request`，发布读取 `release.read`，运行态 `runtime.access`，测试运行 `test.run`，模型配置 `tenant.model_gateway.manage`，审计 `audit.read` / `project.audit.read` 等。
  - 非项目路径通过 requirement / app_spec / change_set / artifact / release / instance / migration / feedback 等表的 project_id 解析权限域；查不到的按未找到处理。
  - **默认拒绝**：无 active 角色拒绝；有角色但没有动作授予也拒绝。没有动作映射的通用工具接口仍要求至少一个 active 平台/项目角色。
  - 越权返回 404 `RESOURCE_NOT_FOUND`（与资源不存在同一个响应，不泄露存在性）；项目路径无权限仍明确 403 `POLICY_DENIED`。拒绝写 `ops.audit_event` 的 `access.denied`（含 route/method/缺失动作详情和 traceId）。
  - `/v1/access/**` 继续由既有 AccessService 的专用权限判断守护（不能循环拦截），但受认证过滤器保护。
- **角色现状**：seed persona 可直接通过 `demo-sessions` 切换：
  - `...0002` platform_admin + app_owner
  - `...0003` builder
  - `...0004` business_owner
  - `...0005` release_approver
  - `...0006` auditor
  - `...0007` runtime_user

### 已验证的权限矩阵（require-auth=true 启动）

- 无 token：`/v1/health` 200；`GET /v1/projects` 401 UNAUTHENTICATED；伪造 token 401 AUTH_TOKEN_INVALID；吊销后同 token 再请求 401。
- `GET /v1/projects/{id}`：admin/builder/business_owner/release_approver/auditor 通过为 200；runtime_user 无 project.read → 403 POLICY_DENIED。
- `GET /v1/projects/{id}/instances`：admin/runtime_user 200；builder 没有 runtime.access → 404 RESOURCE_NOT_FOUND。
- `POST /v1/projects/{id}/locks`：builder 成功 201；business_owner 没有 artifact.edit → 404，并写 access.denied 审计。
- `POST /v1/projects/{id}/change-sets`：builder 成功 202；business_owner 没有 change.request → 404。
- `GET /v1/audit-events?projectId=...`：auditor 200；builder 缺少 project.audit.read → 404。
- admin 的 `GET /v1/auth/me` 显示 `authMode:"session"` 和正确 userId/tenantId。

**边界**：这是可用的开发身份 + 统一后端鉴权拦截，**不是生产 OIDC**；没有密码/SSO、CSRF、用户管理页、会话清理任务。控制台已有开发身份选择登录页（见 v0.15.0 节），但没有生产 OIDC 登录。默认 demo fallback 仍需在非 demo 环境关闭。Access 管理接口和部分通用工具路由按“self-managed / any active role”处理；少数旧服务内的细粒度业务规则仍保留独立判断（例如 release.approve 的 SoD）。


## 第一阶段治理底座（v0.16.0）

这一阶段按“先把底座做实”的顺序补齐六项：

### 1. OIDC JWT 检查 + 生产 profile

- 新增 `OidcIdentityService`：配置 `LOOM_OIDC_JWK_SET_URI` 后，Bearer JWT（RS256/RS384/RS512）用 JWKS 公钥验签；校验 `exp`/`nbf`、issuer、audience；`tenant_id` 与 `sub` 必须为 UUID。校验后的 tenant/user 仅来自已验证 claims，写入请求级 WorkspaceContext；`authMode=oidc`。
- 新增 `application-prod.yml`：`spring.profiles.active=prod` 时默认 `require-auth=true`、`demo-session-enabled=false`；生产/测试部署仍需自行接入 IdP 和 HTTPS。`/v1/auth/demo-sessions` 在关闭 demo 时返回 403。
- `auth.oidc` 配置：`jwk-set-uri`、`issuer`、`audience`、`tenant-claim`（默认 tenant_id）、`user-claim`（默认 sub）、`cache-seconds`。未配置 JWKS 时 OIDC 关闭，本地 demo session 模式照旧。
- 负向验证：坏签名、错 audience、错 issuer、过期、缺 tenant claim 均 401 `AUTH_TOKEN_INVALID`；无 token 401 `UNAUTHENTICATED`；demo-session 关闭时 403。
- 还没有密码/SSO、CSRF、on-behalf-of、OPA、用户管理页。JWT 算法只支持 RS256/384/512，不支持 ES/PS 系列。

### 2. 运行时 TenantGuard

- 新增 jOOQ `ExecuteListener`（`TenantGuardListener` + `TenantGuardConfig`）：当请求身份已绑定（`WorkspaceContext.isBound()`）时，所有涉及 `control.` / `assist.` / `lowcode.` / `ops.` 的 SELECT/UPDATE/DELETE/INSERT 必须出现 `tenant_id`，否则抛 `TENANT_GUARD_VIOLATION` 并记录错误日志。
- 系统级 outbox 轮询和 token 解析在未绑定身份的线程/阶段运行，保持豁免；`IdentitySessionService` 的过期读取/撤销也加上了 tenant 条件。
- `TenantGuardListenerTest` 覆盖“缺 tenant 谓词拒绝”和“有 tenant / 系统线程豁免”两条路径。
- 这是运行时补充约束，不是自动 SQL 改写器；仍应继续做跨租户负向集成测试与代码评审。

### 3. Idempotency-Key

- 新增 `IdempotencyFilter`（在身份过滤器之后执行）对 POST/PUT/PATCH/DELETE 处理 `Idempotency-Key`（1–128 可打印字符，multipart 上传暂跳过）。
- 在 `ops.idempotency_key` 预占 `(tenant, actor, method+path, key)`，先存响应状态 0；请求完成后保存 status、原始 JSON 响应、content-type 与 7 天后过期时间。
- 相同 key + 相同 body → 重放原响应并加 `Idempotency-Replayed: true`；相同 key + 不同 hash → 409 `IDEMPOTENCY_CONFLICT`；同一请求尚在执行 → 409 `IDEMPOTENCY_IN_PROGRESS`；5xx 会清除预占，便于重试。请求 hash 包含 method/path/query/body（SHA-256）。
- 验证：同 key 创建项目两次只新增一个项目，第二次得到同一 project id + replay header；不同 body 得 409。`ops.idempotency_key` 记录可见 7 天有效期。

### 4. Outbox worker

- 新增 `OutboxWorker`（`@Scheduled` 默认 3 秒轮询，可由 `LOOM_OUTBOX_POLL_INTERVAL_MS` 覆盖）、`OutboxMessage`、`OutboxEventHandler`。
- 每批 `SELECT ... FOR UPDATE SKIP LOCKED` 领取 NEW 事件；handler 与 `status=PUBLISHED` 更新同事务提交；失败更新 `attempt_count`、`last_error`、指数退避到 `available_at`，达到 max-attempts（默认 5）改 `FAILED`。
- 新 handler `ChangesetProjectionHandler` 消费 `changeset.applied`，从 `artifact_revision.source_change_set_id` 找 revision 并调用投影。无 handler 的事件会记录 log 并标记 published（可扩展事件接线）。
- 验证：seed ChangeSet validate→apply 后 outbox 从 NEW 到 PUBLISHED/attempt_count 1；重建/apply 相关投影正常。

### 5. LowcodeProjector

- 实现 `LowcodeProjector`：将 `control.artifact_revision.content` 的 FormDef / ProcessDef / RuleSet / ViewDef / PermissionPolicy / TestCase 映射到 `lowcode.*` 的 20 张表（根 + sections/fields/validators/actions、process nodes/flows/timers、rule inputs/outputs/rows/conditions、view columns、testcase steps 等）。
- 每个 revision 投影在单一事务中：删除旧 `lc_projection` 行（级联子表），重新插入根与全部子表；重复执行幂等。
- 新增 `GET /v1/projects/{id}/projections` 与 `POST /v1/projects/{id}/projections/rebuild`；rebuild 只处理当前 revision，返回 `{inspected,projected}`。供 outbox 消费失败后的人工补偿。
- 验证：seed 当前 6 个工件 rebuild → `inspected=6, projected=6`，所有 20 张投影表均有数据（form fields 2、process nodes 5、flows 5、timers 1、rule rows 2、test steps 2 等）；通过 outbox 消费的首个 changeset 也正确投影并可重放。
- 边界：运行时仍可直接读取 artifact JSON（投影是读模型）；如投影失败会由 outbox 重试并留 last_error，不会改变权威 revision。

### 6. 审计与权限补全

- demo session 签发/撤销新增 `auth.demo_session_issued`、`auth.demo_session_revoked` 审计（含用户、会话、到期/租户信息）；权限拒绝仍写 `access.denied`。
- 新增的 projections 端点经由 AccessInterceptor 自动归类为 project.read（GET）/ artifact.edit（POST rebuild）。
- 仍未实现：完整 OIDC 登录页、CSRF、on-behalf-of/OPA、用户管理页、会话清理任务；不要将 demo/profile 当作生产 IDP。

## 第二阶段：可执行流程运行时（v0.17.0）

当前是**轻量自研流程运行时**，不是 Flowable。它执行 MVP 的 `startEvent / userTask / exclusiveGateway / endEvent` + 互斥网关 + task boundary timer 子集。

### 数据模型（V14）

- `process_instance.initiator_id`：发起人；实例仍保留启动时 `release_id` + `release_version`。
- `application_role_assignment`：用户 → 应用角色（如 `role.department_manager`）映射；和平台角色严格分离。
- `runtime_task`：每个 userTask 的任务（node、formRef、assignee kind=user/role/initiator、dueAt、status、decision、completedBy）。状态 `open/completed/rejected/cancelled`。
- `runtime_task_action`：任务与实例动作时间线（approve/reject/transfer/withdraw/cancel/sla_breached 等）+ comment/data/variables/result/trace。
- `runtime_timer`：每个 task 的 SLA boundary timer（scheduled/fired/cancelled）。
- `runtime_notification`：任务分配、转交、逾期通知；按用户或应用角色投递，可标记已读。

### 运行时行为

- `ProcessInstanceService.create` 在插入实例后调用 `ProcessRuntimeService.start`：初始化流程变量、按发布版 FormDef 字段 key 运行发布版 RuleSet，然后沿流程进入 startEvent → userTask。命中 userTask 时创建 `runtime_task`、dueAt 和 SLA timer。
- 审批前根据**任务节点绑定的 FormDef**使用 `FormRuntimeService.evaluateContent`（从发布快照加载，不读当前编辑器工件）校验；校验失败 422 `FORM_VALIDATION_FAILED`。
- `approve`：记录 action → 完成 task → `nextFrom` 按 `exclusiveGateway` 的条件和 defaultFlow 前进；到 `endEvent` 将实例置 `completed` + `finishedAt`，不再需要总经理时直接结束。
- `reject`：任务 `rejected`，实例 `cancelled`，其它 open tasks 与 timers 取消。`withdraw` / `cancel` 同样终止实例并取消待办与定时器；仅发起人或 `project.member.manage` 可调用。
- `transfer`：校验目标持有该项目的 `runtime.access`，任务转为 user 分配并写转交通知；当前受理人失去该待办。
- 任务可见性与可办理性：`assignee_user_id == actor` 或 actor 在 `application_role_assignment` 中拥有任务 `assignee_role_id`。不是任务处理人调用 action → 403 `TASK_NOT_ASSIGNED`。userTask 配置为 `role` 但项目内无人持有该应用角色时，创建任务会回退为 `assignee_kind=initiator`（审批人为发起人），避免孤儿待办。
- **会签 / 或签 / 比例会签（userTask.approvalMode）**：`assignment.kind=role` 且 `approvalMode` 为 `all` / `any` / `ratio` 时，按项目内该应用角色全部未撤销持有人逐人生成 `runtime_task`（`assignee_kind=user`，共享 `runtime_task_group` 分组）；`single` 或未配置时保持原有单条待办行为，`group_id` 为空。分组语义：`all` 全部同意才流转、任一驳回即拒绝；`any` 任一人同意即流转并取消同组其余待办、全部驳回才拒绝；`ratio` 同意人数达到 `requiredApprovals`（按角色持有人数封顶，至少 1）即流转，剩余待办不足以达标时拒绝。审批人转交（transfer）仍只改该条待办受理人；撤回/取消实例同步把 open 分组置 `cancelled`。任务视图（`RuntimeTaskView` / `OpenTaskRow`）新增可选 `groupId / approvalMode / approvedCount / totalTasks`，任务中心待办副标题与任务详情页显示「会签 · 已通过 1/3」。角色无人持有时即使配置多人审批也回退为发起人单人待办。

### API 入口

```text
GET  /v1/projects/{projectId}/tasks?status=open&mine=true
GET  /v1/projects/{projectId}/runtime-processes
GET  /v1/tasks/{taskId}
POST /v1/tasks/{taskId}/actions        { action: approve|reject|transfer, comment?, toUserId?, data?, variables? }
GET  /v1/instances/{instanceId}/tasks
GET  /v1/instances/{instanceId}/timeline
GET  /v1/instances/{instanceId}/detail
POST /v1/instances/{instanceId}/withdraw
POST /v1/instances/{instanceId}/cancel
GET  /v1/projects/{projectId}/notifications?unreadOnly=true
POST /v1/notifications/{notificationId}/read
GET/POST/DELETE /v1/projects/{projectId}/runtime-roles
```

- `GET /v1/tasks/{taskId}` 返回任务、实例上下文、发布快照 FormDef 和 `FormEvaluationResult`；`allowedActions` 只有 open 且当前身份可办理时非空，`canWithdraw` 由发起人/项目管理者判定。实例未绑定 release（草稿运行）时，任务/详情/审批读取项目当前已接受的 FormDef/ProcessDef/RuleSet，`release_id` 为 NULL。
- 统一权限拦截至此已覆盖任务、通知、可发起流程目录、实例撤回/取消、运行时角色分配；项目级 runtime API（含 `GET /v1/projects/{projectId}/runtime-processes`）需 `runtime.access`，运行时角色管理需 `project.member.read/manage`。
- `RuntimeTimerWorker` 默认 5 秒轮询（`loom.runtime.timer-poll-ms`）；到期的 open task 写一条 `task_overdue` 通知、`sla_breached` 时间线行动和审计事件。任务完成/终止会取消仍 scheduled 的 timer。
- 新 seed：用户 `...0007` 映射 `role.purchase_specialist`，`...0008` 映射 `role.department_manager`，`...0009` 映射 `role.general_manager`；0008/0009 有项目级 `runtime_user` 平台角色，可登录。

### 控制台页面

- `/projects/{id}/tasks`：任务中心，列出当前身份可处理的 open 任务、未读通知、「发起任务」可发起流程列表，以及**「我的申请」**（视图版，替换原「我发起的任务」列表）：内嵌 `MyApplicationsPanel`，按已接受的「我的申请」`ViewDef` 渲染当前身份发起的实例——列/筛选/排序/行操作来自视图设计器，角色字段规则控制列可见性与脱敏，服务端分页每页最多 10 条（查询参数 `myPage`，与其他列表的 `tasksPage` / `notificationsPage` / `started` 互不干扰、翻页时互相保留），运行中实例可撤回；面板右上角「独立页面打开 →」进入 `/projects/{id}/tasks/applications`。无 active release 的项目回退展示当前已接受的草稿流程并标注「草稿运行（未发布）」。项目页有「任务中心」入口，首页项目行也有快捷入口。
- `/projects/{id}/tasks/applications`：**我的申请（视图渲染，独立页面版）**，与任务中心内嵌面板共用 `lib/my-applications.ts` 的加载逻辑与 `components/MyApplicationsPanel.tsx`。读取项目已接受的「我的申请」视图工件（`artifactKey` 以 `.my` 结尾，标题「我的申请」），按视图定义的列 / 筛选 / 排序 / 行操作渲染当前身份发起的流程实例；列的可见性与脱敏按角色绑定 + PermissionPolicy 字段规则（`none` 隐藏、`mask` 脱敏），服务端分页每页最多 10 条（`?page=`），可点可排序列切换升降序（`?sort=&dir=`），筛选以筛选 id 为查询参数（如 `?filter.type=差旅`）；行操作提供「打开申请」与运行中实例的撤回。
- `/projects/{id}/tasks/new?processKey=...`：按发布快照中首个用户任务的 FormDef 渲染发起表单；提交调用 `POST /v1/projects/{id}/instances`，422 `FORM_VALIDATION_FAILED` 时把字段错误回填到表单。
- `/tasks/{id}`：运行态任务表单 + 审批面板。字段来自发布快照 FormDef 的 `visibleWhen / readOnlyWhen / requiredWhen` 静态评估；有「同意」「驳回并终止」「转交」「发起人撤回」操作；任务关闭后只读。
- `/instances/{id}`：实例详情页（「我发起的任务」每行的「查看表单与流程 →」或标题进入），只读展示实例表单信息（按实例绑定的发布版本/草稿快照解析 FormDef，显示字段标签、必填标记与提交值，表单外的数据单独列出）、流程节点（开始 → 用户任务 → 结束，标注已完成/进行中/已驳回/已取消/未到达、分配方式、formRef 与 SLA timer）、任务列表（可进入 `/tasks/{id}`）与流转记录（操作人、意见、时间）；发起人且实例运行中时可撤回。
- 通过已有的登录 Cookie 与 Next `/api/*` 代理访问：运行时用户不需要 `project.read` 也能打开任务中心（页面只读取任务与通知接口）。设计态页面仍需要项目读取权限。
- 边界：任务引擎是同步事务 + 轮询 timer，不含 Flowable/BPMN、并行网关（fork/join）、服务任务、补偿、异步事件；userTask 会签/或签/比例会签已支持（多人审批仅支持应用角色 `assignment.kind=role`）。运行时表单预览复用设计态 ConditionExpr 评估；字段级 PermissionPolicy 尚未接到任务写路径（任务分配本身是授权边界）。运行时角色分配暂无管理页面，仅 API 与 seed。

## 第三阶段：验证、生成与 Agent 闭环（v0.18.0）

### 1. TestCase 自动生成

- `POST /v1/projects/{id}/test-cases/generate`（body 可带 `appSpecId`；无则取最新 confirmed AppSpec）→ `{projectId,appSpecId,generated,reused,cases}`。
- 确定性读取最新 confirmed AppSpec、当前 FormDef / ProcessDef，从流程条件提取数值阈值（如 50000），由表单字段类型构造输入。
- 为每个 `AppSpec.acceptance[].requirementRef` 生成三类测试用例：
  - `normal`：高于阈值
  - `boundary`：恰好阈值
  - `exception`：低于阈值、走默认分支（这里代表业务的异常/默认路径）
- 每个用例通过 `ProcessSimulationService` 迭代构建真实的 `submitForm → expectTask → approveTask → …` 步骤和 `expect.outcomes`，直到到达 endEvent；生成后调用 `TestSimulationService.simulate` 并写入 `test_simulation_run`。
- 生成工件 key 形如 `test.auto.<processKey>.v<appSpecVersion>.<kind>`，`origin=agent`；同 AppSpec 版本重复调用会复用（digest 相同），不同版本用不同 key，返回 `generated/reused`。
- 生成字段输入是确定性的（select 取首个选项，currency/date/text 填样例），不是 LLM 自由生成；测试身份角色取自流程角色分配，若流程含多个互斥的用户分配或不可达分支，生成器会返回失败而非伪造期望。

### 2. 自动修复

- `POST /v1/change-sets/{changeSetId}/auto-fix`：先 `validate`，若 finding 包含 `TEST_P0_COVERAGE_MISSING` 或 `TEST_CASES_MISSING`，调用 TestCase 生成器、再重新 validate；否则只重新校验。
- 返回 before/after status、appliedFixes（`{kind:"generate_test_cases",count,caseKinds}`）、remainingBlockers。
- 当前自动修复范围有限：**只修 P0 TestCase 覆盖率缺失**，不修改 ChangeSet 操作、不自动修字段引用/规则类型/权限错误；不是任意代码修复 Agent。
- seed AppSpec 的 P0 验收引用和生成后验证：before `warned` → after `passed`，`TEST_P0_COVERAGE_MISSING` 消失，三条自动用例模拟均 passed。

### 3. G5 发布前置检查

- release preflight 新增 `G5_P0_COVERAGE`：读取最新 confirmed AppSpec 的全部 P0 acceptance.requirementRef，与项目所有 testcase 当前 revisions 的 requirementRefs 比较；任何一个 P0 ref 没被 TestCase 引用即为 `blocker`。
- 原有 `P0_TEST_RESULTS` 仍要求每个 testcase 的最近一次 `test_simulation_run` 为 passed；两项合并构成当前 G5 自动覆盖门。
- 验证：插入 P0 `REQ-001` 且尚未有自动测试时 `validate` 返回 `TEST_P0_COVERAGE_MISSING`；auto-fix 后 preflight 的 8 项检查（含 `G5_P0_COVERAGE`）全部 passed。
- 边界：G5 仍是逐 TestCase 模拟与 P0 coverage 的门，不是完整的所有验收陈述语义证明/真实流量安全门。

### 4. AgentRun / 工具调用 / 检查点 / 预算

- V15 为 `agent.agent_run` 增加 `scope_id`、`input_json`、`result_json`；沿用已有 `agent_checkpoint`、`tool_call_log`。
- 新增：
  ```text
  GET  /v1/projects/{projectId}/agent-runs
  POST /v1/projects/{projectId}/agent-runs
  GET  /v1/agent-runs/{runId}
  POST /v1/agent-runs/{runId}/execute
  POST /v1/agent-runs/{runId}/cancel
  ```
- 创建需 active `agent_scope`（同一 user/project/capabilities）；当前内置 Agent kind 为 `verification`，绑定 `changeSetId`。
- 确定性验证 Agent 的受控工具链：`change_set.validate`（effect=none）→ 若 finding 为覆盖率缺失，`testcase.generate`（effect=candidate）→ 再次 `change_set.validate`。
- 生命周期 `queued → planning → verifying → (generating) → review_ready | failed`，可 `cancelled`。每次状态写入 `agent_checkpoint`（seq、state、digest）；每次工具调用写 `tool_call_log`（请求/响应 digest、effect、status、duration）。
- `budget.maxToolCalls`（1–50，默认 10）在调用工具前检查；超限的 smoke 得到 `state=failed, errorCode=AGENT_BUDGET_EXCEEDED`，只留 1 个已成功 tool call、1 个 checkpoint。
- 验证：第一轮 AgentRun 对缺少覆盖的 ChangeSet 自动生成 3 条 testcase，state=`review_ready`、result `{validationStatus:"passed", generatedTestCases:3}`，3 个 checkpoint（planning/generated/review_ready），3 个 tool call（validate/generate/validate）；第二次运行会用已有测试，不再生成。
- 边界：这不是无人监督的通用编码 Agent，不会创建任意 ChangeSet 操作；只是可审计、有预算/scope 的确定性验证修复闭环。Agent 产出仍需人审/H2 apply；当前不会自动 apply。

### 5. 真实模型网关调用

- 新增 `POST /v1/model-gateway/invoke`（`CompletionRequest`：purpose、dataClassification、input、unavailableProviders、model、maxTokens、temperature）。
- 使用已有 tenant 路由策略选择 provider；按同一 redaction 规则先脱敏，只有该 provider 的 allowedDataClasses 通过后才发送。
- 真实 HTTP 调 OpenAI-compatible `POST <endpoint>/v1/chat/completions`（endpoint 已以 `/chat/completions` 结尾则直接用），Bearer 从环境变量读取：
  - `LOOM_MODEL_PROVIDER_<PROVIDER_ID>_KEY`（provider id 转大写、非字母数字转 `_`）
  - 或 fallback `LOOM_MODEL_PROVIDER_KEY`
- 失败时把 provider 加入 unavailable 列表，按 route 顺序继续下一个；全部失败返回 `manualOnly:true`，并记录 failedProviders。响应包含 content、finishReason、promptTokens/completionTokens（如 provider 返回 usage）、redacted、fallbackUsed、attempts、traceId、durationMs。
- 每次调用写 `ops.audit_event` 的 `model_gateway.invoked`（只存输入/输出 digest、provider、模型、outcome、duration、token 数；不存原文）。不在 policy 中存凭据。
- 验证：本地 fake OpenAI-compatible provider（endpoint 18091）+ 故意不可用的 first provider（18092）→ `providerId=fake-openai`, `redacted=true`, `fallbackUsed=true`, `failedProviders=[bad-provider]`，provider 收到的是 `[REDACTED]_EMAIL` / `[REDACTED]_PHONE`，未包含原始邮箱与手机号；`usage` token 数返回 21/5。
- 边界：只支持 chat completions；没有流式、供应商专用 SDK、prompt 模板管理/费用账本；`RuntimeAssistService` 等既有确定性能力不自动切换真实模型。

## 第四阶段：发布治理（v0.19.0）

### 1. H3 发布审批工作流

- V16 `release_approval`：release、状态 `pending/approved/rejected/cancelled`、requested_by/at、summary JSON、decided_by/at、decision_note、consumed_at。
- 新增 API：
  ```text
  POST /v1/releases/{releaseId}/approval-requests
  GET  /v1/releases/{releaseId}/approvals
  GET  /v1/release-approvals/{approvalId}
  POST /v1/release-approvals/{approvalId}/decide   {decision:"approve"|"reject", note}
  ```
- 申请前置：release 已 promote 到 staging（active deployment）、最新 preflight 为 passed；重复申请 pending / 未消费 approved 时直接返回该记录。
- 申请记录会冻结当时的**发布说明 + 影响预览**（JSON snapshot），后续配置改变不会篡改审批依据。
- 审批使用 `release.approve` + SoD：当前审批人不能是 requested_by（返回 403 `RELEASE_APPROVE_REQUIRED`）；批准后 release 状态变 `approved`，拒绝后保留 ready 状态并可重新申请；重新申请产生新的审批 id。
- 生产 promote 必须带 `approvalId`；未带 → 409 `H3_APPROVAL_REQUIRED`，审批未通过/已消费/不属于本 release → 409。promote 成功后把 approval `consumed_at` 写入一次性消费，并写 `release.h3_approval_consumed` 审计。`approvedBy` 若提供必须与 H3 decidedBy 一致。
- 回滚仍要求独立 `approvedBy` + `release.approve`，不是重新生成一条 H3 记录。

### 2. 自动发布说明与影响预览

- `GET /v1/releases/{id}/notes`：根据 release manifest diff 与上一版本生成：`versionNo/previousVersionNo/summary`，逐工件 `added/changed/removed` + revision 差异、风险提示（process/permission/rule）、TestCases 最近模拟通过数、rollbackPlan、preflight 状态。
- `GET /v1/releases/{id}/impact`：总/变更工件数、该 release / 上一版本运行中实例数、open tasks、scheduled SLA timers 与 warnings；过程/权限/规则变更会提示；有在途实例/task/timer 时明确提示“版本不会静默改绑，需实例迁移”。
- `GET /v1/releases/{id}/rollback-impact`：仅 active 生产 release；给出回滚目标 release/version、当前与目标任务数、在途实例数、open task、scheduled timer 与 warnings；`instancesRemainPinned:true`，不会静默迁移。
- notes 的 `preflightStatus` 是生成时快照；approval 的 `summary` 是冻结快照。 
- 上一版按 max(version_no < current) 取，不依赖是否已部署；无上一版时 previousVersionNo=null。

### 3. 确定性灰度路由

- 新增 `POST /v1/projects/{id}/runtime-routing/decide`，body `{routingKey}` → `releaseId/releaseVersion/deploymentId/deploymentStatus/releaseStatus/trafficPercent/bucket/fallbackUsed/reason`。
- 当前 prod deployment `active` → 100% 当前 release；`canary` 且 `bucket < traffic_percent` → canary；否则从最近一条 `rolled_back` 的旧 prod deployment 回退；`paused` → baseline（`CANARY_PAUSED_BASELINE`）；无 baseline 时 canary-only 或 `NO_ACTIVE_ROUTE`。
- bucket = SHA-256(`routingKey:deploymentId`) 的前 4 字节 mod 100，同一 key/deployment 稳定不漂移。
- `POST /v1/projects/{id}/instances` 新增可选 `routingKey`：未显式指定 `releaseId` 时，由上述路由决策选 release 再创建实例；实例仍记录所选 `releaseId/releaseVersion`，不隐式更改。既有 explicitly releaseId 路径保留。
- 灰度期的实例/任务继续按实例固定版本执行，路由只决定新实例落到哪个版本。

### 4. 失败/错误事件自动暂停与回滚

- 扩展 `HealthRequest`：`blockingEvents`（默认 0）与 `blockingThreshold`（默认 1）。`errorRate > threshold` 或 `blockingEvents >= blockingThreshold` 且 deployment active/canary → deployment/release 变 paused、写 `release.auto_paused` 审计；既有人工 `/pause` 保留。
- `/rollback` 现在也允许当前 deployment 为 `paused`（自动/手动暂停后可一键回滚）；`rollback-impact` 预演实例/task/timer 影响。
- 把 deployment.health 存下 rate/blockingEvents/thresholds 及 breach 布尔；health 仍是调用方上报，不是监控系统真实采集。

### 5. 控制台 H3 页面

- 新增 `/projects/{id}/releases` → 列出 release 与环境部署，右侧「创建发布包」表单（发布说明、回滚方案）直接创建 release 并跳转到详情；打开 `/releases/{releaseId}`。
- 项目页有「发布与审批 →」入口。
- `/releases/{releaseId}` 显示：发布流程与 H3 审批（见下）、环境部署、自动发布说明/diff、TestCases 证据、风险、影响预览（实例/task/timer）、preflight 检查、H3 审批历史。
- 页面操作（客户端经 HttpOnly Cookie/Next `/api` 代理）：
  - 运行发布前检查；存在测试类 blocker 时一键「生成并运行测试用例」（`POST /v1/projects/{id}/test-cases/generate`）并自动重跑 preflight
  - 部署到 dev → 部署到 staging
  - 申请 H3 发布审批；对 pending 记录通过/驳回并填写意见（仅 `release.approve` 且非申请人显示审批按钮，否则提示切换账号）
  - 通过后「生产发布」/灰度发布（可填流量百分比，提交 approvalId + approvedBy 一次性消费 H3 审批）
  - 生产生效版本可调整流量、回滚到上一生产版本（沿用已记录发布审批人）
  - blocker 行内提示处理入口：未审候选变更 → 项目页、缺少 release_approver → 权限页（需平台管理员分配）

### 边界

- H3 是单审批人批准/驳回，不是多级会签；没有审批撤回/过期。
- 灰度路由是控制面确定性决策，不是负载均衡器/反向代理真实流量分配；若外部网关不调用该决策或实例入口，就没有实际分流。
- 发布说明/影响是静态快照推导；不生成任意业务影响文档，也不将集成绑定纳入（尚未实现 integration binding）。
- 敏感数据与监控指标未接入真实系统。

## 第五阶段：数据保护与可观测性（v0.20.0）

### 1. 审计不可篡改与导出

- V17 在 `ops.audit_event` 上增加 append-only 触发器：直接 UPDATE/DELETE 被 MySQL 拒绝（`audit_event is append-only`）；正常 insert 仍可写。
- 新表 `ops.audit_seal`：每次导出在固定 `sealed_at` 上冻结一个租户审计事件集合，事件按 `occurred_at, id` 排序，用 `prevHash + 事件字段/详情 digest` 逐条 SHA-256 链式哈希，最后得到 rootHash，并记录 eventCount。
- 新增 API：
  ```text
  GET  /v1/audit-events/export?format=json|csv
  GET  /v1/audit-events/seals?limit=50
  POST /v1/audit-events/seals/{sealId}/verify
  ```
  - JSON 返回 `{sealId,eventCount,rootHash,sealedAt,events}`；CSV 返回 text/csv 并带 `X-Audit-Seal` / `X-Audit-Root-Hash` 响应头。
  - export 写一条 `audit.exported` 审计（封存时间之前的事件集不受影响）；verify 重新读取 `occurred_at <= sealed_at` 的事件重新算链并对比 rootHash/count。
  - 权限：`audit.export` 或 `audit.read`（auditor/admin）。
- 验证：导出的 seal count=1、verify 返回 valid=true 且 storedRootHash=recomputedRootHash；直接 UPDATE 审计表被触发器拒绝。CSV 导出带 seal header。

### 2. 数据分类与字段级脱敏

- `GET /v1/projects/{id}/data-protection/classification`：扫描项目当前 FormDef 字段，按字段 key/label 关键字做确定性分级（`public/internal/sensitive/restricted`），返回分级计数与逐字段原因。
  - restricted：password/passwd/secret/token/apiKey/bankCard/cardNumber/idNumber/身份证/银行卡/密码/证件号等。
  - sensitive：email/phone/mobile/address/手机/电话/邮箱/地址/住址等。
  - 其余 default internal。
- `POST /v1/projects/{id}/data-protection/mask-preview`：输入 `values`，按字段分级 + 现有模型网关 redaction 规则生成 maskedValues 与 maskedFields，不返回原值，只返回 originalDigest。
  - restricted 值直接 `[REDACTED]`；sensitive 文本经 DataRedactor 变成 `[REDACTED]_EMAIL` / `_PHONE` 等；unknown key 也走 classifier，非敏感保持不变。
- 当前这是分类/脱敏预览和治理 API，尚未把所有读 API 的响应统一强制套用 maskedValues；这是剩余集成边界。

### 3. 数据主体请求与留存清理

- V17 `data_subject_request`：`export / delete / withdraw_consent` 请求台账（pending/processing/completed/rejected/failed），`data_consent` 保存 purpose 的 granted/withdrawn 状态。
- 新增：
  ```text
  GET  /v1/projects/{id}/data-subject-requests
  POST /v1/projects/{id}/data-subject-requests {subjectUserId,kind,reason}
  GET  /v1/data-subject-requests/{requestId}
  POST /v1/data-subject-requests/{requestId}/execute
  ```
- 权限：项目 `project.member.manage` 或租户 `role.assign`。
- export 执行结果包含该 subject 的 session 元数据（不含 token hash）、平台/项目/应用角色、runtime notifications、相关 audit 摘要；delete 删除 identity_session/runtime_notification/assist.feedback/data_consent 并撤销该用户三类角色分配，写 `auditRetainedForLegalCompliance:true`；withdraw_consent 把 consent 置 withdrawn（缺记录时写 model_training/analytics 撤回）。
- `POST /v1/data-protection/retention/purge`（tenant.manage / role.assign）：按 `loom.data-protection.retention-days`（默认 30）删除过期 identity_session、过期 idempotency_key、过期 runtime_notification、已发布且过老的 outbox_event；不删除不可变 audit_event，返回每表删除数并写 `data.retention_purged` 审计。当前没有持久化的定时任务 runner，需由运维或调度器调用该接口。
- 验证：对 subject ...0007 做 export → completed（sessions/roles/applicationRoles/notifications/auditEvents 计数）；withdraw_consent → completed；delete → 删除 1 session、2 consents、撤销 1 project + 1 application role；旧 token 变 401 AUTH_TOKEN_INVALID，重新登录 404 USER_NOT_FOUND。过期 session 经一次 purge 被删除（identitySessionsDeleted=1）。

### 4. 指标、概览与告警

- 新增 `RequestMetricsFilter`（内存，进程内自启动以来）：总请求、5xx/4xx、状态码分布、平均/最大延迟、Top 20 route。UUID 路径归一为 `{id}`。
- `GET /v1/observability/overview` 返回：
  - request: since, total, serverErrors, clientErrors, errorRate, avg/maxLatencyMs, statusCounts, topRoutes；
  - business: AgentRun 总数/成功率/失败、反馈 helpful 率、评测集 gate 通过率、releases、rollbackCount、open/completed instances、open/overdue tasks、auditEvents、auditSeals、averageTtfvSeconds（requirement 首次创建到项目首次 prod deployment 的平均秒数）；
  - alerts: 计算出的 `HTTP_ERROR_RATE_HIGH`（>=20 请求且 5xx>5%）、`AGENT_RUNS_FAILED`、`EVALUATION_GATE_FAILED`、`RELEASE_ROLLBACK_OCCURRED`、`RUNTIME_TASKS_OVERDUE`、`AUDIT_SEAL_MISMATCH`。
- `GET /v1/observability/alerts` 只返回 alerts。
- 权限：`audit.read`。
- 控制台新增 `/observability` 页面和顶部导航「可观测性」，展示请求/业务指标与告警；错误率/延迟来自当前进程内存，业务指标来自持久化记录。
- 验证：overview 200，19 个请求时 total=19、5xx=0、avg=26.5ms、top route POST demo-sessions；业务 auditEvents/auditSeals 有值；alerts 为空；cookie 代理的 `/observability` 和 `/api/observability/overview` 均 200。
- 边界：告警是实时计算，未接外部 Prometheus/日志平台/值班通知；没有告警确认与静默；请求指标非持久化、重启清零；TTFV 以 requirement 创建到首次 prod deployment 计。

## 第六阶段：规模化治理（v0.21.0）

### 1. 项目记忆：有来源、需确认、可过期、可遗忘

V18 新增 `project_memory` 表与 `memory` API：

```text
GET  /v1/projects/{projectId}/memories?query=&status=&kind=
GET  /v1/projects/{projectId}/memories/context?query=
POST /v1/projects/{projectId}/memories
GET  /v1/project-memories/{memoryId}
PUT  /v1/project-memories/{memoryId}
POST /v1/project-memories/{memoryId}/confirm
POST /v1/project-memories/{memoryId}/expire
DELETE /v1/project-memories/{memoryId}
```

- kind：`decision` / `term` / `constraint`。
- status：`proposed` →（confirm）`confirmed` →（expire/到期）`expired`。
- 每条必填 `sourceRef`（来源）；`expiresAt` 可选。
- 编辑（PUT）会重置为 `proposed` 并清空确认人，必须重新确认；不能通过编辑绕过确认。
- 有效期到期的 confirmed 记忆在 `list/get/context` 时自动标 `expired`，`context` 永不返回 proposed/expired。
- 遗忘（DELETE）物理删除该条记忆并写 `memory.forgotten` 审计（审计只保留 id/kind，不保留内容）。
- list/context 全查询都带 tenant_id + project_id 条件；不能跨租户读取。
- 权限：读取 project.read；提出/编辑/过期/遗忘 artifact.edit 或 project.member.manage；确认需 spec.confirm 或 project.member.manage。
- **集成**：确定性 `RuntimeAssistService.answer` 会把最多 5 条 confirmed 且未过期记忆拼入回答与 citations（`kind=project_memory`），并设置 `content.memoryContextUsed=true`；回答仍标明“不替审批人作决定”。

验证：提案 → proposed（context 0）→ confirm → confirmed（context 1）→ 编辑重置 proposed → 再确认 → expire（context 排除）→ DELETE 204 → GET 404；有效期 1 秒的记忆在到期后 GET 自动变 expired。保留一条 confirmed 约束后，runtime answer 的回答与 citations 同时出现了 `project_memory` 来源。

### 2. 项目 AI 预算、消费台账与并发门禁

V18 新增 `ai_budget_policy`、`ai_spend_ledger`。

```text
GET  /v1/projects/{projectId}/ai-budget
PUT  /v1/projects/{projectId}/ai-budget
GET  /v1/projects/{projectId}/ai-spend?limit=100
POST /v1/projects/{projectId}/ai-budget/adjustments
```

- 预算单位 micros（1,000,000 micros = 1 货币单位）。
- 策略字段：`enabled`、`monthlyBudgetMicros`（默认 10,000,000）、`warningPercent`（默认 80）、`maxConcurrentAgentRuns`（默认 2）、input/output price per million tokens（默认 500,000/1,500,000）。
- 未配置策略 = disabled 不限制；配置后开启预算门禁。
- 模型调用 `POST /v1/model-gateway/invoke` 新增可选 `projectId`：
  - 调用前 `assertCanSpend`：月消费 >= 月预算 → 409 `AI_BUDGET_EXCEEDED`。
  - 成功拿到 usage 后按 `promptTokens*inputPrice + completionTokens*outputPrice` 写 `ai_spend_ledger`（ceil micros），provider/model/trace 关联；audit detail 带 costMicros 与 token 数。
  - 月窗口从当前 UTC 月 1 日开始。未带 projectId 的旧调用不受项目预算约束。
- `AgentRunService.create` 在创建前 `assertAgentConcurrency`：active state（queued/planning/verifying/generating）>= `maxConcurrentAgentRuns` → 409 `AGENT_CONCURRENCY_LIMIT`。
- `GET ai-budget` 返回 policy + summary：usedMicros、remainingMicros、usedPercent、status（disabled/ok/warning/exceeded）、activeAgentRuns、alerts。warningPercent 阈值达到即 `BUDGET_WARNING`，预算用尽/超过 `BUDGET_EXCEEDED`。
- `POST ai-budget/adjustments` 需要 reason，写带正负 amount 的 manual_adjustment 台账与 `ai_budget.adjusted` 审计；用于更正/追加消费记录，不是把预算改大（改预算用 PUT，并写 `ai_budget.updated`）。
- Observability 新增业务指标 `aiSpendMicrosThisMonth`、`aiEnabledProjects`、`aiExceededProjects` 和 `AI_BUDGET_EXCEEDED` 告警。
- 控制台 `/projects/{id}/ai-cost` 显示本月使用/剩余/状态、并发数、消费台账，并允许保存策略和追加审计调整；`/projects/{id}/memories` 提供记忆提案、确认、编辑、过期、遗忘。
- 项目页新增「项目记忆 →」和「AI 成本 →」入口。

验证：模型 stub 返回 usage=500 prompt/300 completion；设预算 1000 micros、价格 1,000,000/2,000,000 → 第 1 次调用成功并记录 1100 micros（status exceeded，alert BUDGET_EXCEEDED），第 2 次 409 `AI_BUDGET_EXCEEDED`；observability alert 列表出现 `AI_BUDGET_EXCEEDED`。PUT 提高预算到 5000 后调用恢复成功；手动 -200 adjustment 后 used=2000；再设预算 1500、-800 adjustment 得 used=1200/80%=warning、`BUDGET_WARNING`。AgentRun：scope 创建 201、第一条 queued 201、第二条 409 `AGENT_CONCURRENCY_LIMIT`，随后取消第一条。

### 3. 当前边界

- 项目记忆没有向量检索/embedding；context 是关键词 like 查询，仍需后续生成器显式使用；目前只有 `answer` 辅助路径自动引用它，其他生成/模型调用尚未自动注入。
- `expires_at` 的分钟/时区使用见字段 API；按 UTC 存储比较。自动到期在读取时触发，不是后台任务。
- 预算并发检查是“count 后 insert”的普通读，不是数据库锁/原子配额；高并发下可能短暂超限，需后续上锁/数据库约束。
- 预算成本只基于 provider usage 的线性 token 计价，未计固定费用、重试、缓存或汇率；无 usage 则成本为 0。
- 手动调整只写消费台账；修改预算本身通过 PUT 审计，未实现多级审批/预算追加审批流。
- 项目预算只能从 model gateway invoke 的 `projectId` 归属；未带 projectId 的自由调用不扣项目预算。
- runtime assistant 的记忆引用依赖现有 `copilot.chat` preview 可用；模型/路由 manualOnly 时整条辅助仍会降级。

### v0.21.1 修复：新建项目后无法进入详情

- 根因：`POST /v1/projects` 只插入 project，没有给创建者写项目级角色。创建者（常见为 tenant `platform_admin`）没有 `project.read`，所以列表能看到新项目，但点进 `/projects/{id}` 被 403 拦下并被服务端当作 notFound。
- 修复：`ProjectService.create` 在同一事务中写入 `project_role_assignment(app_owner)` 并写 `access.role.granted` 审计。
- 修复：V19 迁移回填历史项目的创建者 `app_owner`（只回填从未有 app_owner 行的项目，已有 deliberate revoked 行不复活）。
- 控制台：新建项目成功后直接 `router.push('/projects/{id}')`，不再只 refresh 列表。
- 回归测试：`ProjectServiceTest` 新增，项目创建者 app_owner 授权与审计断言；后端测试数 50 → 51。

### v0.21.2 修复：提交需求报 Resource not found

- 现象与根因：审计员（...0006）能读项目（`project.read`）但没有 `spec.edit`；项目页仍然渲染「提交需求」表单。POST 被 `AccessInterceptor` 按信息隐藏策略返回 404 `RESOURCE_NOT_FOUND` / "Resource not found"，用户无法判断是权限还是资源缺失。
- 后端：若调用者已拥有该项目的 `project.read`，缺少写动作不再伪装成 404，返回 403 `POLICY_DENIED`，detail 为 `Permission denied: required spec.edit`，details.requiredActions=`["spec.edit"]`；无法读项目的调用者仍保持 404 防枚举。
- 控制台：项目页读取 `/v1/access/me?projectId=`；无 `spec.edit` 时不渲染提交需求表单，改显示当前只读角色、所需动作和切换身份入口；无 `change.request` 时也不渲染候选变更表单；不满足读取条件的快捷入口隐藏。
- 防御：`NewRequirementForm` 对 403/404 显示明确提示“需要 spec.edit”；有权限的用户仍自动 `router.push` 到新需求。
- 验证：审计员读取 requirements 200，POST → 403 required spec.edit；管理员 POST → 201；审计员打开项目页看到“当前身份不能提交需求”，管理员仍看到「NEW REQUIREMENT」。后端测试 53。

### v0.21.3 修复：确认 AppSpec 报 `Permission denied: required spec.confirm`

- 审计日志确认：actor ...0002（平台管理员 + app_owner）与 ...0006（auditor）在
  `POST /v1/app-specs/{id}/confirm` 上缺少 `spec.confirm`。这不是接口故障：按
  MVP 角色模型，H1 确认只能由 `business_owner` 执行；app_owner 可编辑规格但不能确认。
- 需求详情页现在读取 `/v1/access/me?projectId=`：
  - 无 `spec.confirm` 时不再显示可点击的「确认 AppSpec（H1）」按钮；
  - 显示 H1 提示：当前角色、需要业务负责人、如何到权限页分配 `business_owner` 再切换身份；
  - 无 `spec.edit` 时 AppSpec 编辑器、澄清回答、附件上传、生成计划入口均改为只读提示。
  - `business_owner` 可只读草稿并点击确认；`app_owner`/builder 可编辑但不能确认。
- AppSpecEditor 增加 `canEdit` / `canConfirm` 属性；确认接口返回 403 时显示明确 H1 提示。
- 演示路径：项目管理员在 `/projects/{id}/access` 给业务负责人（如 demo `...0004`，或单用户演示时给
  `...0002` 自己）分配 `business_owner`，然后到「登录 / 身份」切换到该用户确认。
- 验证：0002 打开含 draft AppSpec 的需求页不再看到确认按钮、看到 H1 说明；auditor 需求页为只读。fresh DB：0002 confirm → 403 spec.confirm；给 ...0004 分配 business_owner 后，先由 0002 回答 3 个澄清并重新生成草稿，再由 ...0004 confirm → 200 confirmed。后端测试仍 53，控制台 build 通过。

### v0.21.4 修复：构建者看不到项目、无法构建工件

- 审计日志：actor ...0003（构建者）在最新项目上 GET project / requirements / artifacts / change-sets 全部 403，缺少 `project.read`。
  根因是构建者只是项目级角色：当前新项目只给创建者发了 `app_owner`，没有给 ...0003 分配 `builder`；
  而 `GET /v1/projects` 以前对任何租户内角色返回全部项目，导致首页看得到、点进去 403。
- 修复：`ProjectService.list()` 现在按 `access.effectiveFor(...).roles()` 过滤，只返回当前身份有项目级角色的项目；
  租户级角色（auditor/platform_admin）仍能看到全部。首页文案明确“项目列表只显示当前身份有权访问的项目”。
- 权限仍是项目级：构建者需要项目管理员在 `/projects/{id}/access` 分配 `builder`，不是放开项目隔离。
- “无法构建工件”的链路原因：构建计划需要 confirmed AppSpec，而 H1 确认属于 business_owner，builder 没有 spec.confirm。
  操作顺序必须是：业务负责人确认 AppSpec → （由 builder）创建生成计划 → 运行计划。
  需求页已按上一版权限提示隐藏不适用按钮；本次对当前演示项目补齐了角色与确认状态。
- 验证（fresh DB + 当前 demo）：builder 分配前项目列表只有自己已有的项目，访问新项目 403；管理员给 builder 分配后，列表包含新项目、详情 200；
  给 business_owner 分配并确认 v7 后，builder `POST /generation-plans` 201、6 个任务 pending，`POST /run` → completed
  (permission/rule/form/process/view_my/view_todo 全 complete)。当前 demo 已补齐 builder ...0003 与 business_owner ...0004 角色，
  v7 AppSpec confirmed，builder 生成计划 completed、产物 6 个。

### v0.21.5 修复：构建者查不到「网络登记」项目数据

- 根因：项目 `网络登记`（01A2A1F4…）只给创建者 ...0002 分配了 app_owner；builder ...0003 在
  `/v1/access/me?projectId=...` 返回 roles=[]，直接 GET requirement / project 被 403 mask。
  项目数据没有丢：网络登记中有 1 条需求（`表单生成编码和名字字段`）与 1 个 draft AppSpec，
  但 0 工件 / 0 ChangeSet / 0 发布 / 0 生成计划。
- 数据修复：已给 ...0003 添加该项目的 `builder` 角色。builder 现在 GET project、requirements、
  requirement、analysis、AppSpec 均 200。
- 权限修复：首页读取 `/v1/access/me`，没有租户级 project.create 或 role.assign 时不再渲染
  「新建项目」表单（之前 builder/business_owner 看到该表单，POST 会 403）；改显示需要什么权限。
- H1 仍属于 business_owner：目前「网络登记」的 AppSpec 仍是 draft，构建者可以查看需求与草稿，
  但生成计划仍需 business_owner 确认（spec.confirm）后由 builder/owner 创建并运行。
- 边界：builder 权限是项目级，不会自动获得所有项目；新项目必须由项目管理员在
  `/projects/{id}/access` 分配 builder。项目列表只展示有活跃角色的项目（v0.21.4 已加）。

### 修复：构建者无法确认 AppSpec 后生成依赖排序工件

- 根因：`PlatformRole.BUILDER` 没有 `spec.confirm`，而 `AccessInterceptor` 对 `POST /v1/app-specs/{appSpecId}/confirm` 只检查 `spec.confirm`。构建者可以编辑并生成 AppSpec 草稿，但需求页 `canConfirm=false` 不渲染「确认 AppSpec（H1）」按钮，生成入口一直停在“确认 AppSpec 后才能生成依赖排序的表单、流程、规则、视图与权限。”；`GenerationPlanService.create` 又要求 AppSpec 已 confirmed，流程形成死路。
- 修复：`spec.confirm` 授予 `builder` 与 `app_owner`（与 `business_owner` 并存），并更新角色描述。构建者现在可在需求页完成：回答澄清 → 生成/编辑草稿 → 确认 AppSpec（H1）→ 创建并运行依赖排序生成计划（permission/rule → form → process → view_my/view_todo）。
- 控制台：H1 权限提示与 403 错误文案更新为“业务负责人、构建者或应用所有者”。
- 测试：`AccessServiceTest` 新增 `spec.confirm` 角色目录与决策断言；`AccessInterceptorPermissionTest` 新增确认路由放行/拒绝用例；后端 76 → 78 个测试。
- 验证（MySQL 8.4 临时库 + seed + 构建者会话）：builder 在新项目 `GET /v1/access/me` 含 `spec.edit` 与 `spec.confirm`；`POST /app-specs/{id}/confirm` → 200 confirmed（confirmedBy 为 builder）；`POST /app-specs/{id}/generation-plans` → 201（6 个任务按 permission/rule → form → process → view 依赖排序）；`POST /generation-plans/{id}/run` → completed，生成 6 个工件；app_owner 可确认，auditor 仍 403 `required spec.confirm`；控制台以 builder 渲染 draft 需求页显示「确认 AppSpec（H1）」且无权限提示，confirmed 页显示「生成计划与工件 →」。

### 修复：创建候选变更的新值（JSON 或纯文本）内容

- 根因：项目页「创建候选变更」表单的“新值（JSON 或纯文本）”硬编码默认值为 `采购付款申请（新）`，在供应商等其他项目里直接提交会把无关的演示标题写入目标工件；同时字段是单行 `<input>`，多行 JSON 无法正常编辑，`JSON.parse` 失败时还会静默退化为纯文本字符串。
- 修复：`NewChangeSetForm` 将新值默认内容清空并改为多行 `textarea`；新增“新值格式”选择（自动识别 / 纯文本 / JSON）：
  - 纯文本：按输入原样作为 JSON 字符串写入；
  - JSON：严格 `JSON.parse`，对象、数组、数字、布尔、null 与带引号字符串均可；
  - 自动识别：以 `{`、`[` 或引号开头的输入按 JSON 严格解析，解析失败会提示错误而不是悄悄当成纯文本；其余按纯文本原样写入，不再把 `123`/`true` 之类纯文本强制转成数字/布尔。
- 验证：`SKIP_INSTALL=1 node scripts/verify.mjs` 通过（后端 78 测试、控制台 typecheck/build、契约门禁）；纯文本/JSON 解析规则与创建接口字段保持一致（`value` 仍为任意 JSON 值）。

### 修复：业务人员在任务中心发起任务

- 根因：任务中心只列出当前身份可处理的待办与未读通知，没有「发起任务」入口；后端也缺少向运行时用户暴露当前发布版本可发起流程与发起表单的接口。业务人员（`runtime_user`，如采购专员 `...0007`）即使持有 `runtime.access`，也无法从控制台创建流程实例。
- 后端：新增 `GET /v1/projects/{projectId}/runtime-processes`（需 `runtime.access`），按与实例创建一致的发布路由解析当前生产版本，返回每个流程的 `processKey`、名称（流程名 → FormDef 标题 → processKey）、`releaseId/version`、开始节点、首个可达用户任务及 `formRef`、发布快照 FormDef 与分配角色；无 active release 时回退到项目当前已接受的草稿工件（见下节「运行用户在未发布项目发起任务」）。`POST /v1/projects/{projectId}/instances` 在自动启动前用发布快照校验首个用户任务的表单，校验失败 422 `FORM_VALIDATION_FAILED`（不插入实例、不创建任务）。
- 控制台：任务中心新增「发起任务」与「我发起的任务」面板；新增 `/projects/{projectId}/tasks/new?processKey=...` 发起表单页（`StartTaskForm`），提交后跳回任务中心并提示已发起；运行中的实例可由发起人撤回（`WithdrawInstanceButton`）。`GET /v1/auth/me` 用于识别「我发起的任务」。
- 契约：OpenAPI 新增 `/v1/projects/{projectId}/runtime-processes` 与 `StartableProcessView`，重新生成类型并接受（160 → 161 operations）。
- 测试：新增 `ProcessInstanceServiceTest`（可发起流程目录、无 active release 返回空、无效发起表单被拒且不落库、有效发起后校验并调用 `runtime.start`）；`AccessInterceptorPermissionTest` 新增可发起流程路由放行/拒绝用例；后端测试 85 个（新增 6 个用例）。
- 验证（MySQL 8.4 临时库 + seed + 构建者/业务人员/部门经理会话）：管理员创建发布 v1 并设为 active release 后，业务人员 `GET /runtime-processes` 返回 `expense.purchase`「采购付款申请」（formRef `form.expense.purchase`，2 个字段，首位处理 `manager_approval` / `role.department_manager`）；缺字段提交 → 422 `FORM_VALIDATION_FAILED` 且实例数为 0；有效提交 → 201 running、`initiatorId=...0007`、`requiresGm=true`，部门经理待办出现 `manager_approval`；发起人撤回 → 204 cancelled；builder 无 `runtime.access` 被 403 `POLICY_DENIED` 拒绝。`next start` 以 `...0007` 渲染任务中心含「发起任务」「采购付款申请」「我发起的任务」「运行中」「撤回」，发起页含「付款金额」「费用类型」「发起任务」，经 `/api/projects/{id}/instances` 代理提交 201；`SKIP_INSTALL=1 node scripts/verify.mjs` 通过。

### 修复：运行用户在未发布项目无法发起任务

- 根因：可发起流程目录与实例创建只按 `release` 路由取 active release。实际运行环境三个项目（采购付款申请（演示）、供应商管理、员工请假申请）均未创建 release/deployment（`active_release_id` 为 NULL），`GET /runtime-processes` 返回空数组，运行用户（`...0003`，持有 `runtime_user` 等项目角色）任务中心显示「当前没有可发起的流程」，无法发起任务。
- 修复：无 active release（`NO_ACTIVE_RELEASE` / `NO_ACTIVE_ROUTE`）时回退到项目当前已接受的草稿工件：
  - `RuntimeDefinitionService.loadDraft(tenantId, projectId, processKey)` 从 `artifact` join `artifact_revision` 当前版本组装运行快照（`releaseId=null`、`releaseVersion=0`），不缓存；
  - `listStartableProcesses` 回退 `listDraftProcesses`：列出含开始事件与首个用户任务的草稿流程，返回 `releaseId/releaseVersion=null`；
  - `create` 在无 release 时允许自动启动（显式指定 `currentNodeId` 仍要求 active release），实例与任务写 `release_id=NULL`、`release_version=NULL`，审计 `instance.started` 标 `draft=true`；
  - `ProcessRuntimeService` 的 `detail/decide/start/createTask` 在实例无 release 时用 `loadDraft` 取定义；有 active release 时行为不变，仍严格按发布快照运行。
- 契约：`StartableProcessView` 的 `releaseId` / `releaseVersion` 改为可空（`type: [string, "null"]` / `[integer, "null"]`），`required` 只保留 `processKey`、`name`。
- 控制台：任务中心与发起页对未发布流程显示「草稿运行（未发布）」，空状态与说明文案改为“项目需要已生成或已接受的流程定义（含开始事件与首个用户任务）”；发起表单来自当前已接受的 FormDef。
- 测试：`ProcessInstanceServiceTest` 新增无 active release 回退草稿目录、无工件返回空、草稿发起（`releaseId/releaseVersion` 为空且走 `loadDraft`）；`RuntimeDefinitionServiceTest` 新增 `loadDraft` 快照用例；后端 85 → 88 个测试。
- 验证（运行中的 `docker compose` 环境 + 运行用户 `...0003`）：重建 control/console 镜像后，三个项目 `GET /runtime-processes` 均返回草稿流程（员工请假 `leave.approval`「请假申请」、`manager_approval`、`role.approver`）；缺必填字段 → 422 `FORM_VALIDATION_FAILED`；有效提交 → 201 running、`releaseId/releaseVersion` 缺省、`initiatorId=...0003`，`runtime_task` 分配给 `role.approver` 且 `release_id=NULL`，审计 `{"draft":true}`；发起人撤回 → 204 cancelled；控制台 `/projects/{id}/tasks` 与 `/tasks/new?processKey=leave.approval` 以 `...0003` 渲染出「发起任务」「请假申请」「草稿运行」「请假类型」「开始日期」，经 `/api/projects/{id}/instances` 代理提交 201。

### 修复：发布与审批流程无法在控制台完成

- 根因：后端发布/审批 API 完整，但控制台缺少关键操作入口——`/projects/{id}/releases` 没有创建发布包表单，`/releases/{releaseId}` 只能运行 preflight 与申请/审批 H3，没有 dev/staging/prod 晋升与回滚按钮。因此「申请 H3 发布审批」必然返回 409 `PROMOTION_ORDER`（要求已有 active staging），生产 promote/rollback 只能手工调 API；同时新生成项目没有 TestCase，preflight 的 `P0_TEST_RESULTS` / `G5_P0_COVERAGE` 阻塞在控制台无法处理，缺少 `release_approver` 时也没有指引。
- 修复：
  - 控制台 `/projects/{id}/releases` 新增「创建发布包」表单（发布说明、回滚方案），提交 `POST /v1/projects/{id}/releases` 后跳转详情；列表展示各 release 的部署环境/状态与当前生产生效版本；无 `release.request` 时显示只读说明。
  - `/releases/{releaseId}` 用 `ReleaseWorkflowPanel` 取代原 `ReleaseApprovalPanel`：流程状态摘要（dev/staging/preflight/H3/prod）、运行发布前检查、测试类 blocker 一键「生成并运行测试用例」并自动重跑 preflight、部署到 dev / staging、申请 H3 审批、通过/驳回（仅 `release.approve` 且非申请人显示按钮，否则提示切换账号）、通过后生产发布/灰度发布（流量百分比，携带 approvalId + approvedBy 一次性消费）、生产版本流量调整与回滚（沿用已记录审批人）；blocker 行内给出处理入口（未审候选变更 → 项目页，缺少 release_approver → 权限页，需平台管理员分配）；页面同时展示环境部署记录。
  - 后端 preflight `RELEASE_APPROVER_PRESENT` 阻塞文案补充处理指引。
- 测试：后端 88 个测试保持通过；`npm run typecheck` 与 `next build` 通过。
- 验证（MySQL 8.4 临时库 + seed + `next start`）：通过控制台代理以管理员 `...0002` 创建发布包 → preflight passed → 部署 dev/staging → 申请 H3 → `...0005`（release_approver）通过 → 生产发布 100% → `activeReleaseId` 指向新版本 → 回滚恢复到上一生产版本 v2，全程 200/201；`/projects/{id}/releases` 渲染「创建发布包」「发布说明」「回滚方案」「生产生效版本」；`/releases/{blocked}` 渲染「发布前检查有 … 个阻塞项」「生成并运行测试用例」；`/releases/{active}` 渲染「当前生产版本」「更新流量」。实际运行环境重建镜像后 `...0003` 打开员工请假项目 `/projects/{id}/releases` 可见「创建发布包」表单。

### 修复：过期候选变更无法处理导致发布前检查卡在 OPEN_ATOMIC_GROUPS

- 根因：项目草稿继续推进（apply 新变更）后，历史遗留的 `open` / `in_review` ChangeSet 的 `base_revision` 落后于当前 `project.draft_revision`。这类 ChangeSet 的 `validate` 与 `apply` 都会返回 409 `VALIDATION_STALE`，而系统没有拒绝/放弃入口；preflight 的 `OPEN_ATOMIC_GROUPS` 又无条件统计所有 open/in_review ChangeSet，于是发布前检查永久提示 `unreviewed ChangeSets remain: 1`，用户无法处理。实际运行库中员工请假项目的 `01a2a724…`（in_review，base rev 1，当前草稿 rev 4）正是这种情况。
- 修复：
  - 后端新增 `POST /v1/change-sets/{changeSetId}/reject`（需 `change.accept.r1r2`）：仅允许 `open` / `in_review`，把所有原子组与操作置为 `rejected`、ChangeSet 状态置 `rejected` 并记录 `reviewed_by/reviewed_at`，写审计 `changeset.rejected`（detail 含可选 `reason`、`stale`、`baseRevision`、`draftRevision`），不修改任何工件；其他状态返回 409 `INVALID_STATE`。
  - `ChangeSetDetail` 新增 `projectDraftRevision`（repository 查询 join `project`），控制台据此识别过期状态。
  - preflight `OPEN_ATOMIC_GROUPS` 只阻塞 base 等于当前草稿的未审 ChangeSet（消息给出短 id 和处理指引）；过期遗留 ChangeSet 不再阻塞，消息提示可在项目页拒绝清理；`BLOCKED_VALIDATION` 同样只看当前草稿的未审 ChangeSet。
  - 控制台：`/projects/{id}` 候选变更行显示 `base rev X / 当前草稿 rev Y` 与「已过期，打开后可拒绝（放弃）」；`/change-sets/{id}` 显示过期提示，禁用 validate/apply，并提供「拒绝原因（可选）」与「拒绝（放弃）过期候选变更」按钮（非过期时按钮为「拒绝候选变更」）；`ChangeSetActions` 提交后刷新状态。
  - 契约：新增 `/v1/change-sets/{changeSetId}/reject`（162 operations），`ChangeSetDetail` 增加必填 `projectDraftRevision`，新增 `RejectChangeSetRequest`。
- 测试：新增 `ChangeSetServiceTest`（拒绝过期 in_review 写入组决策/审计、空白原因归一为 null、非 open/in_review 返回 409 `INVALID_STATE` 且不写审计）；后端 88 → 91 个测试全部通过。
- 验证（MySQL 8.4 临时库 + seed + `next start`）：演示项目在 base 0 = draft 0 时 preflight 的 `OPEN_ATOMIC_GROUPS` 为 blocker 且消息列出 `019b1000`；把草稿推进到 rev 1 后 validate 返回 409 `VALIDATION_STALE`，preflight 变为 passed 并提示 `1 superseded ChangeSet(s) can be rejected on the project page`；`...0007`（runtime_user）调用 reject 被拒绝，`...0002`（app_owner）reject 返回 200 `rejected`、原子组 `rejected`、审计 `changeset.rejected` 含 `stale:true` 与原因，preflight 变为 `all ChangeSets are decided`，重复 reject 返回 409 `INVALID_STATE`。控制台 `/projects/{id}` 渲染「已过期，打开后可拒绝（放弃）」，过期 ChangeSet 详情页渲染「已过期」「无法再 validate / apply」「拒绝（放弃）过期候选变更」，validate/apply 按钮为 disabled；经 `/api/change-sets/{id}/reject` 代理拒绝返回 200，刷新后状态 `rejected` 且不再显示拒绝按钮。

### 修复：平台管理员无法打开项目权限页分配 release_approver

- 根因：发布前检查的 `RELEASE_APPROVER_PRESENT` 提示「需平台管理员在项目权限页分配 release_approver」，但 `platform_admin` 角色没有 `project.read`，`GET /v1/projects/{projectId}` 返回 403 `POLICY_DENIED`；控制台 `/projects/{id}/access` 页面首个请求失败直接 `notFound()`（Next 流式返回 200 带 404 UI），且工作台项目行没有权限页入口。因此平台管理员（如 `...0002`）根本无法打开员工请假/供应商项目的权限页完成分配。另外权限页的用户 ID 是自由文本输入，且应用所有者尝试授予 `release_approver` 时只会得到 `GRANT_EXCEEDS_ACTOR` 403。
- 修复：
  - 后端 `AccessInterceptor`：`GET /v1/projects/{projectId}` 允许 `project.read` 或 `role.assign`（平台管理员可读项目头部以进入权限页；`/v1/access/*` 仍由 `AccessService` 校验，平台管理员不会获得项目工件读取或发布审批权）。
  - 控制台工作台项目行对 `role.assign` 身份新增「权限 →」快捷入口；项目页对无 `project.read` 但有 `role.assign` 的平台管理员显示提示（不再显示误导性的需求接口 403 警告），并保留「平台角色与权限 →」入口。
  - 权限页 `RoleAssignmentPanel` 接入演示身份列表：用户 ID 改为下拉（`…0004 · release_approver` 等，非演示环境回退文本输入）；按当前 `EffectiveAccess` 禁用不可授予的角色（应用所有者看到 `release_approver` 为禁用并标注「需平台管理员」）并给出原因；无 `role.assign` / `project.member.manage` 时显示只读提示；项目缺少 `release_approver` 时显示阻塞提示与「分配发布审批人（…0005）」快捷按钮（仅平台管理员可点）；授权/撤销后显示结果消息。
- 测试：`AccessInterceptorPermissionTest` 新增平台管理员（`role.assign`）可读项目头部、以及无 `project.read`/`role.assign` 仍返回 403 `POLICY_DENIED` 两个用例；后端 91 → 93 个测试全部通过。
- 验证（运行环境，重建并重启 control/console 镜像）：`...0002`（platform_admin）`GET /v1/projects/{员工请假}` 由 403 变为 200；`/projects/{员工请假}/access` 与 `/projects/{供应商}/access` 均正常渲染（不再 404）；员工请假权限页显示已分配 `release_approver = …0005`，供应商权限页显示「当前项目还没有发布审批人」与「分配发布审批人（…0005）」；`...0003`（app_owner）打开供应商权限页看到「请切换为平台管理员身份后分配」且 `release_approver` 选项 disabled。经控制台代理 `/api/access/assignments` 以 `...0002` 给供应商项目分配 `...0005` 返回 204，刷新后提示消失且分配列表出现 `release_approver`；撤销返回 204 后提示恢复。员工请假项目重新运行 preflight 后 `RELEASE_APPROVER_PRESENT` 通过，整体状态 `passed`。

### 修复：发起新任务后审批人为发起人时待办任务无数据

- 根因：生成流程的首个审批节点把 userTask 分配给应用角色（如 `role.approver`），但项目里没有任何用户在 `application_role_assignment` 中持有该角色，且控制台没有运行时角色分配入口。`listProjectTasks(mine=true)` 只返回 `assignee_user_id == 当前身份` 或当前身份持有 `assignee_role_id` 的任务，因此新发起的任务对所有人不可见，任务中心「待办任务」为 0 个。运行环境中供应商管理项目的 `process.supplier` rev 1（`role.approver`）在 02:44:36 发起的任务、员工请假项目的 `leave.approval` 在 02:41:51 发起的任务都是这种孤儿待办；用户把供应商流程审批节点改成 `assignment.kind=initiator`（rev 2）后，已创建的任务仍停留在 `role.approver`，待办依然为空。
- 修复：
  - 后端 `ProcessRuntimeService.createTask`：当 userTask 配置为 `assignment.kind=role`、且项目内没有任何未撤销用户持有该应用角色时，任务回退为 `assignee_kind=initiator`、`assignee_user_id=流程发起人`、`assignee_role_id=NULL`；待办通知改投发起人，审计 `runtime.task_created` 记录 `configuredAssigneeKind/configuredRoleId/fallback=role_unassigned_to_initiator`。角色有持有人时仍按角色分配；显式 `kind=initiator` / `kind=user` 行为不变。
  - `ProcessInstanceService` 可发起流程 `StartableProcessView` 新增 `assigneeKind`（`role/user/initiator`，与运行时回退后的实际分配一致）；角色无人持有时 `assigneeRoleId` 为空、`assigneeKind=initiator`。
  - V21 迁移 `V21__fallback_unassigned_role_tasks_to_initiator.sql` 回填历史孤儿待办：`open` 且分配给无人持有应用角色的任务改为发起人办理，对应未读 `task_assigned` 通知改投发起人；有持有人的角色任务与非 open 任务不变。
  - 控制台任务中心：可发起流程行显示「首位处理：审批处理（发起人）」；待办行对 `initiator` 分配显示「发起人」；空状态说明补充「审批节点分配给应用角色但项目内无人持有时，会自动交给发起人办理」。
  - 契约：`StartableProcessView` 新增可空 `assigneeKind`（`role|user|initiator|null`），重新生成类型并接受（162 operations / 156 schemas）。
- 测试：新增 `ProcessRuntimeServiceTest`（角色无人持有回退发起人并写审计 fallback、角色有持有人保持 role 分配）；`ProcessInstanceServiceTest` 新增角色无人持有返回 `assigneeKind=initiator` 用例并调整草稿回退用例；后端 93 → 96 个测试全部通过。
- 验证（运行中的 `docker compose` 环境，重建 control/console 镜像）：Flyway 升到 V21，供应商管理 02:44:36 与员工请假 02:41:51 的两个孤儿待办由 `role.approver` 回填为发起人 `...0003`，`...0003` 在任务中心两个项目「待办任务」各显示 1 个，可发起流程显示「首位处理：审批处理（发起人）」，未读通知改投 `...0003`；以 `...0003` 在员工请假项目新发起任务（流程仍配置 `role.approver`、无人持有）→ 201，任务 `assignee_kind=initiator`、`assignee_user_id=...0003`，审计含 `fallback=role_unassigned_to_initiator`，任务详情 `allowedActions=[approve,reject,transfer]`；临时授予 `role.approver` 后 `GET /runtime-processes` 返回 `assigneeRoleId=role.approver, assigneeKind=role`，新发起任务按 `role.approver` 分配，撤销角色后恢复回退；控制台 `/projects/{id}/tasks` 渲染「待办任务 1 个」「首位处理：审批处理（发起人）」。`SKIP_INSTALL=1 node scripts/verify.mjs` 通过（后端 96 tests、console typecheck/build、contracts、compose config）。

### 任务中心列表翻页

- 控制台任务中心「待办任务」「未读通知」「我发起的任务」三个列表改为分页展示，每页最多 10 条；新增服务端组件 `components/Pagination.tsx`（`PAGE_SIZE = 10`、`pageOf` 页码收敛、`pageSlice` 切片）。
- 翻页通过 URL 查询参数 `tasksPage` / `notificationsPage` / `instancesPage` 实现（服务端渲染，不依赖浏览器 JS）：三个列表页码互相独立，翻页链接保留其他列表的当前页码与 `started` 提示参数；非法页码（如 `abc`）回退到第 1 页，超出总页数（如 `99`）收敛到最后一页；列表总数 ≤ 10 时不渲染翻页条。
- 面板标题右侧仍显示总数（如「待办任务 12 个」「未读通知 16 条」），翻页条显示「第 x / y 页 · 共 n 条 · 每页 10 条」与上一页 / 页码 / 下一页；未读通知不再固定截断前 8 条。
- 验证（重建 console 镜像后）：在员工请假项目临时插入 12 条 open 待办、12 条未读通知、12 个实例（发起人 `...0003`），任务中心第 1 页各列表显示 10 条、翻页条为「第 1 / 2 页」（总数 12 / 16 / 20），`?tasksPage=2` 显示剩余 2 条、`?notificationsPage=2` 显示 6 条、`?instancesPage=2` 显示 10 条，三个参数组合翻页互不影响，`?tasksPage=99` 收敛到第 2 页且链接归一化为 `tasksPage=2`，`?tasksPage=abc` 回退第 1 页；验证数据已清理，正常数据（总数 ≤ 10）不显示翻页条。`SKIP_INSTALL=1 node scripts/verify.mjs` 通过。

### 我发起的任务可查看表单信息与流程

- 后端：`ProcessInstanceService.detail` + `GET /v1/instances/{instanceId}/detail`（`InstanceDetailView`）返回实例、`processName`、绑定的 `process` 定义、`forms`（流程中各 userTask 引用的 FormDef，去重，含 formRef/title/form）、`canWithdraw`、全部 `tasks` 与 `timeline`；发布/草稿快照缺失时降级为 `process=null`、`forms=[]`，仍返回实例数据、任务与时间线。契约新增 `ProcessInstanceDetailView` / `ProcessInstanceFormView` 并接受（163 operations）。
- 控制台：新增 `/instances/[instanceId]` 实例详情页，只读展示「表单信息」（字段标签、必填 `*`、提交值、表单外数据、流程变量）、「流程信息」（按连线广度优先排列的节点链与状态：已完成/进行中/已驳回/已取消/未到达，节点分配方式、formRef、条件连线、SLA timer）、任务列表与流转记录；运行中且 `canWithdraw` 时显示撤回按钮。「我发起的任务」每行新增「查看表单与流程 →」入口且标题可点，任务详情页的实例号也链接到该页。
- 测试：`ProcessInstanceServiceTest` 新增 2 例（绑定快照的详情返回、快照缺失降级）；后端 96 → 98 个测试全部通过。
- 验证（运行环境实测）：`...0003` 的供应商实例 `01a2ab16-…`（running，`supplier.approval`，表单 `form.supplier`「采购付款申请（新）」4 字段）详情页渲染表单值 1/2/3/4、节点链 start(已开始) → 审批处理(进行中，发起人) → end(未到达)、待办任务与截止时间、可撤回；请假实例 `01a2abf2-…`（cancelled，时间线「撤回」）与 `01a2abf1-…`（rejected，节点「已驳回」）无撤回按钮；已完成实例 `01a2ab13-…` 三节点均「已完成」；任务中心 3 条「我发起的任务」均带「查看表单与流程 →」链接，任务详情页实例号可跳转；`SKIP_INSTALL=1 node scripts/verify.mjs` 通过（backend / console typecheck+build / contracts / compose config）。（注：本次 control 镜像因 Docker 构建阶段访问 Maven/Gradle 插件仓库 TLS 失败，改用本地 `--offline bootJar` 产物构建同款运行时镜像。）

### 任务中心「我的申请」按视图渲染（分页每页 10 条）

- 后端：新增 `RuntimeViewService` + `GET /v1/projects/{projectId}/runtime-views/my-applications`（`AccessInterceptor` 要求 `runtime.access`）。解析项目当前已接受的「我的申请」`ViewDef`（优先 `artifactKey` 以 `.my` 结尾且标题含「我的申请」，其次标题匹配，最后 `kind=workbench`；缺失返回 404 `RUNTIME_VIEW_NOT_FOUND`）；按 `roleBindings` 与当前身份的应用角色（`AccessService.applicationRoles`）解析生效角色（无匹配时取 `isDefault` 绑定），合并 `PermissionPolicy` 该角色 grant 的 `fieldRules`：`access=none` 的列不返回并记入 `hiddenFields`，带 `mask` 的列值以掩码返回并记入行 `maskedFields`。行数据为 `initiator_id = 当前身份` 的 `process_instance`，按视图列 `fieldRef → FormDef 字段 key → data_json[key]` 映射；`processName` 取 ProcessDef `name`，为空时回退首个 userTask 的 FormDef 标题。筛选按视图 `filters`（`select`/`date` 精确匹配、`text` 包含匹配，`select` 返回去重选项），排序默认取视图 `sort`，查询参数 `sort` 仅接受 `sortable` 列（金额/数字按数值比较），分页 `pageSize` 上限 10（越界收敛到末页）。契约新增路径与 `MyApplicationsView` / `RuntimeViewColumn` / `RuntimeViewFilter` / `RuntimeViewAction` / `RuntimeViewRow`（164 operations）。
- 控制台：新增 `/projects/[projectId]/tasks/applications` 页面（服务端渲染）：表头为「申请 + 视图列（可排序列显示 ↕/↑/↓ 链接）+ 状态 + 发起时间 + 操作」，单元格按列 `format` 展示（amount 千分位金额、badge 徽标、date 原样），脱敏值以斜体提示；筛选表单、`Pagination` 翻页条（每页 10 条，保留筛选与排序参数）、空状态、按权限隐藏列说明；行操作来自视图 `rowActions`（`openDetail` → 实例详情页）与运行中实例的撤回按钮。任务中心「我发起的任务」面板新增「视图版『我的申请』 →」入口。
- 测试：新增 `RuntimeViewServiceTest` 6 例（角色字段规则隐藏/脱敏列与值、每页最多 10 条与页码/页大小收敛、视图默认排序与仅接受可排序列覆盖、select/text 筛选与总数重算、无应用角色时回退默认绑定、缺少视图 404）；`AccessInterceptorPermissionTest` 新增 2 例（`runtime-views` 路由放行/拒绝）。后端 98 → 106 个测试全部通过；`SKIP_INSTALL=1 node scripts/verify.mjs` PASSED（backend / console typecheck+build / contracts 164 operations / compose config）。
- 验证（运行环境，重建 control/console 镜像后以 `...0003` 实测）：员工请假项目 `GET /runtime-views/my-applications` 返回 `view.leave.my`「我的申请」`role.applicant`、2 列、`total=19`、`pageSize=10`、`totalPages=2`，第 1 页 10 行、`?page=2` 9 行、`?page=99&pageSize=50` 收敛到第 2 页且 `pageSize=10`、`?sort=field.startDate&dir=asc` 日期升序、不可排序列 `sort` 被忽略；供应商项目返回 `view.supplier.my` 4 列 3 行；演示项目 0 行渲染空状态；审计员 `...0006` 访问被拒（403）。临时给视图加 `filter.leaveType` select 筛选后：选项去重（`111/12/22/.../年假/病假`），`?filter.leaveType=5` 仅 3 行且全为 5，验证后已还原视图内容。控制台页面第 1 页 10 行、第 2 页 9 行，翻页条「第 1 / 2 页 · 每页 10 条」，排序链接与「当前排序 field.startDate（升序）」正确，任务中心出现「视图版『我的申请』 →」入口。



### 任务中心「我的申请」替换「我发起的任务」

- 控制台重构：抽出 `lib/my-applications.ts`（`MyApplicationsView` 等类型、`buildViewQuery`、`loadMyApplications`）与 `components/MyApplicationsPanel.tsx`（视图面板：筛选表单、视图列表格、`Pagination` 翻页条、空状态、按权限隐藏列说明），任务中心 `/projects/{id}/tasks` 与独立页面 `/projects/{id}/tasks/applications` 共用。
- 任务中心：原「我发起的任务」面板（读取 `/v1/projects/{id}/instances` + `/v1/auth/me` 过滤）整段替换为「我的申请」视图面板；页码参数为 `myPage`（独立页面仍用 `page`），翻页/排序/筛选链接保留其他列表的 `tasksPage` / `notificationsPage` / `started`，待办与通知翻页链接也保留归一化后的 `myPage`；发起成功提示改为「可在下方『我的申请』查看进度或撤回」；面板右上角保留「独立页面打开 →」入口与总数。后端与契约无改动。
- 验证：`SKIP_INSTALL=1 node scripts/verify.mjs` PASSED（backend 110 tests / console typecheck+build / contracts / compose config）；重建 console 镜像后以 `...0003` 实测——员工请假任务中心不再出现「我发起的任务」，显示「我的申请」表格：第 1 页 10 行（10 个「打开申请」、9 个「撤回」）、`?myPage=2` 9 行（1 个「撤回」），翻页条「第 1 / 2 页 · 每页 10 条」，`?myPage=2&tasksPage=1&started=1` 同时保留 `started` 提示且排序链接为 `?tasksPage=1&started=1&sort=field.startDate&dir=asc`；演示项目 0 行时显示空状态；独立页面 `?page=2` 仍为 9 行。
### 修复：视图设计器提交候选变更报 `An unexpected error occurred`

- 根因：并非视图设计器或变更集接口逻辑缺陷，而是 Docker 虚拟磁盘写满（56G/59G，100%）。MySQL 无法继续扩展表空间，`insert into control.change_operation ...` 报 `The table 'change_operation' is full`（MySQL 1114），未处理异常被 `ProblemDetailsAdvisor` 统一映射为 500 `INTERNAL_ERROR` / `An unexpected error occurred`，视图设计器把 `detail` 直接展示为错误提示。失败事务已整体回滚，没有留下孤儿 `change_set`（`orphan=0`）。
- 环境修复：清理 Docker 构建缓存（`docker builder prune -af`，约 15GB）与悬空旧镜像（`docker image prune -f`，约 19.6GB）；虚拟磁盘占用从 56G 降到 30G（剩余 27G）。MySQL 数据目录与 binlog 仅约 250MB，业务数据未受影响。
- 错误可诊断性：`ProblemDetailsAdvisor.unexpected` 现在会沿异常链查找 `SQLException` 的 errorCode 并返回可操作的问题详情——1114（表满）/1021（磁盘满）/3（写文件失败）→ 503 `DATABASE_STORAGE_FULL`「数据库存储空间不足（MySQL 1114），请清理磁盘空间后重试」；1205（锁等待超时）/1213（死锁）→ 503 `DATABASE_LOCK_TIMEOUT`；1040/1041（连接数/内存）→ 503 `DATABASE_UNAVAILABLE`；其余仍为 500 `INTERNAL_ERROR`。视图设计器会直接展示新的 `detail`。
- 测试：新增 `ProblemDetailsAdvisorTest` 4 例（表满 503、锁超时 503、通用异常仍 500、`ApiException` 不被改写）；后端 106 → 110 个测试全部通过；`SKIP_INSTALL=1 node scripts/verify.mjs` PASSED。

### 任务中心改为 Tab 形式且待办任务由视图设计器驱动

- 需求：任务中心的「我的申请」和「待办任务」改为 tab 切换；「待办任务」也由视图设计器的 `ViewDef` 驱动渲染。
- 后端：`RuntimeViewService` 新增 `openTasks(projectId, page, pageSize, sort, dir, params)`（并重构出 `loadViewModel` / `filterSortPage` 供两个视图共用）：
  - 视图解析优先 `artifactKey` 以 `.todo` 结尾的「待我审批」`ViewDef`（如 `view.leave.todo`，`kind=workbench`），其次标题含「待我审批」/「待办」或 `kind=workbench` 的视图；缺失返回 404 `RUNTIME_VIEW_NOT_FOUND`。列、筛选器、排序、行操作、`roleBindings` 与 `PermissionPolicy` 字段规则（`none` 隐藏列、`mask` 脱敏展示值）与「我的申请」完全同一套语义；筛选、下拉选项与排序使用未脱敏原始值（`rawValues`），页面展示掩码值。
  - 行数据来自 `runtime_task`（`status='open'`，按 `due_at` 空值靠后、截止时间升序、创建时间升序），在 Java 内按与 `ProcessRuntimeService.canAct` 一致的可见性过滤（`assignee_user_id == 当前身份`，或 `assignee_user_id` 为空且 `assignee_role_id` 属于当前身份持有的应用角色），输出 `OpenTaskRowView`（taskId、title、nodeId、受理人信息、status、instanceStatus、processKey/processName、dueAt、overdue、values、maskedFields）。分页 `pageSize` 上限 10，页码收敛。
  - 新端点 `GET /v1/projects/{projectId}/runtime-views/open-tasks`（`RuntimeViewController`；`AccessInterceptor` 的 `runtime-views` 前缀规则要求 `runtime.access`，无需额外配置）。
- 契约：OpenAPI 新增 `/runtime-views/open-tasks` 与 `OpenTaskRow` / `OpenTasksView` schema，generate + accept 后 `contract-lock.json` 为 **165 operations**（diff 仅 ADDED）。
- 控制台：
  - 抽出通用视图列表组件 `components/ViewListPanel.tsx`（筛选表单、可排序表头、行操作 `openDetail`、脱敏单元格、`Pagination`、空状态与视图来源说明），`MyApplicationsPanel.tsx` 改为适配器，新增 `OpenTasksPanel.tsx`（主列「待办事项」、时间列「截止时间」与逾期 pill，链接到 `/tasks/{taskId}`）。
  - `/projects/{id}/tasks` 改为两个 tab（`?tab=todo` 默认「待办任务」、`?tab=mine`「我的申请」），各自显示接口返回的总数徽标；页码参数分别为 `tasksPage` 与 `myPage`，切换 tab、翻页、排序、筛选都保留另一列表的页码与 `notificationsPage` / `started` 参数；「我的申请」tab 右上角保留「独立页面打开 →」链接；「未读通知」独立面板放在 tab 面板下方（仍按 `notificationsPage` 分页）。
  - `lib/my-applications.ts` 增加 `OpenTaskRow` / `OpenTasksView` 类型与 `loadOpenTasks`；`app/globals.css` 新增 `.task-tabs` / `.task-tab` / `.task-tab-count` 样式。
- 测试与验证：`RuntimeViewServiceTest` 新增 4 例（todo 视图列与可处理任务过滤、每页最多 10 条与视图默认排序下脱敏值展示但按原值排序、select 筛选、缺少 todo 视图 404），该测试类 10/10 通过；后端 **110 → 114 tests** 全绿，`SKIP_INSTALL=1 node scripts/verify.mjs` PASSED（backend / console typecheck+build / contracts 165 operations / compose config）。
- 运行环境实测（已重建重启 control/console 镜像，`...0003` 身份）：员工请假项目 `view.leave.todo` 返回列「请假类型/开始日期」、10 条当前身份可处理待办，默认页 `aria-selected` 在「待办任务 10」，切到 `?tab=mine` 后选中「我的申请 19」并显示我的申请表格；供应商项目 `view.supplier.todo` 1 条待办、4 条我的申请；演示项目 `view.application.todo` 0 条时显示空状态，未读通知面板始终正常渲染。
- 验证：清理磁盘后经控制台 `/api` 代理复测视图设计器完整链路——`POST /api/engine-adapters/view/validate` valid、`POST /api/projects/{id}/change-sets` 202、`POST /api/change-sets/{id}/validate` 202 passed → `in_review`；测试候选已拒绝清理。重建 control 镜像（本地 `bootJar` 产物）并重启后再次冒烟通过，后端日志无新增未处理异常。

### 低代码工作台增加「我的待办视图设计器」

- 需求：低代码工作台增加「我的待办视图设计器」。此前工作台只有一个笼统的「视图设计」面板且 `first("view")` 只取第一个视图工件，没有针对「待办任务」tab 的专属设计入口。
- 槽位解析：新增 `apps/console/lib/view-slots.ts`（纯函数，与服务端 `RuntimeViewService` 优先级一致）——`resolveTodoViewSlot`（`.todo` 后缀 → 标题含「待我审批 / 待办」（涵盖「我的待办」）→ `workbench` 类型且非 `.my`）、`resolveMyViewSlot`（`.my` / 标题「我的申请」优先，兜底 workbench 时排除 `.todo`）、`viewSceneFor`（`?scene=todo|my` 显式指定优先，否则按工件 key 与标题自动识别 `todo` / `my` / `generic`）。
- 低代码工作台 `/projects/{projectId}/studio`：原单一视图面板升级为「视图设计器」面板，并排展示 **我的申请视图设计器** 与 **我的待办视图设计器** 两张卡片：各自显示视图标题、`artifactKey · rev`、`kind`、列标签预览（最多 8 个标签，超出显示 +N）、筛选/排序/行操作/角色绑定数量、「打开我的待办（申请）视图设计器 →」（`/designer/views/{id}?scene=todo|my`）与「查看运行效果 →」（`/projects/{id}/tasks?tab=todo|mine`）；其余视图工件（如 `view.expense.list`）列在下方保持可达。
- 视图设计器 `/designer/views/{artifactId}`：
  - 支持可选查询参数 `scene` 并自动识别场景：待办场景下面包屑与 `h1` 显示「我的待办视图设计器」，显示「我的待办视图布局说明」（固定首列「待办事项」、尾部「状态 / 截止时间（逾期标记）」，中间视图列取实例表单字段，`openDetail` 跳 `/tasks/{taskId}`）。
  - `ViewDesigner` 新增 `scene` prop：工具栏显示场景 pill 与「应用待办推荐预设」按钮（设为 `kind=workbench`、补齐或规范化 `openDetail` 行操作文案为「处理待办」、补齐兜底默认角色绑定，仅修改本地草稿，仍需提交候选并 H2 审核）；待办场景新增行操作默认文案为「处理待办」。
  - 设计器底部新增 `components/ViewRuntimePreview.tsx`：服务端调用 `/runtime-views/open-tasks`（或 `my-applications`）展示**当前已生效版本**在当前登录身份与角色字段权限下的真实投影（前 5 条，含脱敏与隐藏列数提示），与上方未提交的草稿编辑明确区分。
  - 任务中心 `OpenTasksPanel` / `MyApplicationsPanel` 的 404 提示同步指向对应的专属视图设计器。
- 后端与契约：无改动（运行时 `open-tasks` 已支持按 `.todo` / 标题 / workbench 解析视图；修改仍走既有 `POST /v1/projects/{id}/change-sets` replace `/spec` → validate → H2 apply 流程），契约保持 **165 operations**、后端保持 **114 tests**。
- 验证与实测：`SKIP_INSTALL=1 node scripts/verify.mjs` PASSED（backend 114 tests / console typecheck+build / contracts / compose config）；已重建重启 console 镜像（healthy）并以 `...0003` 实测三个项目：工作台两张卡片链接分别指向正确的 `.my` / `.todo` 工件 ID；打开我的待办设计器标题、预设按钮、布局说明正确，员工请假预览 5 行、供应商预览 1 行、演示项目 0 条显示空状态；不带 `?scene` 参数直接打开 `.todo` 工件也能自动识别为我的待办视图设计器；`view.expense.list` 作为其他视图正常列出。

### 任务中心待办任务列表完整使用「我的待办」视图参数

- 需求与背景：用户在「我的待办视图设计器」里把视图标题改为「我的待办」等配置后，任务中心列表标题仍写死为「待办任务」，且行操作只渲染 `openDetail`、其余类型被丢弃。现在任务中心「待办任务」tab 完整消费我的待办 ViewDef 参数。
- 前端改动：
  - `app/projects/[projectId]/tasks/page.tsx`：面板标题 `<h2>` 与 **tab 标签文字本身**都改用接口返回的视图标题 `viewTitle`（待办 tab 标签取 `openTasks.viewTitle?.trim() || "待办任务"`，我的申请 tab 标签同理兜底「我的申请」，计数徽标仍跟在标签后）。
  - `components/ViewListPanel.tsx`：行操作不再过滤为 `kind === "openDetail"`，而是按 `rowActions` 配置的完整顺序和 `label` 全部渲染——`kind === "withdraw"` 且该行可撤回时直接渲染撤回按钮（`WithdrawInstanceButton` 新增可选 `label` prop，默认仍为「撤回」），其他动作类型渲染跳往行处理页的按钮（待办进 `/tasks/{taskId}`，在详情页填写表单与意见后执行审批）；仅在视图未配置任何行操作时回退 `defaultActionLabel`；若配置了 `withdraw` 则不重复追加默认撤回按钮。
  - `OpenTasksPanel.tsx`：行副标题改为 `${processName} · ${nodeId}`（替代原来的节点 id + 受理人原始串，更易读）。
- 后端改动：
  - `RuntimeViewService` 视图槽位兜底与工作台 `lib/view-slots.ts` 完全对齐、互不抢视图：`resolveMyApplicationsView` 的 `workbench` 兜底排除 `.todo` 工件，`resolveTodoView` 的 `workbench` 兜底排除 `.my` 工件——保证「工作台我的待办设计器展示的工件」与「任务中心 open-tasks 读取的工件」始终一致。
  - `ArtifactSynthesizer.view`：新生成项目的待办视图默认行操作文案改为「处理待办」（我的申请仍为「打开申请」；已存在的项目工件不改库，由设计器自行调整）。
- 后续精简（任务中心去掉视图设计器痕迹）：应用户要求，任务中心「我的待办 / 我的申请」区域去掉右上角「我的待办视图设计器 → / 我的申请视图设计器 →」跳转链接、区块上方 eyebrow 的原始工件 key（改为干净的 `MY TODO` / `MY APPLICATIONS`）、`ViewListPanel` 底部「列表来自视图设计器维护的视图工件 … PermissionPolicy」技术说明段，以及页面 lede 中的视图设计器措辞；**列表数据与标题仍由低代码工作台中我的待办 / 我的申请视图参数驱动**（Tab 文字、面板 h2、列、筛选、排序、行操作与角色权限不变）。低代码工作台 `/projects/{id}/studio` 的设计器入口保留不动。已 typecheck、重建重启 console 镜像并实测两个 Tab 无「视图设计器」字样与 `/studio` 链接、表格与分页正常。 随后按用户要求进一步去掉「我的申请」Tab 右上角的「独立页面打开 →」链接（`/projects/{id}/tasks/applications` 路由本身保留可直接访问，但任务中心不再暴露入口；已实测任务中心两个 Tab DOM 中无「独立页面打开」与 `/tasks/applications` 链接）。
- 测试与验证：`RuntimeViewServiceTest` 新增 2 例（`todoAndMyWorkbenchFallbacksDoNotStealEachOthersViews` 验证 `.my`/`.todo` 互相不兜底抢占、`openTasksUsesCustomViewTitleAndRowActionsFromTodoView` 验证自定义标题「我的待办」与多行操作 label/kind 透传）；后端 **114 → 116 tests** 全绿，`verify.mjs` PASSED（165 operations 不变）。已重建重启 control 与 console 镜像并实测：员工请假项目（设计器中标题已为「我的待办」）任务中心待办 tab 面板 `<h2>` 显示「我的待办」，列与行操作按钮与 `open-tasks` 返回完全一致；供应商项目显示「待我审批」，同样一致。

### 低代码工作台增加「我的已办视图设计器」

- 需求：在低代码工作台中增加「我的已办视图设计器」。
- 已办数据语义：`runtime_task` 中 `completed_by = 当前身份` 且 `status in ('completed', 'rejected')` 的记录（即本人同意或驳回办理过的任务，排除他人办理或实例取消导致的 cancelled）；默认按 `completed_at desc, id desc` 排序，若 `.done` 视图配置了 `sort` 则按视图排序；列、筛选、行操作与角色字段权限（`none` 隐藏列、`mask` 脱敏）复用与我的申请/待办同一套逻辑。
- 后端：
  - `RuntimeViewService` 新增 `doneTasks` 与 `DoneTaskRowView` / `DoneTasksView`；视图槽位解析 `resolveDoneView` 优先 `artifactKey` 以 `.done` 结尾，其次标题含「我的已办 / 已办」，**不做兜底抢视图**；同时让 `myApplications` / `openTasks` 的 workbench 兜底也排除 `.done`（与工作台 `view-slots.ts` 一致）。`loadViewModel` 参数由 boolean 改为 slot 标识（`my` / `todo` / `done`）复用。
  - 新端点 `GET /v1/projects/{projectId}/runtime-views/done-tasks`（`AccessInterceptor` 的 `runtime-views` 前缀规则要求 `runtime.access`）。
  - 首次初始化脚手架：`POST /v1/projects/{projectId}/view-designer/done-view`（`ViewDesignScaffoldController` + `DoneViewScaffoldService`）——因为 ChangeSet 只支持已有 `artifactId` 的 patch 而不能新建工件，项目首次没有 `.done` 视图时通过该接口幂等创建默认 ViewDef（`origin=manual`，参照 `ReferenceAppImportService` 先例）：继承 `.todo`（或 `.my`）视图的 `entityId` 与角色绑定，复制前 4 列（**剔除任一绑定角色 `PermissionPolicy` 中 `access=none` 的字段**，保证首次进入设计器本地校验即通过）与最多 2 个筛选，`title=我的已办`、`rowActions=[查看详情 openDetail]`；创建前过 `engine.validate("view", ...)`，写审计 `artifact.manual_imported`（detail 带 `scene=done, origin=done_view_scaffold`）。若已有 `.done` 则直接返回 `created=false`，不重复创建；后续修改全部走 ChangeSet H2 审核。`AccessInterceptor` 新增 `view-designer` 规则：GET `project.read`、非 GET（初始化 POST）`artifact.edit`。
  - OpenAPI 新增上述两个路径与 `DoneTaskRow` / `DoneTasksView` / `DoneViewScaffold` schema；generate + accept 后契约 **165 → 167 operations**（diff 仅 ADDED）。
- 前端：
  - `lib/view-slots.ts`：`ViewScene` 增加 `done`，新增 `resolveDoneViewSlot`（与后端一致），`resolveMyViewSlot` / `resolveTodoViewSlot` 的 workbench 兜底同步排除 `.done`，`viewSceneFor` 支持 `?scene=done` 及按 `.done` / 标题「已办」自动识别。
  - 工作台 `/projects/{id}/studio`：视图设计器面板改为自适应三卡布局，新增 **我的已办视图设计器** 卡片——已有 `.done` 时显示列标签、参数计数与「打开我的已办视图设计器 →」（`/designer/views/{id}?scene=done`）；没有时显示 `DoneViewScaffoldButton`「初始化并打开我的已办视图设计器」（POST 初始化成功后跳转设计器，不阻塞 SSR 页面渲染）。
  - 视图设计器 `scene=done`：面包屑与标题显示「我的已办视图设计器」，显示「我的已办视图布局说明」与「应用已办推荐预设」（行操作规范为「查看详情」、补齐默认角色绑定、类型 workbench，仅本地草稿）；底部 `ViewRuntimePreview` 预览 `/runtime-views/done-tasks` 前 5 条（表头「已办事项」「办理时间」，状态按 decision 显示「已同意 / 已驳回」，链接到实例详情页 `/instances/{instanceId}`；`ViewRuntimePreview` 改为显式传入 `firstColumnLabel` / `timeColumnLabel` / `statusClass`）。
- 测试与实测：`RuntimeViewServiceTest` +2（已办列/脱敏/排序 SQL 条件与字段映射、专用槽位不与其他槽位互抢）、新增 `DoneViewScaffoldServiceTest` 2 例（剔除 none 列并生成合法 IR + 写审计、已有 `.done` 幂等返回不新建）、`AccessInterceptorPermissionTest` +1（初始化 POST 要求 `artifact.edit`，仅有 `runtime.access` 被拒）；后端 **116 → 121 tests** 全绿，`verify.mjs` PASSED（contracts 167 operations）。已重建重启 control/console 镜像并实测：
  - `...0005` 调用初始化 POST 返回 403 `POLICY_DENIED`；经控制台 `/api` 代理用 `...0003` 为员工请假与供应商初始化成功（`view.leave.done`、`view.supplier.done`），第二次调用 `created=false` 且返回同一 `artifactId`。
  - `done-tasks` 接口返回当前身份真实已办数据：员工请假 5 条（按办理时间倒序，列「请假类型/开始日期」，按钮「查看详情」）、供应商 1 条；工作台卡片切换为设计器链接，设计器页标题、布局说明、预设按钮与运行预览均正确，且本地即时提示「视图设计校验通过」；原 `my-applications` / `open-tasks` 解析不受影响。演示项目保留「初始化」按钮卡片供一键体验。

### 任务中心增加「我的已办」Tab（使用我的已办视图参数）

- 需求：任务中心增加「我的已办」，使用低代码工作台「我的已办视图设计器」的参数；同时保持任务中心不暴露视图设计器入口/字样与独立页面入口。
- 改动（纯前端，复用已上线的 `GET /v1/projects/{id}/runtime-views/done-tasks`，后端与契约无改动）：
  - 新增 `components/DoneTasksPanel.tsx`：`DoneTasksView` → `ViewListPanel` 适配器。固定首列「已办事项」（任务标题 + 流程名/节点，点击进 `/instances/{instanceId}` 实例详情页）、尾部「状态」（按 decision 显示「已同意 / 已驳回」，配绿色 `status-completed` / 红色 `status-rejected`）与「办理时间」（`completedAt`）；中间列、筛选、排序、行操作与脱敏完全来自 `.done` 视图参数。缺视图时提示语为业务化文案（不含「视图设计器」）。
  - `app/projects/[projectId]/tasks/page.tsx`：Tab 变为三个，顺序 **我的待办（`tab=todo`，默认）→ 我的已办（`tab=done`）→ 我的申请（`tab=mine`）**；Tab 文字与面板 `<h2>` 取对应 `viewTitle`（兜底「我的已办」等），右上角仅显示角色 pill（无视图设计器链接、无独立页面链接）；三个列表页码参数分别为 `tasksPage` / `donePage` / `myPage`，互不干扰且切换 Tab、翻页、排序、筛选与通知翻页都保留正确的 `tab` 参数。
  - 参数隔离：非当前激活 Tab 的接口请求只透传其自身的页码参数（`paramsForTab`），避免三个视图共用筛选 id（如 `filter.leaveType`）或 `sort`/`dir` 时，在一个 Tab 里筛选/排序导致其他 Tab 徽标计数变化。
- 验证与实测：`verify.mjs` PASSED（backend 121 tests / console typecheck+build / contracts 167 operations 均不变）；已重建重启 console 镜像并实测三个项目：员工请假 Tab 为「我的待办 8 / 我的已办 5 / 我的申请 19」，供应商为「待我审批 1 / 我的已办 1 / 我的申请 4」（Tab 名随各自视图标题）；`?tab=done` 下 `aria-selected` 正确、表头含「已办事项」与全部视图列与「办理时间」、状态与「查看详情」按钮正确、排序链接保留 `tab=done`；三个 Tab 页面 DOM 中均无「视图设计器」、`/studio` 或「独立页面打开」字样；演示项目（尚未初始化 `.done`）显示友好的「暂未配置」提示而非报错码。

### 低代码工作台「我的已办」添加查询运行效果

> 注：下述工作台内嵌「我的已办 · 运行效果查询」面板已于 2026-12-26 移除（见文末变更记录），仅保留卡片上的「查询运行效果 →」直达任务中心入口。

- 需求：在低代码工作台中添加「我的已办」查询运行效果。
- 卡片直达入口：工作台「我的已办视图设计器」卡片在「打开我的已办视图设计器 →」旁新增「查询运行效果 →」链接，指向任务中心 `?tab=done`（与我的申请、我的待办卡片对齐）。
- 工作台内实时运行查询面板：在「视图设计器」面板下方（左栏流程校验面板上方）新增独立面板 **「我的已办 · 运行效果查询」**：
  - 直接复用任务中心同款 `DoneTasksPanel` / `ViewListPanel` 组件与服务端 `loadDoneTasks`（接口 `/runtime-views/done-tasks`），展示当前登录身份的真实已办数据、视图配置列、行操作按钮、角色脱敏与状态（已同意 / 已驳回）和办理时间。
  - 支持完整**筛选表单、可排序表头与分页（每页最多 10 条）**：页码参数独立为 `donePreviewPage`，筛选/排序/翻页链接以工作台地址 `/projects/{id}/studio` 为 `basePath` 并保留查询参数，不会跳到其他页面。
  - 面板头部显示当前生效视图标题（`{viewTitle} · 运行效果查询`）与总数徽标，右侧有「去任务中心查看 →」链接；未初始化 `.done` 视图的项目（如演示项目）显示引导先点卡片初始化按钮的空状态提示，不展示报错码。设计器未通过审核的草稿修改不影响这里的已生效预览。
- 验证：`verify.mjs` PASSED（backend 121 tests / contracts 167 operations 不变，纯前端改动）；已重建重启 console 镜像并实测（注意本机 demo token 数小时后过期需重新调 `/v1/auth/demo-sessions` 签发，否则 SSR 会带登录态失败）：员工请假工作台显示「我的已办 · 运行效果查询」表格（列「请假类型/开始日期」，5 条已同意记录与实例详情链接）、排序参数 `?sort=field.startDate&dir=desc` 生效且排序链接正确指向 `/studio?...`；供应商同样正常；演示项目显示初始化引导空状态，卡片上保留一键初始化按钮。

### 任务中心面包屑第二项改为名称

- 原任务中心顶部面包屑为 `工作台 / 项目 {shortHash(projectId)} / 任务中心`（第二项显示截断的项目哈希且不可点击）。现改为从 `/v1/projects/{projectId}` 并行读取项目详情，第二项显示项目/应用名称（如「员工请假申请」「供应商管理」）并链接到 `/projects/{projectId}`，与表单设计器、低代码工作台等页面面包屑保持一致。已 typecheck、重建重启 console 镜像并实测确认。

### 修复低代码工作台「基础审批规则」与规则求值

- 问题定位（员工请假 `rule.leave` 与供应商 `rule.supplier` 的规则名称均为「基础审批规则」）：
  1. **规则内容退化**：无金额字段时 `ArtifactSynthesizer.rule` 只生成 1 个无关文本输入 + 1 条无条件行 `row.fallback`（`conditions: []`）恒输出 `requiresGm=false`；`RuleDesignValidator` 报 `RULE_ROW_CONDITION_EMPTY` 警告，任何输入结果都一样，且用户在规则编辑器新增条件行时会与该无条件行同时命中导致 `unique` 冲突。
  2. **条件求值器类型不兼容**：规则条件阈值在 JSON 中存为字符串（如 `"50000.00"`），当输入传 JSON 数字（如 `60000`）时 `ConditionEvaluator.compare` 抛 `Incompatible comparison types`（规则设计器「运行样例」对数字输入自动 `Number()` 转换后实测必失败，`/evaluate` 传数字同样 422）；布尔值与 `"true"` 字符串互比失败；`in` 条件值为逗号分隔字符串时报 `in requires values[]`。
  3. **空值输入 422**：调用方省略空白输入时，`ConditionEvaluator` 严格变量解析找不到 `inputs.<key>` 报 `Unknown condition variable`；而即便把缺失键补成 `null`，Spring `application.yml` 的 `spring.jackson.default-property-inclusion: non_null` 又会让 `json.valueToTree(map)` 丢弃 null 值键，必须显式构造 `NullNode`。
  4. **工作台规则试运行面板体验差**：所有输入都是纯文本且统一按字符串提交、不展示规则条件内容，用户无法看懂规则为何恒为 false。

- 后端修复：
  - `ConditionEvaluator`：`equal` / `compare` 统一通过 `asDecimal` 支持 JSON 数字与数字字符串双向比较（非数字文本与数字比大小仍抛带类型说明的 `Incompatible comparison types`）；`equal` 支持布尔值与 `"true"/"false"` 字符串互判。保持原有「未知变量路径抛错」约定不变（已有单测要求）。
  - `RuleSetEvaluator`：`in` 条件的 `value` 支持数组、逗号分隔字符串或单值（自动转 `values[]`）；构造求值上下文 `context.inputs` 时改为逐键 `inputNode.set(key, value == null ? json.nullNode() : json.valueToTree(value))`，确保 null 键不被全局 `non_null` 序列化配置丢弃。
  - `LowcodeRuntimeController.evaluateRule` 与 `RuleDesignerService.evaluateCandidate`：按 `spec.inputs` 声明的键先用 `null` 补齐输入 map（与规则设计器样例执行一致），留空/省略输入按 null 正常求值（`isNull` / 条件行都能正确判断）。

- 前端修复（`components/RuleTrial.tsx` + `globals.css`）：
  - 试运行表单上方新增**规则决策表预览**（列：规则行 / 中文可读条件 / 中文输出标签与是/否），运行后高亮命中的行；输出区域额外用标签 pill 展示中文输出（如「需总经理审批：是」），并提示 unique 冲突含义。
  - 输入控件按类型渲染（`boolean` 为「是/否」下拉，`number`/`currency` 为数字框，`date` 为日期框），提交前按类型转换为 `Number` / `boolean`（非数字给出中文校验提示），不再全部当字符串发送。

- 线上「基础审批规则」工件修复（走标准治理流程，不改 SQL）：
  - 用具备权限的演示身份（`...0003`，含平台角色 `app_owner`）通过 `POST /change-sets`（replace `/spec`）→ `validate` → `apply`（`If-Match: "rev-{draft}"`）完成 H2 审核生效：
    - 员工请假 `rule.leave` 升级至 **rev 2**（项目 draft rev → 13）：输入保持 `leaveType`（请假类型），`hitPolicy=unique`，两行互斥条件 `row.special`（`leaveType = 事假` → `requiresGm=true`）与 `row.normal`（`leaveType ≠ 事假` → `requiresGm=false`）。
    - 供应商 `rule.supplier` 升级至 **rev 2**（项目 draft rev → 4）：输入保持 `supplierCode`（供应商编号），两行互斥条件 `supplierCode = VIP` → `true`、`supplierCode ≠ VIP` → `false`。
  - 两条规则的 `RuleDesignValidator` 结果均为 `valid=true, findings=[]`（无任何警告）。上述条件值（「事假」「VIP」）为修复时采用的默认可演示审批条件，用户可随时在规则设计器中改成自己的阈值并重新提交 H2 审核。

- 测试与验证：`ConditionEvaluatorTest` +1（数字与数字字符串混比、布尔字符串比较、非数字比大小仍报错），`RuleSetEvaluatorTest` +2（数字输入配字符串阈值与逗号分隔 `in`、模拟全局 `NON_NULL` ObjectMapper 下 null 输入仍可 `isNull` 匹配）；后端 **121 → 124 tests** 全绿，`verify.mjs` PASSED（契约 167 operations 不变）。已重建重启 control 与 console 镜像（healthy）并通过 `/api` 代理实测：两条基础审批规则特殊值命中 `row.special`（true）、普通值与空输入均命中 `row.normal`（false）且无冲突；规则设计器样例执行 `/evaluate-candidate` 传数字 `10000` / `60000` 对金额规则返回 `valid=true`、输出分别 false / true；工作台页面已渲染规则条件表格。

### 低代码工作台规则试运行「填入示例」

- 低代码工作台「基础审批规则」（及所有 RuleSet 试运行面板，`components/RuleTrial.tsx`）在 `hitPolicy` 工具栏新增「填入示例」按钮，点击后自动填入一组可命中规则的示例输入（如 `leaveType=事假`、`supplierCode=VIP`）。
- 取值逻辑抽取为 `lib/rule-examples.ts` 的 `ruleExampleValues(spec)`：优先取该输入第一条 `eq` 条件值或 `in` 条件首项（保证示例能命中特殊分支），无匹配条件时按输入类型回退（currency `50000.00`、number `1`、boolean `true`、date `2026-12-20`、其他 `示例`）。
- 测试：`apps/console/tests/rule-examples.test.mjs`（前端测试 18 → 20）。同时将「我的待办视图设计器」卡片的「查看待办运行效果」链接文案统一为「查看运行效果」（地址仍为 `tasks?tab=todo`）。

### ChangeSet 校验快照 G0–G4 中文解释

- G1 引用校验说明改为纯中文表述：「检查表单引用、规则引用、字段引用、权限策略引用与角色等跨工件引用是否存在。」（不再出现 formRef 等英文字段名）。

- `app/change-sets/[changeSetId]/page.tsx` 的「校验快照」卡片不再只显示 `G0 / passed` 等英文代号，每个校验层展示「`G0 · 结构校验`」中文名称、中文检查范围说明以及中文状态（通过 / 有警告 / 已阻断 / 已跳过，并保留原英文状态值）；finding 列表标题同步附带所在层的中文名称（如 `G2 语义校验`）。
- 文案与状态映射集中在 `lib/validation-gates.ts`（`VALIDATION_GATES` / `validationGateInfo` / `orderedGateEntries` / `gateStateLabel`），按 G0→G4 固定顺序渲染（顺序依据后端 `LayeredValidationService` 的实际职责），`warned` 与 `blocked` 卡片分别用浅琥珀 / 浅红底色提示。
- 测试：`apps/console/tests/validation-gates.test.mjs`（前端测试 20 → 23）。

### 流程设计器 G0–G2 finding 阻断与中文修复指引（2026-12-26）

- 问题背景：流程设计器在新增排他网关分支、切换默认分支或手动填写条件 JSON 后，点击「提交候选变更」常报笼统的「流程定义未通过 G0–G2 校验，请先修复 finding」，且存在误报与网关分支状态自相矛盾的问题。
- 后端修复：
  - `LowcodeRuntimeController.validateProcessContent` 原先只收集显式绑定了 `formRef` 的节点表单字段，导致未绑定 formRef（用默认表单）或网关节点引用的项目其他表单字段被误报为 `G2 FLOW_CONDITION_VAR_UNKNOWN`（后端英文报错）。现改为收集项目内所有 FormDef 字段 key，与运行时 `ProcessRuntimeService.conditionContext`（将快照内全部表单字段暴露为 `form.*`）严格一致。
  - `ProcessDesignValidator` 的 `FLOW_CONDITION_VAR_UNKNOWN` 报错改为中文，直接列出当前可用的 `form.<字段>` 与 `process.<变量>` 候选（各最多列 20 个）。新增 `LowcodeProcessValidationControllerTest`。
- 前端修复（`ProcessDesigner.tsx` + `lib/process-conditions.ts` + `lib/process-findings.ts`）：
  - **网关分支自洽**：`normalizeGatewayBranches` 在新建/改端点/删除连线、删除节点、切换默认分支时自动维护 `defaultFlow`（指向自身某条流出连线且不带 `condition`），并在其他非默认分支缺条件时按可用变量补入合法的初始条件（如金额 `>=1`、布尔 `=true`、文本 `=示例`）；删除默认分支会自动把剩余首条流出连线提升为默认分支。
  - **可视化条件编辑器**：连线属性面板为排他网关分支提供「条件变量下拉（项目所有表单字段 + 流程变量）+ 运算符下拉（=/≠/>/≥/</≤/in/为空/不为空）+ 类型化值输入」的结构化编辑，支持一键「填入示例条件」与「设为默认分支（清除条件）」；原 ConditionExpr JSON 编辑器收入可展开的高级面板，并同步 `describeCondition` 对 `isNull`/`notNull`/`in` 的摘要。
  - **finding 中文解释与一键定位**：`lib/process-findings.ts` 覆盖 G0–G2 与 `formRef` 校验全部错误码的中文标题、原因说明和具体操作指引；实时校验列表点击「定位到…」直接选中对应节点（并移动画布视野聚焦）或连线。提交被阻断时错误横幅直接列出前 3 项中文 finding 摘要，并自动滚动到实时校验面板。
  - 前端测试 23 → **26**（新增 `tests/process-conditions.test.mjs`）。

### 实例流程信息图隐藏未到达节点/网关

- 需求：任务中心「我的已办」进入的实例详情页中，流程信息图只展示实际到达过的节点，未到达的节点与排他网关隐藏。
- 实现：新增 `apps/console/lib/instance-flow.ts`：
  - `reachedNodeIds(nodes, flows, tasks, instance)` 计算已到达节点：开始事件、存在运行任务的节点、`currentNodeId`、已完成实例的结束事件，以及从已到达下游节点反向推断出的已通过排他网关；未到达节点/网关不再渲染。
  - `instanceNodeState` 统一节点状态文案，已通过的排他网关显示「已通过」（`done`），节点类型中文补充「排他网关」。
  - `app/instances/[instanceId]/page.tsx` 流程信息图与条件连线列表仅渲染已到达节点及其之间的连线，标题栏显示「N 个已到达节点 · M 条连线 · 已隐藏 K 个未到达节点/网关」；条件连线列表再经 `orderFlowsByFlow` 按流向顺序排列（同一源节点保持快照 `flows` 原始顺序），不再按快照数组原始顺序展示。
- 测试：新增 `tests/instance-flow.test.mjs` 5 个用例（默认分支完成、条件分支完成、运行中、网关处取消、网关状态文案），前端测试 28 → 33 全过，`README.md` 同步更新。

## 控制台开发登录页（v0.15.0）

- 入口：控制台 `/login`（顶部导航「登录 / 身份」也会进入）。页面动态展示 seed 演示身份：平台管理员、应用所有者、构建者、业务负责人、发布审批人、运行用户、审计员，以及 v0.17.0 新增的部门经理、总经理运行态身份（共 8 个用户）。
- 选择身份后，客户端 POST `/login/session`；Next 路由处理器在服务器端调用 `POST /v1/auth/demo-sessions`，**不把 bearer token 暴露给浏览器 JS**，只写入 `loom_session` HttpOnly Cookie（SameSite=Lax，HttpOnly，`Secure` 仅在 HTTPS/x-forwarded-proto=https 时设置，过期时间来自会话）。
- `lib/server-api.ts` 的所有 Server Component 读取都会从 Cookie 取出 token 并附 `Authorization: Bearer`；收到 401 会重定向到 `/login`。因此 `LOOM_IDENTITY_REQUIRE_AUTH=true` 时，未登录访问 `/` 会 307 到 `/login`。
- `proxy.ts`（Next 16 的 Proxy 文件约定，替代 middleware）匹配 `/api/:path*`，把 `loom_session` Cookie 转成 Bearer 后再交给控制面，浏览器组件通过同源 `/api/*` 的 fetch 不会退回 demo-default 身份。`/api/health` 不注入认证。
- `/login` 会显示当前登录身份（`GET /v1/auth/me`）；「退出登录」调用 `DELETE /login/session/current`，服务端吊销 bearer 并清除 Cookie，之后旧 token 返回 401。
- 登录后仍由 v0.14.0 的 `AccessInterceptor` 逐请求判断：例如 business_owner 可以进入工作台读取项目，但创建锁（需 artifact.edit）返回 404；builder 可以创建锁，却没有 runtime.access，实例列表返回 404。
- 说明：若以本地 HTTP 起 Next production build，CSP/Cookie 的 Secure 需通过 HTTPS 或 `x-forwarded-proto: https` 设置；使用开发身份而不是生产密码登录。`LOOM_CONTROL_URL` 在构建时会被 `next.config.ts` 的 rewrites 读取，部署/测试时应与运行时保持一致。
- 没有新增 OpenAPI 端点（登录页复用 v0.14.0 的 `/v1/auth/*` 端点）；新增的是 Next 内部 `/login/session` 与 `/login/session/current`。

## 平台角色与权限（FR-07-01）

`access/` 包提供平台角色目录与**默认拒绝**的权限决策。角色目录来自 LMA-PRD-002 §2.3：

- **租户级角色**：`platform_admin`（平台管理员）、`auditor`（审计员），以及可租户级分配的 `app_owner`（应用所有者）。
- **项目级角色**：`app_owner`、`builder`、`business_owner`、`release_approver`、`runtime_user`。
- 同一用户可有多个角色；动作是能力并集。租户级分配租户-wide 生效，项目级分配仅在该项目生效。
- `spec.confirm` 授予 `business_owner`、`builder` 与 `app_owner`：构建者/应用所有者可以在同一身份完成 AppSpec 编辑、H1 确认并创建生成计划，业务负责人仍可独立确认。
- `release.approve` 仅授予 `release_approver`；`role.assign`、`tenant.model_gateway.manage` 仅授予平台管理员。`platform_admin` 不默认拥有 `artifact.edit` / `release.approve`。
- 发布审批按 **申请人 ≠ 审批人** 的 SoD 检查；评估 `release.approve` 未带 `submittedBy` 时按未通过处理。
- 项目所有者只能授予自身拥有的项目动作；不能授予 `release_approver` 或平台级角色；不能撤销最后一个平台管理员。

实现：`access/PlatformRole.java`、`access/AccessService.java`、`access/AccessRepository.java`、`access/AccessController.java`。角色分配写入 `control.platform_role_assignment` / `control.project_role_assignment`（Flyway V3），变更写 `ops.audit_event`。当前 actor 仍来自 `WorkspaceContext` 配置的 demo tenant/actor；所有授权检查均在服务端执行。

Demo seed 额外提供权限测试 persona：

| userId (UUID 后缀) | 分配 |
|---|---|
| `...0002` 当前 demo actor | 租户级 `platform_admin` + 项目级 `app_owner` |
| `...0003` | 项目级 `builder` |
| `...0004` | 项目级 `business_owner` |
| `...0005` | 项目级 `release_approver` |
| `...0006` | 租户级 `auditor` |
| `...0007` | 项目级 `runtime_user` |

示例（需 seed）：

```bash
curl -s 'http://localhost:8080/v1/access/me?projectId=019b1000-0000-7000-8000-000000000001'

curl -s -X POST http://localhost:8080/v1/access/evaluate -H 'Content-Type: application/json' \
  -d '{"userId":"019b0000-0000-7000-8000-000000000005",
       "projectId":"019b1000-0000-7000-8000-000000000001",
       "action":"release.approve","submittedBy":"019b0000-0000-7000-8000-000000000002"}'
# allowed=true；将 submittedBy 换成 0005 自身 -> allowed=false / SOD_APPLICANT_APPROVER
```

工作台入口：`/projects/{id}/access`（角色目录、租户级/项目级分配、当前有效权限）。平台管理员（持有 `role.assign`）可在工作台项目行「权限 →」或项目页「平台角色与权限 →」进入；权限页用户下拉列出演示身份，缺失 `release_approver` 时显示阻塞提示与「分配发布审批人」快捷按钮；应用所有者不能授予超出自身动作的角色（如 `release_approver` 选项禁用并提示需平台管理员）。

> 边界：本切片完成了角色目录、分配存储、服务端决策引擎、访问管理 API 与授权页；**现有项目/工件/ChangeSet 业务端点尚未全部接入统一权限注解/拦截器**，OIDC 身份、CSRF、OPA 与完整 SoD 工作流仍在后续阶段。


## 明确未实现（不要把 walking skeleton 当作生产实现）

对照设计文档，以下仍是 Phase 0 之后的工作：

- 身份 / 权限：已实现开发会话 bearer、请求级 tenant/user、统一路由权限拦截与 OIDC JWT 验签（v0.16.0 节）；v0.19.0 已有 H3 审批页面。**CSRF、on-behalf-of、OPA、用户管理页仍未接入**，`LOOM_IDENTITY_REQUIRE_AUTH=false` 时仍有 demo-default fallback；JWT 未支持 ES/PS 算法。
- 幂等：`Idempotency-Key` 的 7 天重放/冲突/进行中保护已实现（v0.16.0）；multipart 上传暂不支持幂等体哈希；v0.20.0 的 retention purge 会清理过期 idempotency_key 记录。
- 验证：G0–G4 的确定性分层校验与 TestCase 内存模拟已接入；v0.18.0 已实现确定性 TestCase 自动生成、P0 TestCase 覆盖率自动修复和 preflight 的 `G5_P0_COVERAGE`；完整通用 G5（语义证明、全链路影响）仍待补。
- Agent：v0.18.0 已实现确定性 `verification` AgentRun、工具调用日志、checkpoint 与预算（`agent/AgentRunService`）；还没有通用自主规划/候选生成、Tool API 任意扩展、预算成本记账和 Agent 产出自动 apply。ChangeSet 创建仍仅 manual 分支。
- Flowable / lowcode-bpm 生产执行、并行/会签、服务任务、补偿、SSE 仍未实现；自研持久化任务引擎、Task API、SLA 轮询 timer、通知和任务中心页面已在 v0.17.0 实现。v0.19.0 已补 H3 审批、notes/impact、确定性灰度路由与回滚影响预览；仍是轻量基线，未接真实外部流量网关。
- 审计导出、哈希链封存和基础留存清理/数据主体请求已实现（v0.20.0）；仍缺完整数据生命周期/法律保全策略、全 API 字段级授权脱敏强制、严格 RFC 8785 JCS（当前 `CanonicalJson` 是 sorted-key 简化版）、`OpenSearch` 与对象存储。
- Lowcode 投影：`LowcodeProjector` 与 outbox 消费已实现（v0.16.0）；`ViewDef` 运行态渲染已实现「我的申请」列表（任务中心内嵌面板与独立页面 `/projects/{id}/tasks/applications`）与「待我审批」workbench 视图列表（任务中心默认「待办任务」tab，接口 `/runtime-views/open-tasks`），均支持视图列/筛选/排序/行操作 + 角色字段规则 + 每页最多 10 条分页；Flowable 生产执行仍未实现；TestCase 已有确定性模拟执行器。
- 列表 cursor、过滤、`ETag` / 条件读、验证结果独立 GET 接口、旧版废弃 etc.
- 本切片使用 npm 与 `package-lock.json` 便于直接验证；设计基线中的 pnpm 10 workspace 迁移仍待完成。

工作簿与文档包中的其余端点与模块仍是实现规格，不在这个仓库的第一版代码里。

## 与设计文档的对应

| 设计 | 代码 |
|---|---|
| LMA-DETAIL-006 §4.2 ChangeSet apply / §5.2 时序 | `change/ChangeSetService.java` |
| LMA-DATA-007 §4 ConditionExpr | `lowcode/ConditionEvaluator.java`（v1 AST 运行时）；`common/CanonicalJson.java` 仍为简化 canonical |
| LMA-DATA-007 §7 后续对象 | `change/ChangeSetDetail.java`、`artifact/ArtifactDetail.java` |
| LMA-API-008 Problem Details / OCC / apply | `common/ProblemDetailsAdvisor.java`、`ChangeSetController.java` |
| LMA-DB-009 | `V1__core_schema.sql`（原样） |
| LMA-PRD-002 FR-07-01 平台角色与权限 | `access/` 包、V3 迁移、`app/projects/[projectId]/access/` |
| LMA-LC-011 | `V2__lowcode_projection.sql`（原样）+ 尚未实现的 Projector；Phase 1 运行时直接读 `control.artifact_revision.content` |
| LMA-LC-010 FormDef / RuleSet / ProcessDef / PermissionPolicy | `lowcode/` 包与工作台 `app/projects/[projectId]/studio/` |
| LMA-UX-004 triage / H2 审查 | `apps/console/app/change-sets/[changeSetId]/page.tsx`（最小实现） |
| LMA-PRD-002 FR-01 需求接入与 AppSpec | `requirement/` 分析 / 澄清 / 附件，`appspec/`、V4 迁移、`app/requirements/[requirementId]/` |
| LMA-PRD-002 FR-02 方案规划与生成 | `generation/` 生成器 / 计划 / 覆盖、V5 迁移、`app/generation-plans/[planId]/` |
| LMA-PRD-002 FR-03-01 表单设计画布 | `lowcode/FormDesignValidator.java`、`components/FormDesigner.tsx`、`app/designer/forms/[artifactId]/` |
| LMA-PRD-002 FR-03-02 流程设计画布 | `lowcode/ProcessDesignValidator.java`、`components/ProcessDesigner.tsx`、`app/designer/processes/[artifactId]/` |
| 平台基线 v1.0 | `engine/`、`governance/`、`modelgateway/`、`evaluation/`、`release/`、`examples/reference-apps/`、V6 迁移 |
| FR-04-01/02 分层验证与测试模拟 | `validation/`、`ProcessSimulationService`、`TestSimulationService`、V7 迁移、ChangeSet findings UI |
| FR-03 可视化微调与语义审查 | 规则/视图设计器、LocalSuggestionService、ElementLockService、ArtifactHistoryService、Semantic Diff UI、V8/V9 迁移 |
| FR-04-03～06 / FR-05 / FR-06-04 | release preflight/canary/instances、RuntimeAssistService、EvaluationSetService、V10/V11 迁移 |
| FR-07-01 统一身份与权限拦截 | `identity/`（IdentitySessionService、IdentityContextFilter、AccessInterceptor）、V12 迁移、AccessService.hasActionGrant、`app/login` 登录页与 `proxy.ts` |
| 第二阶段流程运行时 | `runtime/ProcessRuntimeService`、`RuntimeTaskController`、`RuntimeTimerWorker`、`RuntimeRoleService`、V14 迁移、`app/projects/[id]/tasks` 与 `app/tasks/[taskId]` |
| 第三阶段验证/生成/Agent | `validation/TestCaseGenerationService`、`AutoFixService`、`agent/AgentRunService`、`modelgateway/ModelGatewayInvocationService`、V15 迁移 |
| 第五阶段数据保护/可观测性 | `governance/AuditExportService`、`dataprotection/`、`observability/`、V17 迁移、`/observability` 页面 |
| 第六阶段规模化治理 | `memory/ProjectMemoryService`、`aigovernance/AiCostService`、V18 迁移、`memories`/`ai-cost` 页面 |

## 任务中心运行参数与流程设计器一致性修复（2026-12-26）

问题：任务中心运行与流程设计器设定参数不一致。实测根因包括：员工请假项目存在 active release v1（旧 1 级审批「审批处理」），任务中心默认按发布路由跑旧发布清单，而设计器 `process.leave` 已是 4 节点 / 3 个用户任务（审批1 → 用户任务 → 用户任务 → 结束）；未绑定 release 的草稿实例每步 `loadDraft` 实时读取最新工件，运行途中会随 H2 修改中途换拓扑；节点名留空时画布显示默认名称而运行任务 title 为空串；`condition: null` 抛 422；未填可选字段不在 `data_json` 中导致条件 `isNull` 报 `Unknown condition variable`；表单 number 字段前端提交字符串被 `validateNumber` 拒绝、未绑定 formRef 的任务页不渲染处理按钮。

修复内容：
- **任务中心默认按当前设计参数发起**：`/projects/{projectId}/tasks/new` 默认 `definitionSource=accepted`，调用 `GET /v1/projects/{projectId}/runtime-processes?definitionSource=accepted` 与 `POST /v1/projects/{projectId}/instances`（`CreateInstanceRequest` 新增可选 `definitionSource`），解析项目当前已接受的 ProcessDef / FormDef（即设计器 H2 apply 后的参数）；页面上保留「当前设计参数（默认）」与「生产发布版本」切换入口，API 不传 `definitionSource` 时保持原 active release 路由与发布钉版语义不变。OpenAPI 修改已 `generate` + `accept`（167 operations 不变）。
- **发起即锁定定义快照**：Flyway `V22__process_instance_definition_snapshot.sql` 给 `process_instance` 新增 `definition_snapshot_json`（JSON）。`ProcessInstanceService.create` 在 autoStart 时把解析出的 `RuntimeDefinitionService.Snapshot` 序列化写入实例行；`ProcessRuntimeService`（detail/decide/start）与 `ProcessInstanceService.detail` 优先读取该快照，运行途中不再因后续设计器修改或草稿浮动而改变节点、审批人、条件或表单。无快照的历史实例回退原 release/draft 解析。
- **节点与条件参数对齐**：
  - 任务标题 `ProcessRuntimeService.nodeDisplayName` 与设计器 `labelFor/defaultNameFor` 一致（空名回退「用户任务 / 条件网关 / 开始 / 结束」），`StartableProcessView.firstTaskTitle` 同样处理；空白 `formRef` 按未绑定处理，不再误报 `RUNTIME_FORM_NOT_FOUND`。
  - 连线 `condition` 判断统一改为 `hasNonNull`（运行时 `nextFrom`、设计模拟、首个可达用户任务查找、`ProcessGraphValidator` 网关 G2、`ProcessDesignValidator`），显式 `condition: null` 视为无条件流向而不再抛 `RUNTIME_CONDITION_ERROR`。
  - `nextFrom` 条件上下文 `conditionContext` 按快照内所有 FormDef 字段与 `spec.variables` 预填 null（再覆盖实际数据），与设计模拟/表单预览一致：未填的可选字段在 `isNull` / `notNull` 中正常求值而不抛 `Unknown condition variable`。
- **表单参数类型与无表单任务处理**：新增 `apps/console/lib/form-values.ts` `normalizeFormValues`（number 字符串转 JSON number、空串省略不污染 data），`StartTaskForm` 与 `TaskActionPanel` 统一使用；`app/tasks/[taskId]/page.tsx` 在未绑定 FormDef 时也渲染处理面板（可同意/驳回/转交），分配角色标签区分「发起人」并显示中文状态文案。
- **验证**：后端 **129 tests**（新增 5 个用例覆盖默认名回退/null condition 与缺字段 isNull/快照隔离/accepted 目录与快照落库跳过 release 路由），前端 **18 tests**，`SKIP_INSTALL=1` + GraalVM JDK 24 `scripts/verify.mjs` PASSED；Flyway 已迁移至 V22，control/console 容器 healthy。实测员工请假项目 `definitionSource=accepted` 返回首位处理「审批1」，新发起实例 `releaseId` 为空并依次经过 `manager_approval（审批1）→ userTask_ai6q6 → userTask_0eivl` 到 `endEvent_lprsu` completed；任务详情页 SSR 含中文状态与同意按钮。

### 删除低代码工作台「我的已办 · 运行效果查询」面板（2026-12-26）

- 需求：移除低代码工作台内嵌的「我的已办 · 运行效果查询」面板。
- 改动（纯前端，后端与契约无改动）：
  - `apps/console/app/projects/[projectId]/studio/page.tsx`：删除「视图设计器」面板下方、左栏「流程校验」面板上方的 `MY DONE VIEW · RUNTIME QUERY` 独立面板（含 `DoneTasksPanel` 实时查询、总数徽标、筛选/排序/分页与「去任务中心查看 →」链接），并移除不再使用的 `DoneTasksPanel`、`loadDoneTasks`、`RawSearchParams` 导入，`searchParams` 形参与 `donePreviewPage` 服务端预取；页面不再请求 `/runtime-views/done-tasks`。
  - 保留「我的已办视图设计器」卡片（含初始化按钮与「查询运行效果 →」跳转任务中心 `?tab=done` 入口）、任务中心「我的已办」Tab（`DoneTasksPanel` 与 `loadDoneTasks` 仍由任务中心和设计器预览使用）。
- 验证：后端 129 tests、前端 18 tests + typecheck + production build、契约 167 operations 均通过；已重建重启 console 镜像并实测：员工请假工作台页面 200 且不含「运行效果查询」「MY DONE VIEW · RUNTIME QUERY」「donePreviewPage」，仍含「我的已办视图设计器」卡片与「查询运行效果 →」链接；`/api/projects` 代理与任务中心 `?tab=done` 均正常。

## 一期：userTask 会签 / 或签 / 比例会签（2026-12-27）

- 需求：在现有单审批人 userTask 基础上支持多人审批（会签=全部同意、或签=任一同意、比例会签=达到设定人数即通过），不引入并行网关（二期再做 fork/join token 模型）。
- **契约（仅 ADDITIVE）**：`contracts/openapi/loom-control.v1.yaml` 的 `RuntimeTaskView` 与 `OpenTaskRow` 追加可选属性 `groupId / approvalMode / approvedCount / totalTasks`；`generate` 后 `diff` 显示仅 ADDITIVE，`accept` 更新 `contract-lock.json`，operations 仍为 167。
- **数据模型（Flyway `V23__task_groups_for_countersign.sql`）**：新增 `runtime_task_group`（instance/node/mode/required_approvals/total_tasks/approved_count/rejected_count/status），`runtime_task` 新增 `group_id` 外键与索引。单审批人不建组，`group_id` 为 NULL，行为不变。
- **校验（G0）**：`ProcessGraphValidator` 新增 `TASK_APPROVAL_MODE_INVALID`（approvalMode 必须是 single/all/any/ratio）、`TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE`（多人审批仅支持 `assignment.kind=role`）、`TASK_APPROVAL_RATIO_INVALID`（ratio 必须填 ≥1 的整数 `requiredApprovals`）；`lib/process-findings.ts` 补三条中文标题与修复指引。
- **运行时（`ProcessRuntimeService` + `ApprovalGroupPolicy`）**：
  - `createTask`：多人模式按 `application_role_assignment` 中该角色全部未撤销持有人逐人生成待办（`assignee_kind=user`、共享 `group_id`），`requiredApprovals` 生效值 = all→全部 / any→1 / ratio→配置人数（按持有人数封顶）；每个任务各自带 SLA timer、通知与审计（审计含 `groupId / approvalMode / requiredApprovals / totalTasks`）；角色无人持有仍回退发起人单人待办（不建组）。
  - `decide`：approve 更新 `approved_count`，达到通过条件时分组置 `completed`、同组其余 open 待办置 `cancelled` 并取消其 timer，随后流转；未达标则实例停留在当前节点。reject 更新 `rejected_count`，按策略判定（all 任一驳回即拒；any 全部驳回才拒；ratio 剩余待办不足以达标即拒），判定拒绝时分组置 `rejected`、实例 `cancelled` 并取消其余待办与 timer。
  - `terminate`（withdraw/cancel）同步把实例 open 分组置 `cancelled`；`transfer` 仍只改该条待办受理人。
  - `mapTask` 读取分组返回 `groupId / approvalMode / approvedCount / totalTasks`；`RuntimeViewService.openTasks` 左连接 `runtime_task_group` 输出同名字段。
- **设计器与任务中心**：新增 `apps/console/lib/process-approval.ts`（审批方式选项、角标、进度文案、requiredApprovals 规范化）；`ProcessDesigner.tsx` userTask 属性面板增加「审批方式」下拉与 ratio 的「通过所需人数」输入，非 role 审批人时提示并自动重置为单人审批，画布节点卡/列表行显示「会签 / 或签 / 比例会签 · 需 N 人」角标；待办列表副标题与 `/tasks/{taskId}` 详情页显示「会签 · 已通过 1/3」进度。
- **测试**：后端新增 `ApprovalGroupPolicyTest`（5 个）、`ProcessGraphValidatorTest`（3 个会签校验用例）、`ProcessRuntimeServiceTest`（8 个建组/会签逐人通过/最终通过流转/任一驳回/或签/比例会签保持与拒绝/无人持有回退用例）；前端新增 `tests/process-approval.test.mjs`（7 个）。`SKIP_INSTALL=1 node scripts/verify.mjs` 全量通过（后端 146 tests、前端 43 tests + typecheck + build、契约 167 operations）。
- **边界**：多人审批仅支持应用角色（按角色持有人展开，不指定多用户列表）；并行网关、会签节点内转交后的人数变化、比例会签动态调整未在本期范围。
# taodan
