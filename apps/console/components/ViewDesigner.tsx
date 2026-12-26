"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import type { DesignerViewDocument, FieldOption, RoleFieldAccess, RoleOption } from "@/lib/types";
import type { ViewScene } from "@/lib/view-slots";
import { LocalSuggestionPanel } from "./LocalSuggestionPanel";
import { useDesignerHistory } from "@/lib/use-designer-history";
import { DesignerHistoryControls } from "./DesignerHistoryControls";
import { LockPanel } from "./LockPanel";

const ACTION_KINDS = ["openDetail", "approve", "reject", "withdraw", "edit", "submit"];
const FORMATS = ["text", "amount", "date", "badge", "number"];
const SCENE_LABELS: Record<ViewScene, string> = { todo: "我的待办视图", my: "我的申请视图", done: "我的已办视图", generic: "" };
type ViewFinding = { gate: string; code: string; severity: string; path?: string; message: string };
const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
const suffix = () => Math.random().toString(36).slice(2, 7);

function localFindings(doc: DesignerViewDocument, fields: FieldOption[], roles: RoleOption[], access: RoleFieldAccess): ViewFinding[] {
  const out: ViewFinding[] = [];
  const fieldIds = new Set(fields.map((f) => f.id));
  const roleIds = new Set(roles.map((r) => r.id));
  if (!doc.spec.title?.trim()) out.push({ gate: "G0", code: "VIEW_TITLE_REQUIRED", severity: "error", path: "/spec/title", message: "view title is required" });
  if (!doc.spec.columns.length) out.push({ gate: "G0", code: "VIEW_COLUMNS_REQUIRED", severity: "error", path: "/spec/columns", message: "at least one column is required" });
  const seen = new Set<string>();
  doc.spec.columns.forEach((column, i) => {
    if (seen.has(column.fieldRef)) out.push({ gate: "G2", code: "VIEW_COLUMN_DUPLICATE", severity: "warning", path: `/spec/columns/${i}`, message: `duplicate column ${column.fieldRef}` });
    seen.add(column.fieldRef);
    if (!fieldIds.has(column.fieldRef)) out.push({ gate: "G1", code: "VIEW_FIELD_REF_UNKNOWN", severity: "error", path: `/spec/columns/${i}`, message: `field not found: ${column.fieldRef}` });
  });
  for (const [i, binding] of (doc.spec.roleBindings ?? []).entries()) {
    if (!roleIds.has(binding.roleId)) out.push({ gate: "G3", code: "VIEW_ROLE_UNKNOWN", severity: "error", path: `/spec/roleBindings/${i}`, message: `role not found: ${binding.roleId}` });
    for (const column of doc.spec.columns) {
      if (access[binding.roleId]?.[column.fieldRef]?.access === "none") {
        out.push({ gate: "G3", code: "VIEW_UNAUTHORIZED_COLUMN", severity: "error", path: `/spec/columns/${column.fieldRef}`, message: `${binding.roleId} 无权查看列 ${column.fieldRef}，保存被阻止` });
      }
    }
  }
  for (const [i, action] of (doc.spec.rowActions ?? []).entries()) {
    if (!ACTION_KINDS.includes(action.kind)) out.push({ gate: "G3", code: "VIEW_ACTION_UNAVAILABLE", severity: "error", path: `/spec/rowActions/${i}/kind`, message: `不可用行操作 ${action.kind}` });
  }
  return out;
}

export function ViewDesigner({ artifactId, projectId, baseRevision, revisionNo, initialContent, fields, roles, roleFieldAccess, scene = "generic" }: {
  artifactId: string; projectId: string; baseRevision: number; revisionNo: number;
  initialContent: DesignerViewDocument; fields: FieldOption[]; roles: RoleOption[]; roleFieldAccess: RoleFieldAccess;
  scene?: ViewScene;
}) {
  const router = useRouter();
  const [doc, setDoc] = useState<DesignerViewDocument>(() => clone(initialContent));
  const history = useDesignerHistory(doc, setDoc, `loom-designer:view:${artifactId}:${revisionNo}`);
  const [findings, setFindings] = useState<ViewFinding[]>([]);
  const [previewRole, setPreviewRole] = useState(initialContent.spec.roleBindings?.[0]?.roleId ?? roles[0]?.id ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const local = localFindings(doc, fields, roles, roleFieldAccess);
  const allFindings = findings.length ? findings : local;

  function edit(mutate: (next: DesignerViewDocument) => void) {
    history.record(doc);
    setDoc((previous) => { const next = clone(previous); mutate(next); return next; });
    setFindings([]); setError(null); setMessage(null);
  }
  function addColumn() { edit((next) => next.spec.columns.push({ fieldRef: fields[0]?.id ?? "", label: fields[0]?.label ?? "新列", format: "text", sortable: false })); }
  function addFilter() { edit((next) => (next.spec.filters ??= []).push({ id: `filter.${suffix()}`, fieldRef: fields[0]?.id ?? "", label: "新筛选", control: "text" })); }
  function addSort() { edit((next) => (next.spec.sort ??= []).push({ fieldRef: fields[0]?.id ?? "", direction: "asc" })); }
  function addAction() { edit((next) => (next.spec.rowActions ??= []).push({ id: `act.${suffix()}`, label: scene === "todo" ? "处理待办" : scene === "done" ? "查看详情" : "打开", kind: "openDetail" })); }

  /** 待办/已办列表推荐默认配置：workbench 类型、合适文案的 openDetail 行操作、兜底默认角色绑定。 */
  function applyListPreset(kind: "todo" | "done") {
    const defaultLabel = kind === "todo" ? "处理待办" : "查看详情";
    edit((next) => {
      next.spec.kind = "workbench";
      const actions = next.spec.rowActions ??= [];
      const open = actions.find((action) => action.kind === "openDetail");
      if (open) {
        if (!open.label || open.label === "打开申请" || open.label === "打开") open.label = defaultLabel;
      } else {
        actions.unshift({ id: "act.open", label: defaultLabel, kind: "openDetail" });
      }
      const bindings = next.spec.roleBindings ??= [];
      if (bindings.length === 0 && roles.length > 0) {
        const approver = roles.find((role) => /approver|审批/.test(`${role.id} ${role.name}`)) ?? roles[0];
        bindings.push({ roleId: approver.id, isDefault: true });
      } else if (!bindings.some((binding) => binding.isDefault)) {
        bindings[0].isDefault = true;
      }
    });
    setMessage(`已应用${kind === "todo" ? "待办" : "已办"}推荐预设（尚未提交）。确认列、筛选与角色无误后点击「提交候选变更」，通过 H2 审核后生效。`);
  }
  function addBinding() { edit((next) => (next.spec.roleBindings ??= []).push({ roleId: roles[0]?.id ?? "", isDefault: false })); }
  function moveColumn(index: number, dir: -1 | 1) {
    edit((next) => { const t = index + dir; if (t < 0 || t >= next.spec.columns.length) return; [next.spec.columns[index], next.spec.columns[t]] = [next.spec.columns[t], next.spec.columns[index]]; });
  }
  function setColumnField(index: number, fieldId: string) {
    const f = fields.find((item) => item.id === fieldId);
    edit((next) => { next.spec.columns[index].fieldRef = fieldId; if (f) next.spec.columns[index].label = f.label; });
  }

  async function submitCandidate() {
    const current = localFindings(doc, fields, roles, roleFieldAccess);
    setFindings(current);
    if (current.some((f) => f.severity !== "warning")) { setError("视图存在阻断项，保存被阻止，请先修复。"); return; }
    setBusy(true); setError(null);
    try {
      const structural = await fetch("/api/engine-adapters/view/validate", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(doc) });
      const result = await structural.json() as { valid: boolean; findings?: ViewFinding[] };
      if (!structural.ok || !result.valid) { setFindings(result.findings ?? current); throw new Error("视图结构校验未通过"); }
      const response = await fetch(`/api/projects/${projectId}/change-sets`, {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ intent: `视图设计器：${doc.spec.title || "未命名视图"}`, baseRevision,
          operations: [{ artifactId, op: "replace", path: "/spec", value: doc.spec }] }),
      });
      if (!response.ok) { const p = await response.json().catch(() => null) as { detail?: string } | null; throw new Error(p?.detail ?? `提交候选失败（HTTP ${response.status}）`); }
      const cs = await response.json() as { id: string };
      const run = await fetch(`/api/change-sets/${cs.id}/validate`, { method: "POST" });
      if (!run.ok) throw new Error("候选已创建，但 validate 失败；请在候选页重试");
      const detail = await run.json() as { latestValidation?: { status: string; findings?: ViewFinding[] } };
      if (detail.latestValidation?.status === "blocked") { setFindings(detail.latestValidation.findings ?? []); throw new Error("G0–G4 校验被阻断：候选已创建但未进入 H2 apply。"); }
      router.push(`/change-sets/${cs.id}`);
    } catch (e) { setError(e instanceof Error ? e.message : "提交失败"); }
    finally { setBusy(false); }
  }

  const accessForRole = roleFieldAccess[previewRole] ?? {};
  return (
    <div>
      <section className="designer-toolbar panel">
        <label><span>视图标题</span><input className="designer-title-input" value={doc.spec.title} onChange={(e) => edit((next) => { next.spec.title = e.target.value; })} /></label>
        <label><span>视图类型</span><select value={doc.spec.kind} onChange={(e) => edit((next) => { next.spec.kind = e.target.value; })}>{(["list", "workbench", "detail"]).map((k) => <option key={k}>{k}</option>)}</select></label>
        {scene !== "generic" && <span className="pill">{SCENE_LABELS[scene]}</span>}
        <span className="pill subtle">base rev {baseRevision} · artifact rev {revisionNo}</span>
        <div className="designer-toolbar-actions">
          {(scene === "todo" || scene === "done") && (
            <button className="btn secondary" type="button" onClick={() => applyListPreset(scene)} disabled={busy}>
              {scene === "todo" ? "应用待办推荐预设" : "应用已办推荐预设"}
            </button>
          )}
          <Link className="btn secondary" href={`/history/${artifactId}`}>版本历史 →</Link>
          <button className="btn primary" type="button" onClick={submitCandidate} disabled={busy}>{busy ? "校验并提交中…" : "提交候选变更（H2 审核）"}</button>
        </div>
      </section>
      {scene === "todo" && (
        <div className="notice scene-banner">
          <strong>我的待办视图布局说明：</strong>
          运行列表（任务中心 → 待办任务）的固定首列为「待办事项」（任务标题 + 节点 / 受理人），尾部固定为「状态（待处理）」「截止时间（含已逾期标记）」；
          下方配置的 <strong>列配置 / 筛选 / 排序</strong> 展示在首列之后，取值来自待办所属流程实例的表单字段；行操作中的 <code>openDetail</code> 会跳转到 <code>/tasks/&#123;taskId&#125;</code> 待办处理页（建议按钮文案为「处理待办」）。
        </div>
      )}
      {scene === "done" && (
        <div className="notice scene-banner">
          <strong>我的已办视图布局说明：</strong>
          运行列表的数据为<strong>当前身份已办理（同意或驳回）的任务</strong>（<code>runtime_task.completed_by = 当前身份</code>），默认按办理时间倒序（配置了视图排序时优先按视图排序）。
          首列为「已办事项」（任务标题 + 流程/节点），尾部为「状态（已同意 / 已驳回）」「办理时间」与行操作；下方列配置展示在首列之后，取值来自实例表单字段；<code>openDetail</code> 行操作打开实例详情页 <code>/instances/&#123;instanceId&#125;</code>（建议文案「查看详情」）。
        </div>
      )}
      {scene === "my" && (
        <div className="notice scene-banner">
          <strong>我的申请视图布局说明：</strong>
          运行列表（任务中心 → 我的申请）首列为「申请」（流程名称 + 流程标识），尾部为「状态」「发起时间」与「打开申请 / 撤回」；
          下方配置的列展示当前登录人自己发起的实例表单字段值。
        </div>
      )}
      <p className="fineprint">dataSource · {doc.spec.dataSource.entityId}</p>
      {error && <div className="notice warn">{error}</div>}
      {message && <p className="form-success">{message}</p>}
      <LockPanel projectId={projectId} artifactId={artifactId} defaultPath="/spec" />
      <DesignerHistoryControls history={history} />
      <LocalSuggestionPanel artifactId={artifactId} defaultSelectionPath="/spec" />
      <div className="view-designer-grid">
        <div className="stack">
          <div className="panel">
            <div className="section-head"><div><p className="eyebrow">COLUMNS</p><h2>列配置</h2></div><button className="btn secondary" type="button" onClick={addColumn}>+ 新增列</button></div>
            <div className="view-columns">
              {doc.spec.columns.map((column, i) => (
                <div className="view-column-row" key={i}>
                  <select aria-label="列字段" value={column.fieldRef} onChange={(e) => setColumnField(i, e.target.value)}>{fields.map((f) => <option key={f.id} value={f.id}>{f.label} ({f.id})</option>)}</select>
                  <input aria-label="列标题" value={column.label} onChange={(e) => edit((next) => { next.spec.columns[i].label = e.target.value; })} />
                  <select aria-label="列格式" value={column.format ?? "text"} onChange={(e) => edit((next) => { next.spec.columns[i].format = e.target.value; })}>{FORMATS.map((f) => <option key={f}>{f}</option>)}</select>
                  <label className="tiny-check"><input type="checkbox" checked={column.sortable ?? false} onChange={(e) => edit((next) => { next.spec.columns[i].sortable = e.target.checked; })} /> 可排序</label>
                  <button className="btn tiny" type="button" disabled={i === 0} onClick={() => moveColumn(i, -1)}>↑</button>
                  <button className="btn tiny" type="button" disabled={i === doc.spec.columns.length - 1} onClick={() => moveColumn(i, 1)}>↓</button>
                  <button className="btn tiny" type="button" onClick={() => edit((next) => next.spec.columns.splice(i, 1))}>删除</button>
                </div>
              ))}
            </div>
          </div>
          <div className="panel">
            <div className="section-head"><div><p className="eyebrow">FILTERS · SORT</p><h2>筛选与排序</h2></div><div className="designer-toolbar-actions"><button className="btn secondary" type="button" onClick={addFilter}>+ 筛选</button><button className="btn secondary" type="button" onClick={addSort}>+ 排序</button></div></div>
            <div className="view-subsection"><h3>筛选</h3>
              {(doc.spec.filters ?? []).map((filter, i) => (
                <div className="view-column-row" key={i}>
                  <input aria-label="筛选 ID" value={filter.id} onChange={(e) => edit((next) => { next.spec.filters![i].id = e.target.value; })} />
                  <select value={filter.fieldRef} onChange={(e) => edit((next) => { next.spec.filters![i].fieldRef = e.target.value; })}>{fields.map((f) => <option key={f.id} value={f.id}>{f.label}</option>)}</select>
                  <input aria-label="筛选标签" value={filter.label ?? ""} onChange={(e) => edit((next) => { next.spec.filters![i].label = e.target.value; })} />
                  <select value={filter.control ?? "text"} onChange={(e) => edit((next) => { next.spec.filters![i].control = e.target.value; })}>{(['text', 'select', 'date']).map((c) => <option key={c}>{c}</option>)}</select>
                  <button className="btn tiny" type="button" onClick={() => edit((next) => next.spec.filters!.splice(i, 1))}>删除</button>
                </div>
              ))}
            </div>
            <div className="view-subsection"><h3>排序</h3>
              {(doc.spec.sort ?? []).map((sort, i) => (
                <div className="view-column-row" key={i}>
                  <select value={sort.fieldRef} onChange={(e) => edit((next) => { next.spec.sort![i].fieldRef = e.target.value; })}>{fields.map((f) => <option key={f.id} value={f.id}>{f.label}</option>)}</select>
                  <select value={sort.direction} onChange={(e) => edit((next) => { next.spec.sort![i].direction = e.target.value; })}>{(['asc', 'desc']).map((d) => <option key={d}>{d}</option>)}</select>
                  <button className="btn tiny" type="button" onClick={() => edit((next) => next.spec.sort!.splice(i, 1))}>删除</button>
                </div>
              ))}
            </div>
          </div>
          <div className="panel">
            <div className="section-head"><div><p className="eyebrow">ROW ACTIONS · ROLES</p><h2>行操作与角色</h2></div><div className="designer-toolbar-actions"><button className="btn secondary" type="button" onClick={addAction}>+ 行操作</button><button className="btn secondary" type="button" onClick={addBinding}>+ 角色绑定</button></div></div>
            {(doc.spec.rowActions ?? []).map((action, i) => (
              <div className="view-column-row" key={i}>
                <input value={action.id} onChange={(e) => edit((next) => { next.spec.rowActions![i].id = e.target.value; })} />
                <input value={action.label} onChange={(e) => edit((next) => { next.spec.rowActions![i].label = e.target.value; })} />
                <select value={action.kind} onChange={(e) => edit((next) => { next.spec.rowActions![i].kind = e.target.value; })}>{ACTION_KINDS.map((k) => <option key={k}>{k}</option>)}</select>
                <button className="btn tiny" type="button" onClick={() => edit((next) => next.spec.rowActions!.splice(i, 1))}>删除</button>
              </div>
            ))}
            {(doc.spec.roleBindings ?? []).map((binding, i) => (
              <div className="view-column-row" key={i}>
                <select value={binding.roleId} onChange={(e) => edit((next) => { next.spec.roleBindings![i].roleId = e.target.value; })}>{roles.map((r) => <option key={r.id} value={r.id}>{r.name} · {r.id}</option>)}</select>
                <label className="tiny-check"><input type="checkbox" checked={binding.isDefault ?? false} onChange={(e) => edit((next) => { next.spec.roleBindings![i].isDefault = e.target.checked; })} /> 默认角色</label>
                <button className="btn tiny" type="button" onClick={() => edit((next) => next.spec.roleBindings!.splice(i, 1))}>删除</button>
              </div>
            ))}
          </div>
        </div>
        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">ROLE PREVIEW</p><h2>角色预览</h2>
            <select value={previewRole} onChange={(e) => setPreviewRole(e.target.value)}>{roles.map((r) => <option key={r.id} value={r.id}>{r.name} · {r.id}</option>)}</select>
            <div className="role-preview-list">
              {doc.spec.columns.map((column) => {
                const rule = accessForRole[column.fieldRef];
                const denied = rule?.access === "none";
                return <div className={denied ? "role-preview-row denied" : "role-preview-row"} key={column.fieldRef}>
                  <strong>{column.label}</strong><span>{column.fieldRef}</span>
                  <em>{denied ? "越权列 · blocked" : rule?.mask ? rule.mask : rule?.access === "write" ? "可写" : "可读"}</em>
                </div>;
              })}
            </div>
            <p className="fineprint">角色字段规则来自 PermissionPolicy；mask 与 none 会在此预览。可见性/脱敏最终以服务端授权为准。</p>
          </div>
          <div className="panel">
            <p className="eyebrow">LIVE VALIDATION</p><h2>即时提示</h2>
            {allFindings.length === 0 ? <p className="form-success">视图设计校验通过。</p> : allFindings.map((f, i) => (
              <div className="finding" key={`${f.code}-${i}`}><strong>{f.gate} · {f.code} · {f.severity}</strong><span>{f.message}</span>{f.path && <code>{f.path}</code>}</div>
            ))}
            <p className="fineprint">未知字段、越权列、未知角色和不可用行操作会阻止保存；重复列为 warning。</p>
          </div>
        </aside>
      </div>
    </div>
  );
}
