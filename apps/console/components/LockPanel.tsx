"use client";

import { useEffect, useState } from "react";

type Lock = { id: string; artifactId: string; elementPath: string; reason?: string | null; lockedBy: string; lockedAt: string };
export function LockPanel({ projectId, artifactId, defaultPath }: { projectId: string; artifactId: string; defaultPath: string }) {
  const [locks, setLocks] = useState<Lock[]>([]);
  const [path, setPath] = useState(defaultPath);
  const [reason, setReason] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => { setPath(defaultPath); }, [defaultPath]);
  async function load() {
    const response = await fetch(`/api/projects/${projectId}/locks`);
    if (response.ok) setLocks((await response.json() as Lock[]).filter((lock) => lock.artifactId === artifactId));
  }
  useEffect(() => { void load(); }, [projectId, artifactId]);
  async function lock() {
    setBusy(true); setError(null);
    try {
      const response = await fetch(`/api/projects/${projectId}/locks`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ artifactId, path, reason }) });
      if (!response.ok) throw new Error(((await response.json().catch(() => null)) as { detail?: string } | null)?.detail ?? "锁定失败");
      await load();
    } catch (e) { setError(e instanceof Error ? e.message : "锁定失败"); }
    finally { setBusy(false); }
  }
  async function release(id: string) {
    setBusy(true); setError(null);
    try {
      const response = await fetch(`/api/locks/${id}`, { method: "DELETE" });
      if (!response.ok) throw new Error(((await response.json().catch(() => null)) as { detail?: string } | null)?.detail ?? "解锁失败");
      await load();
    } catch (e) { setError(e instanceof Error ? e.message : "解锁失败"); }
    finally { setBusy(false); }
  }
  return (
    <details className="panel lock-panel">
      <summary><span className="eyebrow">ELEMENT LOCKS · FR-03-06</span><strong>元素锁（{locks.length}）</strong></summary>
      <p className="fineprint">对 Agent 和普通编辑者都只读：锁定后新的 ChangeSet 创建/validate/apply 会返回 OBJECT_LOCKED，需先解锁。解锁需要 artifact.edit 权限并写审计。</p>
      <div className="suggestion-form">
        <label><span>锁定路径（JSON Pointer；“/”= 整个工件）</span><input value={path} onChange={(e) => setPath(e.target.value)} /></label>
        <label><span>原因</span><input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="例如：评审中" /></label>
        <button className="btn secondary" type="button" onClick={lock} disabled={busy}>{busy ? "处理中…" : "锁定该元素"}</button>
      </div>
      {error && <p className="form-error">{error}</p>}
      {locks.map((lock) => <div className="group-row" key={lock.id}>
        <div><strong>{lock.elementPath}</strong><span className="pill subtle">{lock.lockedBy.slice(0, 8)}…</span></div>
        <p>{lock.reason || "（无原因）"}</p>
        <button className="btn tiny" type="button" onClick={() => release(lock.id)} disabled={busy}>解锁</button>
      </div>)}
    </details>
  );
}
