"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export function RunGenerationButton({ planId }: { planId: string }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function run() {
    setBusy(true); setError(null);
    try {
      const response = await fetch(`/api/generation-plans/${planId}/run`, { method: "POST" });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `运行失败（HTTP ${response.status}）`);
      }
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "运行失败");
    } finally { setBusy(false); }
  }

  return (
    <div className="trial-footer">
      <button className="btn primary" type="button" onClick={run} disabled={busy}>
        {busy ? "生成中…" : "运行生成任务"}
      </button>
      {error && <p className="form-error">{error}</p>}
    </div>
  );
}
