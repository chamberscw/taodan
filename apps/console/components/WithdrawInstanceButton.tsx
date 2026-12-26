"use client";

import { useState } from "react";
import { useRouter } from "next/navigation";

export function WithdrawInstanceButton({ instanceId, label = "撤回" }: { instanceId: string; label?: string }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function withdraw() {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/instances/${instanceId}/withdraw`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ reason: "发起人撤回" }),
      });
      if (!response.ok) {
        const data = await response.json().catch(() => ({}));
        setError(data.detail ?? data.code ?? `撤回失败（${response.status}）`);
        setBusy(false);
        return;
      }
      router.refresh();
      setBusy(false);
    } catch {
      setError("请求失败，console 或 control API 暂不可达");
      setBusy(false);
    }
  }

  return (
    <span className="inline-actions">
      <button className="btn tiny" type="button" disabled={busy} onClick={withdraw}>{busy ? "撤回中…" : label}</button>
      {error && <small className="task-error">{error}</small>}
    </span>
  );
}
