"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Problem } from "@/lib/types";

export function NewReleaseForm({ projectId }: { projectId: string }) {
  const router = useRouter();
  const [note, setNote] = useState("");
  const [rollbackPlan, setRollbackPlan] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/projects/${projectId}/releases`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ note, rollbackPlan }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as Problem | null;
        throw new Error(problem?.detail ?? `创建失败（HTTP ${response.status}）`);
      }
      const release = (await response.json()) as { id: string };
      router.push(`/releases/${release.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={submit}>
      <label>
        <span>发布说明</span>
        <input value={note} onChange={(e) => setNote(e.target.value)} required maxLength={4000}
               placeholder="例如：请假申请首版发布" />
      </label>
      <label>
        <span>回滚方案</span>
        <textarea value={rollbackPlan} onChange={(e) => setRollbackPlan(e.target.value)} rows={3}
                  placeholder="例如：回滚到上一生产版本 v1" />
      </label>
      <p className="fineprint">
        发布包是当前已接受工件的不可变快照；创建后依次 dev → staging → 发布前检查 → H3 审批 → prod。
      </p>
      {error && <p className="form-error">{error}</p>}
      <button className="btn primary" type="submit" disabled={busy}>
        {busy ? "创建中…" : "创建发布包"}
      </button>
    </form>
  );
}
