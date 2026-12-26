"use client";

import { useState } from "react";

export type Policy = { configured: boolean; enabled: boolean; monthlyBudgetMicros: number; warningPercent: number; maxConcurrentAgentRuns: number; inputPriceMicrosPerMillion: number; outputPriceMicrosPerMillion: number };
export function AiBudgetPanel({ projectId, policy }: { projectId: string; policy: Policy }) {
  const [form, setForm] = useState({ enabled: policy.enabled, monthlyBudgetMicros: policy.monthlyBudgetMicros, warningPercent: policy.warningPercent, maxConcurrentAgentRuns: policy.maxConcurrentAgentRuns, inputPriceMicrosPerMillion: policy.inputPriceMicrosPerMillion, outputPriceMicrosPerMillion: policy.outputPriceMicrosPerMillion, reason: "" });
  const [amount, setAmount] = useState(""); const [reason, setReason] = useState(""); const [busy, setBusy] = useState(false); const [error, setError] = useState<string | null>(null);
  async function call(path: string, method: string, body: unknown) {
    setBusy(true); setError(null);
    const r = await fetch(path, { method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
    const data = await r.json().catch(() => ({}));
    if (!r.ok) { setError(data.detail ?? data.code ?? `请求失败（${r.status}）`); setBusy(false); return; }
    window.location.reload();
  }
  const num = (v: string) => Number(v);
  return (
    <div className="stack">
      {error && <div className="notice warn" role="alert">{error}</div>}
      <div className="panel"><div className="section-head"><div><p className="eyebrow">POLICY</p><h2>预算与并发策略</h2></div><span className="pill">{policy.configured ? (policy.enabled ? "已启用" : "已停用") : "未配置"}</span></div>
        <div className="impact-grid metric-grid"><span>开关 <input type="checkbox" checked={form.enabled} onChange={(e) => setForm({ ...form, enabled: e.target.checked })} /></span><span>月度预算(百万分之一货币单位) <input type="number" value={form.monthlyBudgetMicros} onChange={(e) => setForm({ ...form, monthlyBudgetMicros: num(e.target.value) })} /></span><span>提醒百分比 <input type="number" value={form.warningPercent} onChange={(e) => setForm({ ...form, warningPercent: num(e.target.value) })} /></span><span>最大并发 AgentRun <input type="number" value={form.maxConcurrentAgentRuns} onChange={(e) => setForm({ ...form, maxConcurrentAgentRuns: num(e.target.value) })} /></span><span>输入价格/百万 token <input type="number" value={form.inputPriceMicrosPerMillion} onChange={(e) => setForm({ ...form, inputPriceMicrosPerMillion: num(e.target.value) })} /></span><span>输出价格/百万 token <input type="number" value={form.outputPriceMicrosPerMillion} onChange={(e) => setForm({ ...form, outputPriceMicrosPerMillion: num(e.target.value) })} /></span></div>
        <label className="task-field"><span>变更原因（审计）</span><input value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} /></label>
        <button className="btn primary" type="button" disabled={busy} onClick={() => call(`/api/projects/${projectId}/ai-budget`, "PUT", form)}>{busy ? "保存中…" : "保存策略"}</button>
        <p className="fineprint">1,000,000 micros = 1 个货币单位。模型调用前检查预算；预算耗尽返回 409 AI_BUDGET_EXCEEDED；AgentRun 创建检查并发上限。</p>
      </div>
      <div className="panel"><div className="section-head"><div><p className="eyebrow">AUDITED ADJUSTMENT</p><h2>追加/调整预算台账</h2></div></div>
        <div className="form-grid"><label className="task-field"><span>金额（micros，可为负用于更正）</span><input type="number" value={amount} onChange={(e) => setAmount(e.target.value)} /></label><label className="task-field"><span>原因（必填）</span><input value={reason} onChange={(e) => setReason(e.target.value)} /></label></div>
        <button className="btn secondary" type="button" disabled={busy} onClick={() => call(`/api/projects/${projectId}/ai-budget/adjustments`, "POST", { amountMicros: Number(amount), reason })}>{busy ? "提交中…" : "追加审计调整"}</button>
      </div>
    </div>
  );
}
