"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

export function GenerationLauncher({ appSpecId }: { appSpecId: string }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function create() {
    setBusy(true); setError(null);
    try {
      const response = await fetch(`/api/app-specs/${appSpecId}/generation-plans`, { method: "POST" });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `创建计划失败（HTTP ${response.status}）`);
      }
      const plan = (await response.json()) as { id: string };
      router.push(`/generation-plans/${plan.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建计划失败");
    } finally { setBusy(false); }
  }

  return (
    <div className="trial-footer">
      <button className="btn secondary" type="button" onClick={create} disabled={busy}>
        {busy ? "创建中…" : "生成计划与工件 →"}
      </button>
      {error && <p className="form-error">{error}</p>}
    </div>
  );
}
