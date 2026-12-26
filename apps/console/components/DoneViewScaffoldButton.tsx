"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";

/** 尚无 .done 视图时的首次初始化按钮：后端幂等创建默认 .done ViewDef 后直接进入设计器。 */
export function DoneViewScaffoldButton({ projectId }: { projectId: string }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function init() {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/projects/${projectId}/view-designer/done-view`, { method: "POST" });
      const data = (await response.json().catch(() => ({}))) as { artifactId?: string; detail?: string; code?: string };
      if (!response.ok || !data.artifactId) {
        setError(data.detail ?? data.code ?? `初始化失败（HTTP ${response.status}）`);
        setBusy(false);
        return;
      }
      router.push(`/designer/views/${data.artifactId}?scene=done`);
    } catch {
      setError("请求失败，请稍后重试");
      setBusy(false);
    }
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
      <div>
        <button className="btn primary" type="button" onClick={init} disabled={busy}>
          {busy ? "初始化中…" : "初始化并打开我的已办视图设计器 →"}
        </button>
      </div>
      {error && <small className="task-error">{error}</small>}
    </div>
  );
}
