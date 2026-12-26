"use client";

import { useState } from "react";

type Memory = { id: string; kind: string; title: string; content: string; sourceRef: string; status: string; expiresAt?: string | null; createdAt: string; confirmedAt?: string | null; updatedAt: string };

export function MemoryBoard({ projectId, memories }: { projectId: string; memories: Memory[] }) {
  const [form, setForm] = useState({ id: "", kind: "decision", title: "", content: "", sourceRef: "", expiresAt: "" });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  async function call(path: string, method: string, body?: unknown) {
    setBusy(true); setError(null);
    const r = await fetch(path, { method, headers: { "Content-Type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });
    const data = await r.json().catch(() => ({}));
    if (!r.ok) { setError(data.detail ?? data.code ?? `请求失败（${r.status}）`); setBusy(false); return false; }
    window.location.reload(); return true;
  }
  function edit(m: Memory) {
    setForm({ id: m.id, kind: m.kind, title: m.title, content: m.content, sourceRef: m.sourceRef, expiresAt: m.expiresAt ? m.expiresAt.slice(0, 16) : "" });
  }
  async function save() {
    const body = { kind: form.kind, title: form.title, content: form.content, sourceRef: form.sourceRef, expiresAt: form.expiresAt ? new Date(form.expiresAt).toISOString() : null };
    await call(form.id ? `/api/project-memories/${form.id}` : `/api/projects/${projectId}/memories`, form.id ? "PUT" : "POST", body);
  }
  return (
    <div className="stack">
      {error && <div className="notice warn" role="alert">{error}</div>}
      <div className="panel">
        <div className="section-head"><h2>{form.id ? "编辑记忆" : "提出记忆"}</h2>
          {form.id && <button className="btn secondary" type="button" onClick={() => setForm({ id: "", kind: "decision", title: "", content: "", sourceRef: "", expiresAt: "" })}>取消编辑</button>}</div>
        <div className="form-grid">
          <label className="task-field"><span>类型</span><select value={form.kind} onChange={(e) => setForm({ ...form, kind: e.target.value })}><option value="decision">决策 decision</option><option value="term">术语 term</option><option value="constraint">约束 constraint</option></select></label>
          <label className="task-field"><span>标题</span><input value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} maxLength={200} /></label>
        </div>
        <label className="task-field"><span>内容</span><textarea rows={4} value={form.content} onChange={(e) => setForm({ ...form, content: e.target.value })} /></label>
        <div className="form-grid">
          <label className="task-field"><span>来源（必填，可填写需求/会议/规则 id）</span><input value={form.sourceRef} onChange={(e) => setForm({ ...form, sourceRef: e.target.value })} /></label>
          <label className="task-field"><span>有效期（可选）</span><input type="datetime-local" value={form.expiresAt} onChange={(e) => setForm({ ...form, expiresAt: e.target.value })} /></label>
        </div>
        <button className="btn primary" type="button" disabled={busy} onClick={save}>{busy ? "保存中…" : form.id ? "保存并重新待确认" : "提交记忆（待确认）"}</button>
        <p className="fineprint">编辑会重置为 proposed，需要 spec.confirm 再次确认；只有 confirmed 且未过期的记忆进入检索上下文。</p>
      </div>
      {memories.length === 0 ? <div className="empty">还没有项目记忆。</div> : memories.map((m) => (
        <div className="panel" key={m.id}>
          <div className="section-head"><div><p className="eyebrow">{m.kind}</p><h2>{m.title}</h2></div><span className="pill">{m.status}</span></div>
          <p>{m.content}</p>
          <p className="fineprint">来源 {m.sourceRef} · 更新 {new Date(m.updatedAt).toLocaleString("zh-CN")}{m.expiresAt ? ` · 到期 ${new Date(m.expiresAt).toLocaleString("zh-CN")}` : ""}{m.confirmedAt ? ` · 确认 ${new Date(m.confirmedAt).toLocaleString("zh-CN")}` : ""}</p>
          <div className="approval-actions">
            <button className="btn secondary" type="button" onClick={() => edit(m)} disabled={busy}>编辑</button>
            {m.status === "proposed" && <button className="btn primary" type="button" onClick={() => call(`/api/project-memories/${m.id}/confirm`, "POST")} disabled={busy}>确认</button>}
            {m.status !== "expired" && <button className="btn secondary" type="button" onClick={() => call(`/api/project-memories/${m.id}/expire`, "POST")} disabled={busy}>过期</button>}
            <button className="btn secondary" type="button" onClick={() => { if (window.confirm("永久遗忘此条项目记忆？")) void call(`/api/project-memories/${m.id}`, "DELETE"); }} disabled={busy}>遗忘</button>
          </div>
        </div>
      ))}
    </div>
  );
}
