"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Problem } from "@/lib/types";

type Props = {
  projectId: string;
  projectName: string;
  variant?: "detail" | "row";
};

/**
 * Two-step destructive action: open the confirm panel, type the exact project
 * name, then DELETE /api/projects/{id} (proxied to /v1). The server enforces
 * project.delete and cascades in one transaction; this is only the UI guard.
 */
export function DeleteProjectButton({ projectId, projectName, variant = "detail" }: Props) {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  const [confirmation, setConfirmation] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const matches = confirmation.trim() === projectName;

  async function remove() {
    if (!matches || busy) return;
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/projects/${projectId}`, { method: "DELETE" });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as Problem | null;
        throw new Error(problem?.detail ?? problem?.code ?? `删除失败（HTTP ${response.status}）`);
      }
      router.push("/");
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "删除失败");
      setBusy(false);
    }
  }

  function close() {
    setOpen(false);
    setConfirmation("");
    setError(null);
  }

  return (
    <div className="delete-project">
      <button type="button" className={`btn ${variant === "row" ? "tiny " : ""}danger`}
              aria-expanded={open} onClick={() => (open ? close() : setOpen(true))}>
        删除项目
      </button>
      {open && (
        <div className="delete-confirm" role="dialog" aria-label="确认删除项目">
          <strong>永久删除「{projectName}」？</strong>
          <p className="fineprint">
            将级联清除该项目的工件、需求、ChangeSet、发布与运行数据，且不可恢复；审计事件保留。
          </p>
          <label>
            <span>输入项目名称以确认</span>
            <input value={confirmation} onChange={(e) => setConfirmation(e.target.value)}
                   placeholder={projectName} autoComplete="off" disabled={busy} />
          </label>
          {error && <p className="form-error">{error}</p>}
          <div className="delete-confirm-actions">
            <button type="button" className="btn secondary tiny" onClick={close} disabled={busy}>取消</button>
            <button type="button" className="btn danger solid tiny" onClick={remove} disabled={!matches || busy}>
              {busy ? "删除中…" : "永久删除"}
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
