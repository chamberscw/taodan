# -*- coding: utf-8 -*-
"""Build the current MVP product-design DOCX (v0.21.0).

Usage:
    python build_mvp_design_doc.py
    python build_mvp_design_doc.py --pages toc_pages.json

The optional pages file is used for a second pass so that the printed
table-of-contents page numbers match the rendered PDF body pages.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

BASE = Path(__file__).resolve().parent
DESIGN_SRC = BASE.parents[2] / "灵构AI低代码平台_设计文档包_V1.0" / "07_源文件"
if str(DESIGN_SRC) not in sys.path:
    sys.path.insert(0, str(DESIGN_SRC))

from docx_book import Book, INK, INK_SOFT, MUTED, SLATE, TEAL, WHITE  # noqa: E402
from mvp_data import AREAS, FEATURES, GLOSSARY, METRICS, PHASES, ROLES  # noqa: E402

OUT = BASE / "MVP产品设计文档_v0.21.0.docx"
COVER = BASE / "assets" / "mvp_cover.png"
TOC_TITLES = BASE / "toc_titles.json"


def make_cover() -> None:
    COVER.parent.mkdir(parents=True, exist_ok=True)
    w, h = 1900, 2690
    img = Image.new("RGB", (w, h), "#f4f9f8")
    d = ImageDraw.Draw(img, "RGBA")
    # calm vertical wash
    for y in range(h):
        t = y / h
        r = int(247 - 18 * t)
        g = int(251 - 9 * t)
        b = int(250 - 10 * t)
        d.line([(0, y), (w, y)], fill=(r, g, b))
    d.rectangle((0, 0, 72, h), fill="#0b5d64")
    d.rectangle((0, 0, w, 28), fill="#0b5d64")
    # abstract orbit / threshold rings
    d.ellipse((1110, 250, 2400, 1540), outline=(14, 124, 134, 55), width=68)
    d.ellipse((1330, 470, 2180, 1320), outline=(166, 124, 59, 65), width=14)
    d.ellipse((1425, 565, 2085, 1225), fill=(234, 244, 244, 210))
    d.ellipse((1530, 670, 1980, 1120), fill=(14, 124, 134, 38))
    # grid ticks at the right edge
    for yy in range(150, 1950, 34):
        d.line([(1800 + (yy % 4) * 8, yy), (1840 + (yy % 4) * 8, yy)], fill=(14, 124, 134, 90), width=3)

    medium = "/System/Library/Fonts/STHeiti Medium.ttc"
    light = "/System/Library/Fonts/STHeiti Light.ttc"
    helv = "/System/Library/Fonts/Helvetica.ttc"
    d.text((165, 185), "L O O M A I   /   P R O D U C T   D E S I G N", font=ImageFont.truetype(helv, 33), fill="#0e7c86")
    d.text((165, 370), "灵构 AI", font=ImageFont.truetype(medium, 214), fill="#132b3c")
    d.text((165, 610), "低代码平台", font=ImageFont.truetype(medium, 186), fill="#132b3c")
    d.line((165, 905, 990, 905), fill="#0e7c86", width=14)
    d.text((165, 960), "MVP 产品设计文档", font=ImageFont.truetype(medium, 103), fill="#095b63")
    d.text((165, 1120), "从一句话需求到可审计上线", font=ImageFont.truetype(medium, 66), fill="#243d4c")
    d.text((165, 1225), "AI-native low-code  ·  verifiable  ·  governable", font=ImageFont.truetype(helv, 34), fill="#596b77")
    # slim summary rail
    d.rectangle((165, 1490, 880, 1805), fill=(255, 255, 255, 170), outline=(214, 223, 229, 255), width=3)
    d.text((220, 1535), "CURRENT MVP  /  SIX-STAGE DELIVERY", font=ImageFont.truetype(helv, 26), fill="#0e7c86")
    d.text((220, 1600), "需求 · 生成 · 变更 · 验证 · 发布 · 运行", font=ImageFont.truetype(medium, 40), fill="#132b3c")
    d.text((220, 1680), "身份治理 · 数据保护 · 可观测性", font=ImageFont.truetype(light, 39), fill="#243d4c")
    d.text((220, 1750), "项目记忆 · AI 预算与成本", font=ImageFont.truetype(light, 39), fill="#243d4c")
    d.text((165, 2210), "v0.21.0", font=ImageFont.truetype(helv, 106), fill="#095b63")
    d.text((165, 2355), "2026-12-23   ·   内部资料 / MVP 评审稿", font=ImageFont.truetype(light, 36), fill="#596b77")
    d.text((165, 2425), "文档编号  LMA-PRD-MVP-00   ·   依据 v0.21.0 已实现代码与验证记录", font=ImageFont.truetype(light, 30), fill="#6e7f8a")
    # footer accent
    d.line((165, 2520, 1750, 2520), fill="#d6dfe5", width=3)
    d.text((165, 2555), "CONFIDENTIAL   /   PRODUCT REVIEW DRAFT", font=ImageFont.truetype(helv, 27), fill="#6e7f8a")
    img.save(COVER, "PNG")


def role_table(b: Book) -> None:
    b.table(["角色", "角色域", "主要职责 / 能力", "边界"],
            ROLES, [2.5, 2.9, 7.0, 4.4], font_size=8.0, first_col_bold=True,
            header_fill="095B63", after=2)
    b.footnote("角色是能力的并集；同一用户可同时拥有平台级与项目级角色。生产发布另有申请人与审批人 SoD 检查。")


def build(pages: list[int] | None = None) -> Book:
    b = Book(
        title="灵构 AI 低代码平台 MVP 产品设计文档",
        short_title="灵构 LoomAI · MVP 产品设计文档",
        subtitle="从一句话需求到可审计上线的 AI 原生低代码闭环",
        code="LMA-PRD-MVP-00",
        version="v0.21.0",
        date="2026-12-23",
        cover_image=COVER,
        classification="内部资料 · MVP 评审稿",
    )

    # ---------------- 01 ----------------
    b.h1("01", "产品定位与设计目标", "PRODUCT POSITIONING")
    b.lead("本文件描述截至 v0.21.0 已经实现并可验收的 MVP，不是未来蓝图。MVP 的主线是：需求 → AppSpec → 生成 → 设计/变更 → 验证 → H3 发布 → 运行 → 辅助，并在两端补齐身份权限、数据保护、审计与成本治理。")
    b.h2("1.1", "文档定位与阅读方式")
    b.bullets([
        "文档对象：产品、设计、研发、测试、实施与验收评审人；可用于功能范围确认、演示脚本、验收和后续迭代基线。",
        "事实来源：当前仓库 v0.21.0 的代码、迁移 V1–V18、OpenAPI 契约、React 控制台页面和 docs/verification.md。",
        "阅读顺序：第 2–5 章理解用户与闭环；第 6 章阅读详细功能设计；第 7–8 章确认权限、非功能与验收；附录 A 给出逐条功能清单。",
        "文档中“已实现”表示当前代码存在、已通过接口 smoke 或自动化测试；“边界”表示仍未达到生产级的剩余工作。",
    ])
    b.h2("1.2", "要解决的问题")
    b.bullets([
        "需求到上线链条长：需求、规格、表单、流程、规则和视图之间容易出现语义漂移，缺少同一套可追溯的对象。",
        "AI 产出难以被信任：如果只给自然语言结果，业务负责人无法确认来源、验证约束和影响范围。",
        "变更与发布缺少门禁：没有原子组、版本冲突保护、发布前检查与独立审批，生产切换不可控。",
        "运行态版本混乱：在途实例与新实例的版本绑定不清，迁移成本不可见；灰度、暂停、回滚缺少明确边界。",
        "治理证据不完整：权限、审计、数据保护、成本和可观测指标分散，无法形成可以复核的证据链。",
    ])
    b.h2("1.3", "产品定义与价值主张")
    b.p("灵构 LoomAI 是面向组织内部的 AI 原生低代码应用构建与运行平台。它在项目空间把自然语言业务需求转成可审查的 FormDef / ProcessDef / RuleSet / ViewDef / PermissionPolicy，经 ChangeSet、确定性验证、测试模拟、H3 审批、灰度与回滚后，在持久化任务运行时中执行，并为经办人提供可降级的运行态辅助。", size=10.3)
    b.bullets([
        "对业务负责人：一张 AppSpec 和一组可审查变更，把“我想要什么”变成可确认的范围。",
        "对构建者：结构化设计器、ChangeSet、分层校验与自动测试，让改动可合并、可回退。",
        "对发布审批人：preflight、发布说明、影响预览、灰度路由与自动暂停，让上线有证据。",
        "对运行用户：任务中心、SLA 提醒、可引用的辅助建议，基础流程不依赖模型。",
        "对审计与平台管理员：统一权限、不可变审计、数据主体请求、可观测性和 AI 预算。",
    ])
    b.h2("1.4", "MVP 设计原则")
    b.callout("MVP 判定标准", [
        "确定性优先：生成、校验、状态机和发布路由都有确定性规则；模型输出不是唯一事实来源。",
        "证据链闭合：provenance → validation → test → approval → deployment → audit，关键决策可回溯。",
        "人工决策不可绕过：H1（AppSpec）、H2（变更接受）、H3（生产发布）分别由明确角色确认。",
        "不可变与显式迁移：release manifest 不可变；实例启动固定版本；在途迁移必须预检并显式执行。",
        "默认拒绝与职责分离：权限集中拦截；申请人不能审批自己的生产发布；高风险动作留审计。",
        "可降级与可度量：AI 不可用时仍可手工办理；请求、质量、发布、回滚和成本可观测。",
    ])

    # ---------------- 02 ----------------
    b.h1("02", "用户、角色与协作边界", "USERS & ACCOUNTABILITY")
    b.h2("2.1", "核心用户")
    b.p("MVP 覆盖七类平台用户。应用内的业务角色（例如采购专员、部门经理、总经理）由 AppSpec / PermissionPolicy 定义，用于运行态任务与字段权限；它们不等同于平台角色。")
    role_table(b)
    b.h2("2.2", "关键协作分工")
    b.table(
        ["阶段", "主责", "参与", "门禁 / 交付"],
        [
            ["需求与规格", "业务负责人", "需求提出人、构建者", "H1：AppSpec confirm；澄清阻断清零"],
            ["生成计划", "构建者 / 应用所有者", "业务负责人", "DAG 任务完成，覆盖证据可见"],
            ["设计与变更", "构建者", "业务负责人、发布审批人", "H2：原子组决策 + G0–G4；OCC 乐观锁"],
            ["验证与测试", "构建者 / 质量负责人", "Agent、业务负责人", "TestCase 模拟、G5 P0 覆盖、评测回归"],
            ["生产发布", "应用所有者", "发布审批人、业务负责人", "H3：独立审批 / preflight passed"],
            ["运行与审批", "运行用户", "经办人、审批人、管理者", "任务 approve/reject/transfer；SLA 通知"],
            ["审计与平台治理", "审计员 / 平台管理员", "应用所有者", "只读审计、导出封存、角色和预算配置"],
        ],
        [2.5, 3.0, 3.8, 7.5], font_size=8.1, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("2.3", "职责分离（SoD）")
    b.bullets([
        "release.approve 仅由 release_approver 持有；platform_admin 不默认拥有它，也不默认拥有 artifact.edit。",
        "生产发布必须有同 release 的 active staging、最新 passed preflight 以及已通过且未消费的 H3 approvalId。",
        "H3 审批要求请求人不是决定人；审批记录记录 requested_by、decided_by、时间、意见与 consumed_at。",
        "H1 确认使用 spec.confirm；H2 使用 change.accept.r1r2 与原子组决策；不同门禁对应不同动作能力。",
    ])

    # ---------------- 03 ----------------
    b.h1("03", "MVP 范围与不在范围", "SCOPE & NON-GOALS")
    b.h2("3.1", "MVP 能力地图")
    b.table(
        ["能力域", "MVP 交付", "状态"],
        [
            ["需求与 AppSpec", "需求提交、摘要、澄清、AppSpec 版本/确认、附件解析", "已实现"],
            ["生成与工件", "依赖 DAG、确定性生成、provenance、覆盖证据、参考应用", "已实现"],
            ["设计器与变更", "Form/Process/Rule/View 设计器、语义 Diff、ChangeSet 原子审查、锁与版本历史", "已实现"],
            ["验证与评测", "G0–G4、TestCase 模拟、自动生成与修复、G5、评测集与回归门", "已实现"],
            ["Agent 与模型网关", "AgentScope、Verification Run、checkpoint/tool log、模型路由/脱敏/真实调用", "已实现"],
            ["流程运行时", "实例、任务、动作、SLA timer、通知、任务中心、实例迁移", "已实现"],
            ["运行态辅助", "字段建议、任务摘要、制度问答、下一步建议、反馈、降级", "已实现"],
            ["发布治理", "不可变 release、preflight、H3、说明/影响、灰度路由、暂停、回滚", "已实现"],
            ["数据与可观测", "权限、租户隔离、幂等/outbox、审计封存、数据分类/DSAR/留存、metrics/alerts", "已实现"],
            ["项目记忆", "决策/术语/约束的生命周期、确认上下文、运行态引用", "已实现"],
            ["AI 成本预算", "月度预算、消费台账、模型门禁、调整审计、AgentRun 并发、成本指标", "已实现"],
        ],
        [3.5, 11.2, 2.1], font_size=8.4, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("3.2", "当前 MVP 明确不包含")
    b.bullets([
        "Flowable / lowcode-bpm 生产执行、并行/会签、服务任务、补偿、SSE。",
        "外部负载均衡器/网关的真实流量转发；当前灰度路由是控制面确定性决策并接入实例启动。",
        "集成连接器与外部系统副作用、模板与规则片段复用、评论/@ 提及、反馈聚类、需求多版本迭代。",
        "全业务 API 强制字段级脱敏；当前提供分类与脱敏预览 API。",
        "向量检索/嵌入；项目记忆当前为关键词 LIKE 检索，只在运行态 answer 路径自动引用。",
        "多级审批、审批撤回/过期、外部 Prometheus/日志平台/值班通知、数据库级原子配额。",
    ])
    b.footnote("注：“MVP 已实现”不等于“生产终态”；边界项应在后续规模化阶段补齐，详细证据见 docs/verification.md。")

    # ---------------- 04 ----------------
    b.h1("04", "产品架构与核心对象", "PRODUCT ARCHITECTURE")
    b.h2("4.1", "总体架构")
    b.p("MVP 由一个 Next.js 控制台、一个 Spring Boot 控制面、MySQL 持久化、异步 outbox worker、运行时 SLA 定时器以及 OpenAI-compatible 模型网关组成。浏览器只经控制台代理访问 /v1 控制面；控制面负责权限、状态机、版本和证据。", size=10.3)
    b.table(
        ["层", "组件", "职责"],
        [
            ["交互层", "Next.js App Router；/api 代理与 HttpOnly Cookie", "需求、设计器、ChangeSet、发布、任务、记忆、成本、可观测页面"],
            ["控制面", "Spring Boot / Java；Release、Runtime、Validation、Agent 等 service", "状态机、权限、校验、版本、路由、审计"],
            ["数据层", "MySQL；Flyway V1–V18", "租户隔离；artifact revision、change_set、release、runtime_task 等"],
            ["异步层", "OutboxWorker、LowcodeProjector、RuntimeTimerWorker", "事务后投影、通知、SLA 触发"],
            ["AI 层", "ModelGatewayService / ModelGatewayInvocationService", "策略路由、数据边界、脱敏、OpenAI-compatible 调用"],
            ["治理层", "AccessInterceptor、审计、审计封存、数据保护、可观测性", "默认拒绝、SoD、证据、指标、告警"],
        ],
        [1.7, 6.8, 8.3], font_size=8.2, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("4.2", "核心数据对象")
    b.table(
        ["对象", "含义", "关键状态 / 约束"],
        [
            ["requirement / app_spec", "需求与结构化应用规格", "draft → confirmed；旧确认版本 superseded"],
            ["artifact_revision", "不可变工件版本（Form/Process/Rule/View/Permission/Test）", "revisionNo、digest、origin、sourceChangeSetId"],
            ["change_set / atomic group", "候选修改与原子组", "in_review → applied；OCC/baseRevision；blocked 禁止 apply"],
            ["validation_run / test_simulation_run", "分层校验与模拟运行", "passed / warned / blocked；测试身份和模拟时钟"],
            ["evaluation_set_run", "版本化评测运行", "gate_passed / regression_blocked"],
            ["agent_run", "受 scope 约束的验证 Agent", "queued → planning → verifying → review_ready / failed / cancelled"],
            ["process_instance / runtime_task", "运行中的流程实例与任务", "running/completed/cancelled；open/completed/rejected/cancelled"],
            ["runtime_timer / runtime_notification", "SLA 定时器与通知", "scheduled/fired/cancelled；已读/未读"],
            ["release / release_approval / deployment", "发布、H3 审批与环境部署", "pending→approved→consumed；active/canary/paused/rolled_back"],
            ["ops.audit_event / audit_seal", "审计事件与哈希链封存", "append-only 触发器；seal rootHash/eventCount/sealedAt"],
            ["project_memory", "有来源和有效期的项目记忆", "proposed/confirmed/expired；确认需 spec.confirm"],
            ["ai_budget_policy / ai_spend_ledger", "项目预算策略与 AI 消费台账", "disabled/ok/warning/exceeded；model_invocation/manual_adjustment"],
        ],
        [4.5, 4.2, 8.1], font_size=7.8, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("4.3", "接口与一致性约定")
    b.bullets([
        "OpenAPI 3.1（159 operations / 154 schemas）为 HTTP 契约；IR v0.1 JSON Schema 约束 AppSpec、FormDef、ProcessDef、RuleSet、ViewDef、PermissionPolicy、TestCase。",
        "统一 Problem Details：稳定 code、retryable、details、traceId；响应带 X-Trace-Id。",
        "写操作遵循幂等 / OCC：Idempotency-Key、If-Match + baseRevision、VERSION_CONFLICT、VALIDATION_STALE。",
        "租户隔离：tenant_id 来自认证 WorkspaceContext，不接受客户端 tenant 覆盖；缺失/越权资源按 404 mask 处理。",
        "状态与审计同事务：artifact apply 同事务写 revision、outbox 与 audit；之后由 outbox worker 投影。",
    ])

    # ---------------- 05 ----------------
    b.h1("05", "核心闭环、门禁与状态机", "FLOW & GATES")
    b.h2("5.1", "端到端流程")
    b.table(
        ["步骤", "输入", "产品行为", "出口 / 门禁"],
        [
            ["1 需求提交", "自然语言 / 附件", "校验原文，生成确定性摘要与澄清问题", "AppSpec draft"],
            ["2 H1 规格确认", "澄清回答、AppSpec", "阻断问题清零，确认后不可变", "H1 spec.confirm"],
            ["3 生成计划", "confirmed AppSpec", "依赖 DAG；生成 permission/rule/form/process/view", "计划完成 + 覆盖证据"],
            ["4 设计 / 变更", "初始工件、设计器/局部建议", "ChangeSet + 语义 Diff + 元素锁 + OCC", "H2 atomic group + G0–G4"],
            ["5 验证 / 测试", "candidate digest", "TestCase 模拟、自动生成/修复、评测回归", "G5 P0 覆盖、回归 gate"],
            ["6 发布", "manifest / preflight", "dev → staging → prod；H3 approvalId 一次性消费", "H3 release.approve"],
            ["7 灰度 / 运行", "实例、task、routingKey", "v1/v2 路由；任务 / SLA / 通知；缺陷暂停/回滚", "runtime.access；状态机"],
            ["8 反馈治理", "结果、意见、审计", "反馈、评分、指标、告警、记忆与预算", "observability / audit"],
        ],
        [2.0, 3.2, 7.0, 4.6], font_size=7.9, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("5.2", "三门禁（H1 / H2 / H3）")
    b.bullets([
        "H1 AppSpec 确认：澄清阻断为 0、openIssues 为空；确认后 draft 不可编辑，必须生成新版本；旧 confirmed 被 superseded。",
        "H2 变更接受：ChangeSet 所有原子组有决策，最新校验 passed/warned 且绑定当前 candidate digest；blocked 禁止 apply；元素锁与 OCC 冲突会阻断。",
        "H3 生产发布：同 release 的 active staging、最新 passed preflight、独立 release_approver 的 approved approvalId；approvedBy 仅是可选的匹配校验，不能再绕过 H3。",
    ])
    b.h2("5.3", "发布与降级状态")
    b.p("release 状态包含 candidate → ready → approved → canary / active → paused → rolled_back / superseded；deployment 状态包含 canary / active / paused / rolled_back / failed。promote 在未达 100% 流量时写 canary，traffic 100% 转 active；健康阈值或阻断事件自动 pausing；rollback 对 active/canary/paused 均可回滚到上一 prod deployment。", size=10.0)
    b.bullets([
        "灰度：bucket = SHA-256(routingKey:deploymentId) 前 4 字节 mod 100；bucket < trafficPercent 走 canary，否则走 rolled_back baseline。",
        "实例启动未显式 releaseId 时遵循上述路由决策；未迁移在途实例继续固定旧版本，迁移需预检并显式执行。",
        "失败降级：模型 provider 不可用或 manualOnly 时，运行时辅助返回 degraded，不创建 suggestion；基础流程仍可继续。",
        "发布失败关闭：preflight blocker、H3 不匹配/已消费、审批人无权限或 OCC 冲突都返回稳定错误，不产生半完成状态。",
    ])

    # ---------------- 06 ----------------
    b.h1("06", "详细功能设计", "FUNCTIONAL DESIGN")
    b.h2("6.1", "需求接入与 AppSpec")
    b.bullets([
        "提交需求后立即得到可复现的结构化摘要，展示需要澄清的至多 3 个问题。",
        "澄清支持回答、假设与不阻断三种方式；assume 会写入 AppSpec.assumptions 并带接受人和时间。",
        "AppSpec 草稿覆盖 outcome、scope、actors、data、process、rules、views、permissions、acceptance、assumptions、openIssues 等章节。",
        "附件按页/段/行解析为可定位片段；PDF/DOCX/TXT 上传上限 20MB，解析失败仍保留原文件与错误。",
    ])
    b.h2("6.2", "生成计划与低代码工件")
    b.bullets([
        "计划任务有稳定 taskNo、dependsOn、inputRefs、expectedArtifactKey 和 pending/running/complete/failed/blocked/cancelled 状态。",
        "生成 permission、rule、form、process、view；关键节点带 provenance/requirementRefs/basis/assumptionRefs。",
        "覆盖视图把验收标准映射为 covered / assumption_only / uncovered，并给 artifactKey、JSON pointer 与依据。",
        "提供费用报销（采购付款）与员工请假两个手工参考应用，可用 origin=manual 导入。",
    ])
    b.h2("6.3", "四类设计器与变更审查")
    b.bullets([
        "表单：章节/字段增删、排序、9 种字段类型、条件表达式、校验器、本地预览与服务端校验。",
        "流程：开始/用户任务/排他网关/结束节点、连线条件、默认分支、角色或用户指派、表单引用、SLA timer。",
        "规则：hitPolicy、输入/输出列、规则行、条件/outcome、重复/矛盾/不可达检查与样例求值。",
        "视图：列/筛选/排序/行操作/角色绑定、权限字段规则预览、未知角色/越权列阻断。",
        "ChangeSet 是唯一写入口：语义 Diff 按稳定 id 对齐，原子组决定，OCC 冲突与锁冲突阻止 apply。",
        "版本历史、revision 来源、30 步撤销/重做、本地 500ms 防抖 draft、对话式局部建议（proposal only）。",
    ])
    b.h2("6.4", "验证、测试与评测")
    b.bullets([
        "确定性分层校验 G0–G4 检查结构、引用、语义、流程与权限；blocked 阻断 H2 apply。",
        "TestCase 模拟支持 submitForm、approveTask、advanceTime、expectTask；带测试身份与模拟时钟。",
        "自动生成 normal/boundary/exception TestCase 并修复 P0 覆盖缺口；G5_P0_COVERAGE 进入 preflight。",
        "评测集按 setKey+version 版本化；候选 outputs 以 mustInclude/mustExclude、critical/safety/score 评分，输出 gatePassed / regressionBlocked。",
        "项目级 evaluation_set_run 的最近结果参与生产 preflight 的 EVALUATION_REGRESSION。",
    ])
    b.h2("6.5", "Agent 与模型网关")
    b.bullets([
        "AgentScope 绑定 tenant + project + user + task + capabilities，状态 active/revoked/expired；有效能力取用户权限与 scope 的交集。",
        "verification Agent 以 queued → planning → verifying → generating → review_ready/failed 运行，保存 checkpoint、tool call digest、状态和预算。",
        "模型网关按租户策略做 purpose 路由、数据分类边界、redaction 预览和 unavailable provider 降级。",
        "真实调用使用 OpenAI-compatible HTTP，凭据从环境变量读取；不得从策略或响应泄露。",
        "Agent 只给建议/验证修复，不自动 apply；模型不可用时 manualOnly 或 degraded，基础流程继续。",
    ])
    b.h2("6.6", "流程运行时与任务中心")
    b.bullets([
        "流程实例启动时绑定 releaseId + releaseVersion；可显式指定，也可用 routingKey 走灰度决策。",
        "runtime_task 状态 open/completed/rejected/cancelled；动作 approve/reject/transfer/withdraw/cancel；保留时间线与 actor。",
        "SLA timer scheduled/fired/cancelled；到期写 task_overdue 通知、sla_breached 行动与审计，完成/终止会取消 timer。",
        "任务中心提供 /projects/{id}/tasks 与 /tasks/{id}，显示待办、任务详情、动作与通知。",
        "实例迁移：只读预检（节点是否在目标流程、节点类型/流程 key 是否变化）+ eligible 实例执行；未迁移实例保持旧版本。",
    ])
    b.h2("6.7", "运行态智能辅助")
    b.bullets([
        "四种辅助：field_suggestion、task_summary、answer、next_action，均带 citation、traceId，且不自动写表单或提交决定。",
        "field_suggestion 在权限过滤后只考虑可见、为空、可编辑的 select 字段；task_summary 基于实例事实生成摘要与时间线。",
        "answer 查阅内置制度文档（采购付款管理办法、费用报销制度、请假管理制度）并给出章节/生效日期；next_action 依据状态/节点/角色匹配。",
        "反馈 helpful / inaccurate / missing_evidence / other 可修改与撤回；建议可读取、有 trace 和快照 digest。",
        "confirmed 且未过期的 project memory 会拼接进 answer 与 citations，并标记 memoryContextUsed；模型不可用时返回 degraded。",
    ])
    b.h2("6.8", "发布治理")
    b.bullets([
        "release manifest 是当前工件 revision/digest 的不可变快照；dev/staging/prod 顺序推进，同 bundleDigest 不重编译。",
        "preflight 8 项：SPEC_CONFIRMED、OPEN_ATOMIC_GROUPS、BLOCKED_VALIDATION、P0_TEST_RESULTS、G5_P0_COVERAGE、RELEASE_APPROVER_PRESENT、EVALUATION_REGRESSION、ROLLBACK_POINT。",
        "H3 请求冻结 notes + impact summary；审批需 release.approve、申请人不是决定人；approvalId 通过生产 promote 后 consumed_at 一次性写入。",
        "自动发布说明/影响预览比较上一版本 manifest，列 added/changed/removed、风险、测试证据、rollbackPlan、running instances/open tasks/timers。",
        "灰度路由：active 全量；canary 稳定 bucket；否则 baseline；paused 回退 baseline；实例创建使用同一决策。",
        "健康：errorRate > threshold 或 blockingEvents >= blockingThreshold 自动 paused 并审计；手工 pause 保留。",
        "回滚：支持 active/canary/paused；rollback-impact 先给出当前/目标实例、task、timer 和不自动迁移警告。",
    ])
    b.h2("6.9", "数据保护、审计与可观测性")
    b.bullets([
        "数据分类：扫描当前 FormDef 字段，按 key/label 规则分 public / internal / sensitive / restricted，并给 reason。",
        "mask-preview 将敏感值变为 [REDACTED] 或 [REDACTED]_EMAIL/_PHONE 等；仅返回 originalDigest，不返回原值。",
        "数据主体请求支持 export/delete/withdraw_consent；delete 清理 session、通知、feedback、consent 并撤销角色，审计因合规保留。",
        "留存 purge 按 retentionDays 清理过期 session、idempotency、notification、published outbox；不删除 audit_event。",
        "audit_event 由 MySQL 触发器禁止 UPDATE/DELETE；导出 JSON/CSV 时建 SHA-256 链式 seal，verify 可重算比对。",
        "observability：请求错误率/延迟/Top 路由、Agent 成功、反馈 helpful、评测 gate、release/rollback、TTFV、任务、审计、AI 成本；规则告警并支持页面。",
    ])
    b.h2("6.10", "项目记忆")
    b.bullets([
        "kind=decision/term/constraint，status=proposed/confirmed/expired；每条必须有 sourceRef，expiresAt 可选。",
        "编辑任何记忆都会重置 proposed 并清空 confirmed 信息；只有 spec.confirm 或 project.member.manage 可确认。",
        "list/context 自动过期扫描；context 只返回 confirmed 且未过期，查询带 tenant_id + project_id。",
        "DELETE 物理遗忘并写 memory.forgotten，审计不保留内容；context 可被 runtime answer 引用并显示来源。",
    ])
    b.h2("6.11", "AI 成本与预算")
    b.bullets([
        "项目月度预算、warningPercent、maxConcurrentAgentRuns、输入/输出 token 价格；未配置时 disabled 不限制。",
        "model-gateway invoke 带 projectId 时，调用前检查预算；成功后按 usage token 成本写 ai_spend_ledger 与审计 costMicros。",
        "超过预算返回 409 AI_BUDGET_EXCEEDED；80% 进入 warning；状态 disabled/ok/warning/exceeded。",
        "手动 adjustment 必须带 reason，写正负 amt 的 manual_adjustment；预算本身由 PUT 修改并分别写审计。",
        "AgentRun 创建前检查 active queued/planning/verifying/generating >= maxConcurrentAgentRuns → 409 AGENT_CONCURRENCY_LIMIT。",
        "observability 暴露 aiSpendMicrosThisMonth、aiEnabledProjects、aiExceededProjects 与 AI_BUDGET_EXCEEDED 告警。",
    ])

    # ---------------- 07 ----------------
    b.h1("07", "接口、权限与数据约束", "CONTRACT & ACCESS")
    b.h2("7.1", "接口族")
    b.table(
        ["接口族", "代表路径", "说明"],
        [
            ["需求 / 规格", "/v1/requirements, /v1/app-specs", "提交、摘要、澄清、版本、确认、附件"],
            ["生成", "/v1/generation-plans, /v1/artifacts", "DAG、运行、覆盖、revision、历史"],
            ["设计 / 变更", "/v1/change-sets, /v1/projects/{id}/locks", "语义 Diff、校验、原子组、apply、锁、局部建议"],
            ["验证 / 评测", "/v1/test-cases, /v1/evaluation-sets", "模拟、运行、回归、模板"],
            ["Agent / 模型", "/v1/agent-scopes, /v1/agent-runs, /v1/model-gateway", "scope、执行、预览、invoke"],
            ["运行", "/v1/projects/{id}/instances, tasks, notifications", "实例、任务动作、SLA、迁移"],
            ["辅助", "/v1/projects/{id}/assistant/suggestions", "四类建议、反馈、降级"],
            ["发布", "/v1/releases, /v1/release-approvals", "preflight、approval、traffic、pause、health、rollback"],
            ["数据 / 审计", "/v1/audit-events, /v1/data-protection, /v1/data-subject-requests", "导出封存、分类脱敏、DSAR、留存"],
            ["治理 / 成本", "/v1/projects/{id}/memories, ai-budget, ai-spend", "记忆生命周期、预算、台账、并发"],
        ],
        [2.6, 7.9, 6.3], font_size=7.8, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.footnote("契约以 contracts/openapi/loom-control.v1.yaml 为准，持续用 contract-lock + generated types 验证；本文不逐条复制全部端点。")
    b.h2("7.2", "权限与隔离设计")
    b.bullets([
        "AccessInterceptor 根据 route pattern 和资源 lookup 映射 project_id，再调用 AccessService 的 hasActionGrant/decide；缺失与无权限资源均按 404 mask。",
        "动作是能力并集：平台角色有 tenant 级动作，项目角色有项目级动作；platform_admin 的 tenant.manage 不等于可编辑或可审批。",
        "release.approve 必须带 submittedBy 做 SoD；同时释放前 preflight、H3 与 promote 再次核验。",
        "所有业务 SQL 带 tenant_id；不接受请求头覆盖租户；AccessInterceptor 对 release/approval/memory 等资源做租户内 lookup。",
        "写接口默认要求认证与安全上下文；无身份 fallback 只在显式 demo/default 配置下成立。",
    ])
    b.h2("7.3", "时间、幂等与一致性")
    b.bullets([
        "audit_event 不可更新/删除；所有状态变更写审计，审计带 traceId、actor、object。",
        "ChangeSet apply 使用 baseRevision + If-Match；成功后 revision 不可变，outbox payload 带 traceId。",
        "模型调用、AgentRun、发布与治理操作均保留稳定 error code；幂等 replay/冲突由 Idempotency-Key 保护。",
        "项目记忆过期字段以 UTC 存储比较；到期在 list/get/context 读取时触发，避免跨时区漂移。",
    ])

    # ---------------- 08 ----------------
    b.h1("08", "非功能、验收与当前边界", "NON-FUNCTIONAL & ACCEPTANCE")
    b.h2("8.1", "非功能要求与当前状态")
    b.table(
        ["要求", "MVP 实现 / 证据", "状态"],
        [
            ["多租户隔离", "tenant_id 过滤；缺资源/无 grant 404 mask；跨租户负向检查已记录", "已实现基线"],
            ["身份与最小权限", "demo session + HttpOnly Cookie；OIDC RS256；platform/project 角色并集；SoD", "已实现基线"],
            ["可追溯审计", "append-only trigger；审计查询；哈希链 seal + verify；JSON/CSV 导出", "已实现基线"],
            ["幂等与并发", "Idempotency-Key；OCC/baseRevision；Task/ChangeSet 事务", "已实现基线"],
            ["数据保护", "字段分类、mask-preview、DSAR、consent、retention", "部分实现：未全 API 强制脱敏"],
            ["可观测性", "请求指标、业务指标、告警、/observability；TTFV 与 AI 成本", "已实现基线（请求内存重启清零）"],
            ["失败降级", "model manualOnly、assistant degraded、preflight blocker、rollback", "已实现基线"],
            ["性能/容量", "50 个后端测试与多次 smoke；无 k6/Locust 压测", "未验证生产容量"],
            ["备份/灾备", "MySQL 数据与本地迁移脚本可重放；未做备份恢复演练", "未实现"],
        ],
        [2.7, 12.0, 2.3], font_size=7.8, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("8.2", "已执行的验证与结果")
    b.bullets([
        "Flyway V1–V18 在全新 MySQL 9.1 上成功迁移；后端 50 个测试通过。",
        "make verify 通过；OpenAPI 159 operations / 154 schemas；7 个有效 IR fixture、1 个负例，contract-lock 一致。",
        "控制台 typecheck + production build 通过；新增 /observability、releases、memories、ai-cost 等页面均能通过登录 Cookie 渲染。",
        "端到端 smoke 覆盖：需求/AppSpec → 自动修复 + 测试模拟 → release v1 → preflight → staging → H3 approve → prod active；v2 → H3 → canary 10% → routing key → 实例 → 自动暂停 → rollback。",
        "工作治理 smoke 覆盖：audit export/seal verify/append-only；数据主体 export/withdraw/delete；retention purge；memory confirm/expire/forget；模型 stub usage 成本 ledger；预算 409；AgentRun 并发 409。",
    ])
    b.h2("8.3", "验收场景（Given / When / Then 摘要）")
    b.table(
        ["场景", "Given", "When", "Then"],
        [
            ["A1 H1 规格门", "需求 + 澄清答案为空白", "确认 AppSpec", "阻断清零才可 confirm；confirmed 不可改"],
            ["A2 H2 变更门", "ChangeSet 有原子组且校验通过", "拒绝未决策/冲突/blocked ChangeSet", "apply 被拒；通过后 revision/outbox/audit 同事务写"],
            ["A3 覆盖与发布门", "P0 TestCase 缺失", "运行 preflight", "G5_P0_COVERAGE blocker → 不允许 prod"],
            ["A4 H3 SoD", "staging active + preflight passed", "申请人自己审批 / 无批准直接 prod", "403 / 409 H3_APPROVAL_REQUIRED"],
            ["A5 灰度", "prod 上一 release active + v2 canary 10%", "routingKey 桶 3 / 11；启动实例", "桶 3 → v2，桶 11 → v1；相同 key 稳定"],
            ["A6 自动暂停", "canary 10%", "health errorRate 超阈或 blockingEvents≥阈值", "status paused；审计 auto_paused；同一 key 回 baseline"],
            ["A7 回滚", "v2 paused，在途实例/task/timer", "rollback-impact → rollback", "警告不自动迁移；回滚 v1 成功；旧实例仍固定版本"],
            ["A8 数据主体", "主体有 session、角色、consent", "export → withdraw → delete", "export 200；delete 后旧 token 401，新登录 404"],
            ["A9 AI 预算", "monthlyBudget=1000 price=1M/2M micros", "invoke 500/300 tokens 两次", "首次 1100；第二次 409；调整后恢复"],
            ["A10 并发", "maxConcurrentAgentRuns=1", "创建第 2 个 queued AgentRun", "409 AGENT_CONCURRENCY_LIMIT"],
        ],
        [2.1, 4.2, 4.7, 6.0], font_size=7.6, first_col_bold=True, header_fill="095B63", after=4,
    )
    b.h2("8.4", "当前边界与风险")
    b.bullets([
        "未接 Flowable 生产引擎；并行/会签/服务任务/补偿/SSE 未实现。",
        "灰度是控制面决策并接入实例启动，不是外部负载均衡器真实转发；健康事件由调用方上报。",
        "字段级脱敏仅分类+预览，未全 API 强制执行；留存清理是管理 API，无定时 runner。",
        "H3 单审批人，无多级会签/撤回/过期；回滚仍用 approvedBy，不新建 H3。",
        "项目记忆是 LIKE 检索，仅运行态 answer 引用；生成器/模型 prompt 尚未注入。",
        "AgentRun 并发为 count→insert 非原子；成本按 usage 线性计价，未计固定费用/重试/缓存。",
    ])

    # ---------------- 09 ----------------
    b.h1("09", "阶段路线与后续演进", "ROADMAP & NEXT")
    b.h2("9.1", "已交付的六个阶段")
    b.table(["阶段", "版本", "主题", "关键交付"], [[p[0], p[1], p[2], p[3]] for p in PHASES],
            [1.7, 1.8, 3.7, 9.4], font_size=7.8, first_col_bold=True, header_fill="095B63", after=4)
    b.h2("9.2", "MVP 之后的优先事项")
    b.bullets([
        "接入治理：外部系统连接器、凭据引用、egress 白名单、幂等重试与模拟隔离。",
        "协作资产：模板/规则片段复用、评论与 @ 提及、反馈聚类转变更建议、需求多版本影响分析。",
        "生产运行时：Flowable 或等价生产引擎、并行/会签、服务任务、补偿、SSE；外部流量网关接入真实灰度。",
        "数据完整生命周期：全 API 强制字段脱敏、法律保全、备份恢复演练、外部监控告警。",
        "规模化：记忆 embedding 检索与生成注入、原子并发配额、多级预算审批、成本归因到任务/AgentRun。",
    ])
    b.h2("9.3", "变更控制")
    b.bullets([
        "任何新增页面、接口或表都需更新契约、migration、README 与验证记录；契约变化需通过 contract diff 并显式接受。",
        "最终验收以 make verify + 全新 MySQL smoke 证据为准；不以单次手工演示替代。",
    ])

    # ---------------- Appendix A ----------------
    b.h1("附录 A", "MVP 功能清单（逐条）", "APPENDIX / FEATURE INVENTORY")
    b.p("以下是当前 MVP 的逐条实现清单。编号用于产品、研发、测试与验收追踪；“验收/实现证据”为当前代码或 smoke 的可核对要点。")
    for code, name in AREAS:
        rows = [[fid, feature, evidence] for fid, area, feature, evidence in FEATURES if area == code]
        if not rows:
            continue
        b.h3(name)
        b.table(["编号", "功能", "验收 / 实现证据"], rows, [1.65, 3.75, 11.4], font_size=7.3,
                first_col_bold=True, header_fill="095B63", after=2)

    # ---------------- Appendix B ----------------
    b.h1("附录 B", "术语与指标口径", "APPENDIX / GLOSSARY")
    b.table(["术语", "定义"], [[g[0], g[1]] for g in GLOSSARY], [4.3, 12.5], font_size=8.0,
            first_col_bold=True, header_fill="095B63", after=4)
    b.table(["指标", "口径 / 计算", "来源 / 当前状态"], [[m[0], m[1], f"{m[2]}；{m[3]}"] for m in METRICS],
            [2.8, 6.3, 7.7], font_size=7.6, first_col_bold=True, header_fill="095B63", after=4)
    b.footnote("版本文档：v0.21.0 · 2026-12-23。更严格的逐项验证证据见 docs/verification.md；代码与 OpenAPI 是最终事实源。")

    # Build TOC; for a second pass set actual rendered page numbers.
    if pages is not None:
        b.build_toc()
        if len(pages) != len(b.toc_entries):
            raise ValueError(f"pages={len(pages)} toc_entries={len(b.toc_entries)}")
        b.set_toc_pages(pages)
    else:
        b.build_toc()
        TOC_TITLES.write_text(json.dumps([e["title"] for e in b.toc_entries], ensure_ascii=False, indent=2), encoding="utf-8")

    b.save(OUT)
    return b


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--pages", default=None, help="JSON list of page numbers aligned with toc_titles.json")
    args = parser.parse_args()
    make_cover()
    pages = json.loads(Path(args.pages).read_text(encoding="utf-8")) if args.pages else None
    b = build(pages)
    print(f"wrote {OUT} ({OUT.stat().st_size} bytes), toc entries={len(b.toc_entries)}")


if __name__ == "__main__":
    main()
