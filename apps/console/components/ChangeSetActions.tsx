"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { ApplyResult, ChangeSetDetail, Problem } from "@/lib/types";

async function problemMessage(response: Response, fallback: string): Promise<string> {
  const problem = (await response.json().catch(() => null)) as Problem | null;
  return problem?.detail ?? problem?.code ?? `${fallback}（HTTP ${response.status}）`;
}

export function ChangeSetActions({ detail }: { detail: ChangeSetDetail }) {
  const router = useRouter();
  const [decisions, setDecisions] = useState<Record<string, "accepted" | "rejected">>(() =>
    Object.fromEntries(detail.atomicGroups.map((group) => [group.id, "accepted" as const])));
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState<"validate" | "apply" | "reject" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const validation = detail.latestValidation;
  const reviewable = detail.status === "open" || detail.status === "in_review";
  const stale = detail.projectDraftRevision !== undefined
    && detail.baseRevision !== detail.projectDraftRevision;
  const canValidate = reviewable && !stale;
  const canApply = reviewable && !stale
    ? validation?.status === "warned" || validation?.status === "passed"
    : false;

  async function validate() {
    setBusy("validate");
    setError(null);
    setMessage(null);
    try {
      const response = await fetch(`/api/change-sets/${detail.id}/validate`, { method: "POST" });
      if (!response.ok) throw new Error(await problemMessage(response, "validate 失败"));
      setMessage("validate 已返回；先读 findings / gates，再决定 H2。");
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "validate 失败");
    } finally {
      setBusy(null);
    }
  }

  async function apply() {
    setBusy("apply");
    setError(null);
    setMessage(null);
    try {
      const response = await fetch(`/api/change-sets/${detail.id}/apply`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "If-Match": `"rev-${detail.baseRevision}"`,
        },
        body: JSON.stringify({
          baseRevision: detail.baseRevision,
          groupDecisions: detail.atomicGroups.map((group) => ({
            groupId: group.id,
            decision: decisions[group.id] ?? "accepted",
          })),
        }),
      });
      if (!response.ok) throw new Error(await problemMessage(response, "apply 失败"));
      const result = (await response.json()) as ApplyResult;
      setMessage(`H2 已提交：项目草稿 rev ${result.revision}，${result.artifacts.length} 个新修订。`);
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "apply 失败");
    } finally {
      setBusy(null);
    }
  }

  async function reject() {
    setBusy("reject");
    setError(null);
    setMessage(null);
    try {
      const response = await fetch(`/api/change-sets/${detail.id}/reject`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ reason: reason.trim() || null }),
      });
      if (!response.ok) throw new Error(await problemMessage(response, "拒绝失败"));
      setMessage("候选变更已拒绝（rejected），不再阻塞发布前检查。");
      setReason("");
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "拒绝失败");
    } finally {
      setBusy(null);
    }
  }

  return (
    <div className="actions">
      {stale && (
        <div className="notice warn" role="status">
          此候选变更基于 base rev {detail.baseRevision}，项目当前草稿已推进到 rev {detail.projectDraftRevision}，
          无法再 validate / apply。请拒绝（放弃）它，或基于当前草稿重新创建候选变更。
        </div>
      )}
      {reviewable && !stale && detail.atomicGroups.map((group) => (
        <label className="decision-row" key={group.id}>
          <span>G-{group.groupNo} 决定</span>
          <select value={decisions[group.id]}
                  onChange={(e) => setDecisions((prev) => ({
                    ...prev,
                    [group.id]: e.target.value as "accepted" | "rejected",
                  }))}>
            <option value="accepted">接受（accepted）</option>
            <option value="rejected">拒绝（rejected）</option>
          </select>
        </label>
      ))}
      <button className="btn secondary" type="button" onClick={validate}
              disabled={!canValidate || busy !== null}>
        {busy === "validate" ? "验证中…" : "运行 validate"}
      </button>
      <button className="btn primary" type="button" onClick={apply}
              disabled={!canApply || busy !== null}>
        {busy === "apply" ? "应用中…" : "H2 接受并 apply"}
      </button>
      {reviewable && (
        <div className="reject-block">
          <label className="task-field">
            <span>拒绝原因（可选）</span>
            <input value={reason} onChange={(e) => setReason(e.target.value)}
                   placeholder={stale ? "例如：基于旧草稿，已重新创建" : "例如：方案已调整，不再需要"} />
          </label>
          <button className="btn secondary" type="button" onClick={reject}
                  disabled={busy !== null}>
            {busy === "reject" ? "拒绝中…" : stale ? "拒绝（放弃）过期候选变更" : "拒绝候选变更"}
          </button>
        </div>
      )}
      {error && <p className="form-error">{error}</p>}
      {message && <p className="form-success">{message}</p>}
    </div>
  );
}
