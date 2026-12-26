# 纯手工参考应用（IR only）

两个不调用生成模型、全部由人工编写的参考应用：

| 目录 | 场景 | IR 文档 |
|---|---|---|
| `expense-reimbursement/` | 采购付款申请：金额 >= 50000 加总经理审批 | AppSpec / FormDef / RuleSet / ProcessDef / ViewDef / PermissionPolicy / TestCase |
| `leave-request/` | 员工请假：>= 3 天加总监审批 | 同上 7 种 |

约定：

- `appspec.json` 为需求规格；其他六份 artifact 通过 `appSpecRef` 关联。
- 所有字段、节点、规则行、列、授权都用稳定 ID；页面展示用 label，Diff 不应把重命名当成删除新增。
- 文档只包含 v0.1 IR，不含 UI 专属布局元数据、密钥或模型提示词。
- 参考应用的发行流程：读取当前工件 → 构建发布 manifest → `dev` → `staging` → `prod`（独立审批人）→ 可选回退上一生产版本。
  API 见根 README 的“发布与回滚”小节。

这两套文件同时被 `contracts/scripts/verify.mjs` 逐份用对应 JSON Schema wrapper 校验。
