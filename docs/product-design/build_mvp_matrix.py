# -*- coding: utf-8 -*-
"""Build the MVP feature / permission / acceptance matrix workbook."""

from __future__ import annotations

import math
from pathlib import Path

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
from openpyxl.utils import get_column_letter

from mvp_data import AREAS, FEATURES, METRICS, PHASES, ROLES

BASE = Path(__file__).resolve().parent
OUT = BASE / "MVP产品功能与权限矩阵_v0.21.0.xlsx"

TEAL = "0B5D64"
TEAL_LIGHT = "EAF4F4"
INK = "132B3C"
MUTED = "596B77"
LINE = "D6DFE5"
WHITE = "FFFFFF"
ZEBRA = "F4F9F8"
AMBER = "A56A1F"
AMBER_LIGHT = "FBF2E2"
GREEN = "237A57"
GREEN_LIGHT = "E9F4EE"
RED = "A9433B"
RED_LIGHT = "F9EBE8"

THIN = Side(style="thin", color=LINE)
BORDER = Border(left=THIN, right=THIN, top=THIN, bottom=THIN)


def title(ws, cols: int, text: str, subtitle: str) -> None:
    ws.merge_cells(start_row=1, start_column=1, end_row=1, end_column=cols)
    c = ws.cell(1, 1, text)
    c.font = Font(name="PingFang SC", size=19, bold=True, color=INK)
    c.alignment = Alignment(vertical="center")
    ws.row_dimensions[1].height = 34
    ws.merge_cells(start_row=2, start_column=1, end_row=2, end_column=cols)
    c = ws.cell(2, 1, subtitle)
    c.font = Font(name="PingFang SC", size=9, color=MUTED)
    c.alignment = Alignment(vertical="center")
    ws.row_dimensions[2].height = 22
    ws.sheet_view.showGridLines = False
    ws.freeze_panes = "A4"


def header(ws, row: int, labels: list[str], widths: list[int]) -> None:
    for i, label in enumerate(labels, 1):
        c = ws.cell(row, i, label)
        c.font = Font(name="PingFang SC", size=10, bold=True, color=WHITE)
        c.fill = PatternFill("solid", fgColor=TEAL)
        c.alignment = Alignment(horizontal="center", vertical="center", wrap_text=True)
        c.border = BORDER
        ws.column_dimensions[get_column_letter(i)].width = widths[i - 1]
    ws.row_dimensions[row].height = 28
    ws.auto_filter.ref = f"A{row}:{get_column_letter(len(labels))}{row}"


def body(ws, start_row: int, rows: list[list[str]], widths: list[int], *, center_cols: set[int] | None = None,
         fills: list[str | None] | None = None) -> int:
    center_cols = center_cols or set()
    for ri, row in enumerate(rows, start_row):
        fill = fills[ri - start_row] if fills and ri - start_row < len(fills) and fills[ri - start_row] else (ZEBRA if (ri - start_row) % 2 else WHITE)
        max_lines = 1
        for ci, val in enumerate(row, 1):
            c = ws.cell(ri, ci, val if val is not None else "")
            c.font = Font(name="PingFang SC", size=9.2, color=INK)
            c.alignment = Alignment(vertical="top", wrap_text=True, horizontal="center" if ci in center_cols else "left")
            c.fill = PatternFill("solid", fgColor=fill)
            c.border = BORDER
            if val:
                max_lines = max(max_lines, math.ceil(len(str(val)) / max(8, widths[ci - 1] * 1.3)))
        ws.row_dimensions[ri].height = min(120, max(20, 16 * max_lines + 6))
    end = start_row + len(rows)
    if rows:
        ws.auto_filter.ref = f"A{start_row - 1}:{get_column_letter(len(widths))}{end - 1}"
    return end


def note(ws, row: int, text: str) -> None:
    ws.cell(row, 1, text).font = Font(name="PingFang SC", size=8.3, color=MUTED, italic=True)
    ws.cell(row, 1).alignment = Alignment(wrap_text=True, vertical="top")


def sheet_readme(wb: Workbook) -> None:
    ws = wb.active
    ws.title = "00_阅读说明"
    title(ws, 6, "灵构 LoomAI · MVP 产品功能与权限矩阵", "v0.21.0 · 2026-12-23 · 内部资料 / MVP 评审稿")
    ws.column_dimensions["A"].width = 22
    ws.column_dimensions["B"].width = 100
    info = [
        ("文档名称", "灵构 AI 低代码平台 MVP 产品设计文档 · 配套矩阵"),
        ("版本 / 日期", "v0.21.0 / 2026-12-23"),
        ("事实依据", "v0.21.0 代码、Flyway V1–V18、OpenAPI 159 operations / 154 schemas、docs/verification.md"),
        ("主文档", "MVP产品设计文档_v0.21.0.docx / .pdf"),
        ("用途", "范围确认、研发与测试追踪、演示与验收、后续迭代基线"),
        ("口径", "“已实现”表示当前代码存在并有 smoke / 自动化测试证据；不等同于生产终态。"),
    ]
    r = 4
    for k, v in info:
        ws.cell(r, 1, k).font = Font(name="PingFang SC", size=9.5, bold=True, color=TEAL)
        ws.cell(r, 1).border = BORDER
        ws.cell(r, 2, v).font = Font(name="PingFang SC", size=9.5, color=INK)
        ws.cell(r, 2).alignment = Alignment(wrap_text=True, vertical="top")
        ws.cell(r, 2).border = BORDER
        ws.row_dimensions[r].height = 28 if len(v) < 70 else 44
        r += 1
    r += 1
    ws.cell(r, 1, "SHEET INDEX").font = Font(name="PingFang SC", size=9, bold=True, color=TEAL)
    r += 1
    header(ws, r, ["Sheet", "内容"], [22, 100])
    rows = [
        ["01_MVP能力域", "11 个能力域及功能数量"],
        ["02_MVP功能清单", "67 条已实现功能及验收/实现证据"],
        ["03_角色权限矩阵", "7 个平台角色的动作并集、SoD 说明"],
        ["04_状态机与门禁", "关键对象状态、触发动作、门禁"],
        ["05_阶段路线", "六个已交付阶段与版本"],
        ["06_指标字典", "可观测性指标口径与接入状态"],
        ["07_验收记录", "关键端到端 smoke 场景与结果"],
        ["08_边界与风险", "当前边界、风险与下一阶段候选"],
    ]
    body(ws, r + 1, rows, [24, 100])
    r += len(rows) + 4
    note(ws, r, "建议阅读顺序：先看主文档 01–06 章了解闭环，再按本工作簿 02 逐条核对功能，按 03 查看权限，按 07 复核验收证据。")
    ws.freeze_panes = "A4"


def sheet_areas(wb: Workbook) -> None:
    ws = wb.create_sheet("01_MVP能力域")
    title(ws, 5, "MVP 能力域", "11 个能力域 · 67 条功能 / 证据见 02_MVP功能清单")
    header(ws, 4, ["编码", "能力域", "功能数", "MVP 范围摘要", "状态"], [10, 28, 9, 85, 12])
    summary = {
        "REQ": "需求提交、确定性摘要、澄清、AppSpec 版本 / H1、附件解析",
        "GEN": "依赖 DAG、确定性生成、provenance、覆盖证据、参考应用导入",
        "DES": "Form/Process/Rule/View 设计器、语义 Diff、ChangeSet、锁、版本历史",
        "VAL": "G0–G4、TestCase 模拟、自动生成/修复、G5、评测集与回归门",
        "AGT": "AgentScope、Verification Run、模型策略/脱敏/真实调用/降级",
        "RUN": "流程实例版本绑定、runtime task 动作、SLA timer、通知、任务中心、迁移",
        "AST": "field_suggestion / task_summary / answer / next_action、反馈与降级",
        "REL": "Release、preflight 8 项、H3、notes/impact、灰度路由、自动暂停、回滚",
        "GOV": "身份/权限、租户隔离、幂等/outbox、审计封存、数据主体、留存、可观测性",
        "MEM": "决策/术语/约束、来源/有效期、确认上下文、运行态引用",
        "AIC": "项目 AI 预算、消费台账、模型门禁、调整审计、AgentRun 并发、成本指标",
    }
    rows = [[code, name, str(sum(1 for f in FEATURES if f[1] == code)), summary[code], "已实现"] for code, name in AREAS]
    body(ws, 5, rows, [10, 28, 9, 85, 12], center_cols={1, 3, 5})
    note(ws, 5 + len(rows) + 2, "“已实现”为当前 v0.21.0 MVP 基线，不代表所有生产级边界均已补齐；详见 08_边界与风险。")


def sheet_features(wb: Workbook) -> None:
    ws = wb.create_sheet("02_MVP功能清单")
    title(ws, 5, "MVP 功能清单 · 67 条", "用于范围确认、验收追踪与迭代基线；编号与主文档附录 A 一致")
    header(ws, 4, ["编号", "能力域", "功能", "验收 / 实现证据", "状态"], [13, 15, 27, 73, 10])
    names = dict(AREAS)
    rows = [[fid, names[a], feat, ev, "已实现"] for fid, a, feat, ev in FEATURES]
    end = body(ws, 5, rows, [13, 15, 27, 73, 10], center_cols={1, 5})
    # subtle color bands by area for scanability
    fills = []
    for _, a, _, _ in FEATURES:
        fills.append({"REQ": "F3F8F8", "GEN": "FFFFFF", "DES": "F3F8F8", "VAL": "FFFFFF", "AGT": "F3F8F8",
                      "RUN": "FFFFFF", "AST": "F3F8F8", "REL": "FFFFFF", "GOV": "F3F8F8", "MEM": "FFFFFF", "AIC": "F3F8F8"}[a])
    # re-apply one subtle fill over alternating; status stays via plain text
    for ri in range(5, end):
        for ci in range(1, 6):
            ws.cell(ri, ci).fill = PatternFill("solid", fgColor=fills[ri - 5])
    note(ws, end + 2, "筛选可基于编号 / 能力域 / 状态。完整验收命令与结果：docs/verification.md。")


def sheet_permissions(wb: Workbook) -> None:
    ws = wb.create_sheet("03_角色权限矩阵")
    title(ws, 11, "平台角色权限矩阵 · action 能力并集", "来源：PlatformRole.java / AccessService；项目级应用角色不授予平台动作")
    roles = ["platform_admin", "app_owner", "builder", "business_owner", "release_approver", "runtime_user", "auditor"]
    labels = ["平台管理员", "应用所有者", "构建者", "业务负责人", "发布审批人", "运行用户", "审计员"]
    headers = ["动作", "中文说明"] + labels + ["SoD / 说明"]
    header(ws, 4, headers, [24, 30, 13, 13, 10, 12, 12, 10, 11, 10, 38])
    permissions = {
        "platform_admin": {"tenant.manage", "tenant.user.manage", "tenant.sso.manage", "tenant.model_gateway.manage",
                           "tenant.connector.manage", "tenant.quota.manage", "role.assign", "audit.read"},
        "app_owner": {"project.read", "project.create", "project.archive", "project.member.read", "project.member.manage",
                      "project.audit.read", "spec.edit", "artifact.edit", "test.run", "change.request", "change.accept.r1r2",
                      "release.request", "release.read", "runtime.access"},
        "builder": {"project.read", "spec.edit", "artifact.edit", "test.run", "change.request", "change.accept.r1r2",
                    "release.request", "release.read"},
        "business_owner": {"project.read", "spec.confirm", "change.accept.r1r2", "release.read"},
        "release_approver": {"project.read", "release.read", "release.approve", "release.pause", "project.audit.read"},
        "runtime_user": {"runtime.access"},
        "auditor": {"audit.read", "audit.export", "project.read", "project.audit.read", "release.read"},
    }
    order = [
        ("tenant.manage", "租户管理"), ("tenant.user.manage", "租户用户管理"), ("tenant.sso.manage", "SSO 管理"),
        ("tenant.model_gateway.manage", "模型网关策略"), ("tenant.connector.manage", "连接器管理"),
        ("tenant.quota.manage", "租户配额"), ("role.assign", "角色分配"), ("audit.read", "审计读取"),
        ("audit.export", "审计导出 / 封存"), ("project.read", "项目读取"), ("project.create", "项目创建"),
        ("project.archive", "项目归档"), ("project.member.read", "成员读取"), ("project.member.manage", "成员管理"),
        ("project.audit.read", "项目审计读取"), ("spec.edit", "编辑需求 / AppSpec"), ("spec.confirm", "H1 规格确认"),
        ("artifact.edit", "编辑工件"), ("test.run", "测试运行"), ("change.request", "提出变更"),
        ("change.accept.r1r2", "H2 变更接受"), ("release.request", "发布请求"), ("release.read", "发布读取"),
        ("release.approve", "H3 发布审批"), ("release.pause", "暂停灰度"), ("runtime.access", "运行态访问"),
    ]
    rows = []; notes = {
        "role.assign": "仅平台管理员；不可授权超出租户能力。",
        "audit.read": "平台管理员默认审计读取；不等于可编辑审计。",
        "audit.export": "审计员包含；导出会创建 hash-chain seal。",
        "change.accept.r1r2": "取决于授权范围；申请与接受冲突由服务端保护。",
        "release.request": "应用所有者 / 构建者可提出。",
        "release.approve": "仅 release_approver；需 applicant ≠ approver。",
        "release.pause": "仅 release_approver；写审计。",
        "runtime.access": "运行用户 / 应用所有者；还需应用内角色与行级权限。",
        "spec.confirm": "业务负责人 H1；也可由具备授权者执行。",
        "artifact.edit": "平台管理员默认没有；需显式项目角色。",
    }
    for action, label in order:
        rows.append([action, label] + ["✓" if action in permissions[r] else "—" for r in roles] + [notes.get(action, "")])
    end = body(ws, 5, rows, [24, 30, 13, 13, 10, 12, 12, 10, 11, 10, 38], center_cols=set(range(3, 10)))
    # center checkmarks / em-dashes fill
    for ri in range(5, end):
        for ci in range(3, 10):
            c = ws.cell(ri, ci)
            c.font = Font(name="PingFang SC", size=10, bold=(c.value == "✓"), color=GREEN if c.value == "✓" else "B7C4CA")
            if c.value == "✓":
                c.fill = PatternFill("solid", fgColor=GREEN_LIGHT)
    r = end + 2
    note(ws, r, "角色是能力的并集；同一用户可有多个角色。平台角色≠应用内业务角色（如采购专员/总经理），后者由 AppSpec/PermissionPolicy 定义。")
    note(ws, r + 1, "platform_admin 不默认拥有 artifact.edit / release.approve；release.approve 必须带 submittedBy 做 SoD，且 H3/promote 再次核验。")
    ws.freeze_panes = "C5"


def sheet_states(wb: Workbook) -> None:
    ws = wb.create_sheet("04_状态机与门禁")
    title(ws, 6, "关键对象状态机与门禁", "真实状态来自现行代码 / 迁移约束；大写 H1/H2/H3 为人工关口")
    header(ws, 4, ["对象", "状态 / 演变", "触发条件 / 动作", "门禁", "说明"], [22, 43, 43, 20, 46])
    rows = [
        ["Requirement / AppSpec", "draft → confirmed → superseded", "澄清回答 → AppSpec 编辑 → confirm → 新版 confirm", "H1 spec.confirm", "阻断问题清零；confirmed 不可编辑；旧版本 superseded"],
        ["ChangeSet", "draft → in_review → applied", "创建 → validate → 原子组决定 → apply", "H2 + G0–G4", "OCC If-Match/baseRevision；blocked 禁止 apply；锁冲突"],
        ["Validation", "passed / warned / blocked", "validate 当前 candidate digest", "G0–G4", "blocked 阻断；stale digest 不可 apply"],
        ["AgentRun", "queued → planning → verifying → generating → review_ready / failed / cancelled", "create → execute → tool calls → result/cancel", "AgentScope + tool budget + concurrency", "不自动 apply；capability 取用户权限交集"],
        ["ProcessInstance / Task", "running / completed / cancelled；open → completed / rejected / cancelled", "start → approve/reject/transfer/withdraw/cancel", "runtime.access + 应用角色", "实例启动固定 releaseId / releaseVersion"],
        ["Runtime Timer / Notification", "scheduled → fired / cancelled；unread / read", "到达 dueAt / 任务终结 / 已读", "SLA 规则", "到期写 task_overdue + sla_breached + 审计"],
        ["Release / Deployment", "candidate → ready → approved → canary → active → paused → rolled_back / superseded；deployment canary/active/paused/rolled_back/failed", "promote → traffic → health → pause → rollback", "H3 + preflight passed", "prod 必须有 approved、未消费 approvalId；active/canary/paused 可回滚"],
        ["ReleaseApproval", "pending → approved / rejected；approved → consumed", "request → decide → prod promote", "release.approve + SoD", "requested_by ≠ decided_by；summary 快照冻结；consumed_at 一次性"],
        ["ProjectMemory", "proposed → confirmed → expired", "create/edit → confirm → expire / 遗忘", "spec.confirm / project.member.manage", "编辑重置 proposed；expired 不进入 context；DELETE 物理遗忘"],
        ["DataSubjectRequest", "pending → completed / failed（另有 processing）", "create → execute", "project.member.manage / role.assign", "export/delete/withdraw_consent；审计保留"],
        ["AIBudget / Ledger", "disabled / ok / warning / exceeded；monthly sum +/- adjustment", "PUT budget → invoke → adjust", "project.member.manage / role.assign", "调用前预算门禁；模型成功后按 usage 写 ledger"],
    ]
    body(ws, 5, rows, [22, 43, 43, 20, 46], center_cols={4})
    note(ws, 5 + len(rows) + 2, "此表为产品视角摘要；逐条状态约束和错误码以代码与 OpenAPI 为准。")


def sheet_phases(wb: Workbook) -> None:
    ws = wb.create_sheet("05_阶段路线")
    title(ws, 5, "已交付的六个阶段", "v0.16.0 → v0.21.0 · 当前迭代基线")
    header(ws, 4, ["阶段", "版本", "主题", "关键交付", "状态"], [10, 11, 24, 90, 10])
    rows = [[a, b, c, d, "已交付"] for a, b, c, d in PHASES]
    body(ws, 5, rows, [10, 11, 24, 90, 10], center_cols={1, 2, 5})


def sheet_metrics(wb: Workbook) -> None:
    ws = wb.create_sheet("06_指标字典")
    title(ws, 4, "可观测性指标与口径", "来自 ObservabilityService / RequestMetricsFilter / 业务表")
    header(ws, 4, ["指标", "定义 / 计算", "数据来源", "状态"], [23, 56, 48, 26])
    rows = [[a, b, c, d] for a, b, c, d in METRICS]
    body(ws, 5, rows, [23, 56, 48, 26], center_cols={4})
    note(ws, 5 + len(rows) + 2, "请求指标为进程内计数器，重启清零；业务指标来自持久化表。告警为实时计算，未接外部监控/值班通知。")


def sheet_acceptance(wb: Workbook) -> None:
    ws = wb.create_sheet("07_验收记录")
    title(ws, 5, "关键验收场景 · 已执行 smoke", "场景摘要与 v0.21.0 的验证结果；完整命令见 docs/verification.md")
    header(ws, 4, ["编号", "验收场景", "预期结果", "验证结果", "状态"], [9, 33, 52, 52, 10])
    rows = [
        ["A1", "H1 规格门", "阻断清零才可 confirm；confirmed 不可改", "fresh seed 需求 + 澄清确认路径；AppSpec 确认/新版本 supersede 通过", "通过"],
        ["A2", "H2 变更门", "无决策 / 冲突 / blocked 拒绝；通过后 revision/outbox/audit 同事务", "ChangeSet 校验 + 原子组 + OCC + apply smoke 通过", "通过"],
        ["A3", "覆盖与发布门", "P0 TestCase 缺失触发 G5 blocker", "auto-fix 生成 3 TestCases + 模拟；preflight 8 项 passed", "通过"],
        ["A4", "H3 SoD", "自审拒绝；无 approvalId 不能 prod；批准后一次性消费", "无 approvalId 409 H3_APPROVAL_REQUIRED；非 release.approve 403；...0005 approve 200；promote active/consumed", "通过"],
        ["A5", "灰度路由", "稳定 bucket：canary 或 baseline", "80 keys → 7 canary /73 baseline；样本 bucket 3→v2，11→v1；重复一致", "通过"],
        ["A6", "自动暂停", "health 阈值触发 paused 并审计，canary 回退 baseline", "blockingEvents 2/1 → paused；同 key 回 CANARY_PAUSED_BASELINE；审计 auto_paused", "通过"],
        ["A7", "回滚", "影响预览给出在途实例/任务/timer；回滚不静默迁移", "回滚影响 1 instance/1 task/1 timer；暂停状态回滚 v1 active；route v1 active 100%", "通过"],
        ["A8", "数据主体", "export 可读；delete 清除并撤销访问", "export sessions=1/roles=1；delete 删除 session、consent、撤销角色；旧 token 401 新登录 404", "通过"],
        ["A9", "审计封存", "append-only；seal verify 通过", "UPDATE audit_event 被 trigger 拒绝；export/verify rootHash 一致；CSV 带头", "通过"],
        ["A10", "AI 预算", "usage 计费；超额 409；80% warning", "500/300 tokens → 1100 micros；预算 1000 → 第二次 409；预算 1500+adjust→1200/80% warning", "通过"],
        ["A11", "并发限制", "超出 maxConcurrentAgentRuns 409", "scope 201；run1 201 queued；run2 409 AGENT_CONCURRENCY_LIMIT；取消 run1", "通过"],
        ["A12", "项目记忆", "proposed→confirmed→expired；context 仅 confirmed；运行态回答引用", "confirm/expiry/forget；runtime answer citations 包含 project_memory", "通过"],
    ]
    body(ws, 5, rows, [9, 33, 52, 52, 10], center_cols={1, 5})
    note(ws, 5 + len(rows) + 2, "v0.21.0：Flyway V1–V18 · 50 后端测试 · make verify PASSED · OpenAPI 159 operations / 154 schemas · console typecheck/build passed。")


def sheet_risks(wb: Workbook) -> None:
    ws = wb.create_sheet("08_边界与风险")
    title(ws, 5, "当前边界、风险与下一阶段候选", "不要把 MVP 基线当作生产终态")
    header(ws, 4, ["领域", "当前边界 / 风险", "影响", "当前缓解 / 决策", "下一阶段候选"], [16, 58, 28, 42, 31])
    rows = [
        ["生产运行时", "未接 Flowable/lowcode-bpm；并行、会签、服务任务、补偿、SSE 未实现", "复杂流程能力有限", "自研持久化 Task/Timer 引擎支撑 MVP 闭环", "Flowable 生产执行与并行/会签"],
        ["灰度路由", "控制面决策并接入实例启动，不是外部网关真实转发；健康数据由调用方上报", "不是端到端网络级流量治理", "稳定 bucket + baseline + 自动暂停 + 审计", "接入负载均衡器/网关与真实监控"],
        ["字段脱敏", "分类 + mask-preview；未在所有读 API 强制", "敏感数据读风险", "治理 API 与预览；模型网关 redaction 已存在", "全业务 API 强制字段级授权脱敏"],
        ["留存与法务", "purge 为管理 API，无持久化调度 runner；无法律保全", "生命周期不完整", "可审计清理；审计不删除", "调度器、法律保全、恢复演练"],
        ["发布审批", "H3 单审批人；无多级会签/撤回/过期；回滚不新建 H3", "审批灵活性有限", "SoD + 一次性 approvalId + 审批快照", "多级会签、审批撤回/过期"],
        ["项目记忆", "LIKE 检索；仅运行态 answer 自动引用；生成/模型 prompt 未注入", "记忆复用范围有限", "来源、确认、有效期、遗忘已闭环", "embedding 检索、生成注入、记忆评估"],
        ["AI 成本", "并发 count→insert 非原子；成本为线性 token 用量，不含固定费用/重试/缓存", "高并发可能超限 / 成本偏差", "月度门禁 + summary + ledger + alert", "原子配额、成本归因、多级预算审批"],
        ["集成/协作", "无连接器/外部副作用；无模板复用、评论、反馈聚类、需求迭代", "P2 规模化能力未覆盖", "核心闭环已闭环", "连接器、模板、评论、反馈聚类、需求迭代"],
        ["可观测/运维", "请求指标内存重启清零；无外部监控/值班/备份恢复演练", "生产运营不足", "overview/alerts/TTFV/成本指标 + audit", "Prometheus/OpenLog/on-call/备份恢复"],
    ]
    body(ws, 5, rows, [16, 58, 28, 42, 31], center_cols={1})
    note(ws, 5 + len(rows) + 2, "风险不阻断当前 MVP 评审，但应在规模化阶段按影响排序补齐；每项变更需回到契约、迁移、验证记录与 UI 同步。")


def add_legend(wb: Workbook) -> None:
    ws = wb["00_阅读说明"]
    r = ws.max_row + 2
    ws.cell(r, 1, "LEGEND").font = Font(name="PingFang SC", size=9, bold=True, color=TEAL)
    ws.cell(r + 1, 1, "已实现").fill = PatternFill("solid", fgColor=GREEN_LIGHT)
    ws.cell(r + 1, 2, "当前代码存在且有 smoke / 自动化测试证据")
    ws.cell(r + 2, 1, "未实现 / 边界").fill = PatternFill("solid", fgColor=AMBER_LIGHT)
    ws.cell(r + 2, 2, "明确不在当前 MVP 的生产级能力，见 08_边界与风险")


def main() -> None:
    wb = Workbook()
    sheet_readme(wb)
    sheet_areas(wb)
    sheet_features(wb)
    sheet_permissions(wb)
    sheet_states(wb)
    sheet_phases(wb)
    sheet_metrics(wb)
    sheet_acceptance(wb)
    sheet_risks(wb)
    add_legend(wb)
    for ws in wb.worksheets:
        ws.sheet_properties.pageSetUpPr.fitToPage = True
        ws.page_setup.fitToWidth = 1
        ws.page_setup.fitToHeight = 0
    wb.save(OUT)
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes), sheets={len(wb.sheetnames)}")


if __name__ == "__main__":
    main()
