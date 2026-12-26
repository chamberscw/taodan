"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Clarification } from "@/lib/types";

const STATUS_LABEL: Record<string, string> = {
  open: "待回答", answered: "已回答", accepted: "按假设接受", rejected: "标记不阻断",
};

export function ClarificationInbox({ clarifications }: { clarifications: Clarification[] }) {
  if (clarifications.length === 0) {
    return <div className="empty">暂无澄清问题。</div>;
  }
  return <div className="clarification-list">
    {clarifications.map((item) => <ClarificationCard key={item.id} item={item} />)}
  </div>;
}

function ClarificationCard({ item }: { item: Clarification }) {
  const router = useRouter();
  const [answer, setAnswer] = useState(item.answer ?? "");
  const [assumption, setAssumption] = useState(item.assumption ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const open = item.status === "open";
  const assume = answer.includes("不确定");

  async function respond(mode: string) {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/clarifications/${item.id}/respond`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ mode, answer: answer || null, assumption: assumption || null }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `提交失败（HTTP ${response.status}）`);
      }
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "提交失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <article className={`clarification ${open ? "" : "clarification-resolved"}`}>
      <header>
        <div>
          <span className="pill subtle">影响 {item.impactScore}</span>
          {item.code && <code>{item.code}</code>}
        </div>
        <span className={`status status-${item.status}`}>{STATUS_LABEL[item.status] ?? item.status}</span>
      </header>
      <h3>{item.question}</h3>
      <p className="fineprint">{item.reason}</p>
      {open ? (
        <>
          <select value={answer} onChange={(e) => setAnswer(e.target.value)}>
            <option value="">选择一个答案…</option>
            {item.options.map((option) => <option key={option} value={option}>{option}</option>)}
          </select>
          {assume && (
            <input value={assumption} onChange={(e) => setAssumption(e.target.value)}
                   placeholder="请说明要接受的假设（必填）" />
          )}
          {error && <p className="form-error">{error}</p>}
          <div className="clarification-actions">
            <button className="btn primary" type="button" disabled={busy || !answer} onClick={() => respond(assume ? "assume" : "answer")}>
              {busy ? "提交中…" : assume ? "按假设接受" : "提交回答"}
            </button>
            <button className="btn secondary" type="button" disabled={busy} onClick={() => respond("not_blocking")}>
              标记为不阻断
            </button>
          </div>
        </>
      ) : (
        <p className="answer-text">
          {item.assumption || item.answer || "（无文本）"}
        </p>
      )}
    </article>
  );
}
