"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { AppSpecRecord } from "@/lib/types";

async function errorMessage(response: Response, fallback: string): Promise<string> {
  const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
  return problem?.detail ?? `${fallback}（HTTP ${response.status}）`;
}

export function AppSpecEditor({ requirementId, latest, canEdit = true, canConfirm = true }: {
  requirementId: string;
  latest: AppSpecRecord | null;
  canEdit?: boolean;
  canConfirm?: boolean;
}) {
  const router = useRouter();
  const [text, setText] = useState(latest ? JSON.stringify(latest.content, null, 2) : "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const draft = latest?.status === "draft";

  async function generate() {
    setBusy(true); setError(null); setMessage(null);
    try {
      const response = await fetch(`/api/requirements/${requirementId}/app-specs`, { method: "POST" });
      if (!response.ok) throw new Error(await errorMessage(response, "生成失败"));
      setMessage("已生成新的 AppSpec 草稿。");
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "生成失败");
    } finally { setBusy(false); }
  }

  async function save() {
    if (!latest) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      let content: unknown;
      try { content = JSON.parse(text); } catch { throw new Error("AppSpec 不是合法 JSON"); }
      const response = await fetch(`/api/app-specs/${latest.id}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ content }),
      });
      if (!response.ok) throw new Error(await errorMessage(response, "保存失败"));
      setMessage("草稿已保存，摘要已更新。");
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "保存失败");
    } finally { setBusy(false); }
  }

  async function confirm() {
    if (!latest) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      const response = await fetch(`/api/app-specs/${latest.id}/confirm`, { method: "POST" });
      if (!response.ok) {
        if (response.status === 403) {
          throw new Error("当前身份没有 H1 确认权限（需要 spec.confirm，由业务负责人、构建者或应用所有者执行）。请项目管理员分配相应角色后切换到该身份。");
        }
        throw new Error(await errorMessage(response, "确认失败"));
      }
      setMessage(`AppSpec v${latest.versionNo} 已确认并冻结为不可变版本。`);
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "确认失败");
    } finally { setBusy(false); }
  }

  return (
    <div className="appspec-editor">
      {latest && (
        <div className="trial-tools">
          <span className="muted">v{latest.versionNo} · {latest.status} · digest {latest.digest.slice(0, 12)}…</span>
        </div>
      )}
      <textarea className="json-editor" spellCheck={false} value={text}
                onChange={(e) => setText(e.target.value)} readOnly={!draft || !canEdit}
                placeholder="点击“生成 AppSpec 草稿”…" rows={18} />
      {error && <p className="form-error">{error}</p>}
      {message && <p className="form-success">{message}</p>}
      <div className="trial-footer">
        {canEdit ? (
          <button className="btn primary" type="button" onClick={generate} disabled={busy}>
            {busy ? "处理中…" : "生成 AppSpec 草稿"}
          </button>
        ) : (
          <span className="muted">只读：需要 <code>spec.edit</code> 才能生成或保存 AppSpec。</span>
        )}
        {draft && canEdit && (
          <button className="btn secondary" type="button" onClick={save} disabled={busy}>保存修改</button>
        )}
        {draft && canConfirm && (
          <>
            <button className="btn primary" type="button" onClick={confirm} disabled={busy}>确认 AppSpec（H1）</button>
          </>
        )}
      </div>
      {draft && !canConfirm && (
        <p className="fineprint">H1 确认需要 <code>spec.confirm</code>（业务负责人 / 构建者 / 应用所有者）；当前身份可编辑草稿但不能确认。</p>
      )}
    </div>
  );
}
