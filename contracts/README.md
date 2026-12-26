# LoomAI 接口约定与 IR v0.1

这是 IR v0.1 的**单一事实源**：AppSpec、FormDef、ProcessDef、RuleSet、ViewDef、PermissionPolicy、TestCase 的 JSON Schema 2020-12，以及控制面 OpenAPI 的契约门禁。

## 文件

```text
contracts/
  schemas/ir/v0.1/loom-ir.schema.json   # 7 个 IR kind 与共享 $defs（ConditionExpr / Provenance / FieldDef 等）
  schemas/ir/v0.1/*.schema.json         # 7 个按 kind 的 wrapper（$ref 到 loom-ir.schema.json）
  fixtures/v0.1/*.json                  # 7 个有效样例（取自 demo seed；AppSpec 为契约样例）
  fixtures/invalid-formdef.json          # 预期被 Schema 拒绝的负样例
  ../examples/reference-apps/*/*.json     # 2 个手工参考应用的 14 份 IR（同样由 verify 校验）
  openapi/loom-control.v1.yaml          # 已实现 API + 通用 IRDocument 信封
  contract-lock.json                    # 已接受的结构快照（操作、schema、IR definitions）
  scripts/verify.mjs                    # AJV 样例校验、OpenAPI $ref 校验、生成类型是否最新、契约 diff
  scripts/generate.mjs                  # JSON Schema → TS；OpenAPI → TS
  scripts/diff.mjs                      # 对比 contract-lock.json；--accept 更新
```

客户端类型是生成物，不要手改：

- `apps/console/lib/contracts-ir.generated.ts`：`AppSpec` / `FormDef` / `ProcessDef` / `RuleSet` / `ViewDef` / `PermissionPolicy` / `TestCase` 以及共享类型。
- `apps/console/lib/contracts-openapi.generated.ts`：`openapi-typescript` 生成的 105 个操作 / 105 个 schema 的 paths/components types。

## 命令

```bash
cd contracts
npm ci
npm run verify       # 校验 fixtures、OpenAPI 本地 $ref、生成类型无漂移、契约 diff
npm run generate     # 重新生成两个 TS 类型文件
npm run accept       # 审阅 diff 后接受新的 contract-lock.json（必须一起提交）
```

根目录 `make verify` 已包含此门禁；也可以单独 `make contracts-check`。

## 约定与边界

- IR 的 contract version 是 **v0.1**，独立于工程版本；当前工程版本见根 README。
- JSON Schema 是开放对象（`additionalProperties: true`），以允许 provenance / 演进扩展。结构约束覆盖必填、类型、枚举、关键引用；**operator 级 ConditionExpr 约束（例如 gte 必须有 left/right）、图可达性、默认分支、变量来源等语义仍由服务端 validator 负责**。
- OpenAPI 3.1 的 `components.schemas.IRDocument` 是共享信封与客户端代码生成入口；按 kind 的完整约束在 JSON Schema wrapper。
- `contract-lock.json` 只记录结构（忽略 title/description/example）：移除操作 / 字段、新增 required 都标为 **BREAKING**；新增可选字段、放宽 required 等标为 **ADDITIVE**；无法结构分类的变化标为 **CHANGED**。任何差异在 accept 前都会让 schema/verify 失败，防止无意识破坏契约。
- 7 个 fixture 是回归样例，不代表全部业务数据；后端 generated artifact 的深度规则由 `services/control` 的 validator tests 覆盖。
