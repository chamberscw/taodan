"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

type SuggestedOperation = { op: string; path: string; value: unknown };
type Suggestion = {
  id: string; status: string; title: string; rationale: string; impact: string; risk: string;
  operations: SuggestedOperation[]; before: unknown; after: unknown; baseDigest: string;
  currentDigest: string; changeSetId?: string | null;
};

export function LocalSuggestionPanel({ artifactId, defaultSelectionPath }: { artifactId: string; defaultSelectionPath: string }) {
  const router = useRouter();
  const [path, setPath] = useState(defaultSelectionPath);
  const [instruction, setInstruction] = useState("");
  const [suggestion, setSuggestion] = useState<Suggestion | null>(null);
  const [busy, setBusy] = useState<"create" | "accept" | "ignore" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  useEffect(() => { setPath(defaultSelectionPath); setSuggestion(null); setError(null); setMessage(null); }, [defaultSelectionPath]);

  async function post(url: string, body?: unknown) {
    const response = await fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });
    const data = await response.json().catch(() => null);
    if (!response.ok) throw new Error((data as { detail?: string } | null)?.detail ?? `请求失败（HTTP ${response.status}）`);
    return data;
  }

  async function suggest() {
    setBusy("create"); setError(null); setMessage(null); setSuggestion(null);
    try {
      const data = await post(`/api/artifacts/${artifactId}/local-suggestions`, { selectionPath: path, instruction }) as Suggestion;
      setSuggestion(data);
    } catch (e) { setError(e instanceof Error ? e.message : "生成建议失败"); }
    finally { setBusy(null); }
  }

  async function accept() {
    if (!suggestion) return;
    setBusy("accept"); setError(null);
    try {
      const data = await post(`/api/local-suggestions/${suggestion.id}/accept`) as { changeSet: { id: string } };
      setMessage(`已生成 ChangeSet ${data.changeSet.id}：先跑 G0–G4，再进入 H2。`);
      router.push(`/change-sets/${data.changeSet.id}`);
    } catch (e) { setError(e instanceof Error ? e.message : "接受失败"); }
    finally { setBusy(null); }
  }

  async function ignore() {
    if (!suggestion) return;
    setBusy("ignore"); setError(null);
    try { await post(`/api/local-suggestions/${suggestion.id}/ignore`); setSuggestion(null); setMessage("建议已忽略，未写入草稿。"); }
    catch (e) { setError(e instanceof Error ? e.message : "忽略失败"); }
    finally { setBusy(null); }
  }

  return (
    <div className="panel suggestion-panel">
      <p className="eyebrow">LOCAL EDIT · FR-03-04</p>
      <h2>对话式局部修改</h2>
      <p className="fineprint">只针对当前选择提出建议，接受前不改草稿。确定性局部指令不调用模型；生成后若工件变化，建议会过期。</p>
      <div className="suggestion-form">
        <label><span>选择路径（JSON Pointer；支持字段/节点/规则行 id）</span><input value={path} onChange={(e) => setPath(e.target.value)} /></label>
        <label><span>自然语言指令</span><input value={instruction} onChange={(e) => setInstruction(e.target.value)} placeholder="例如：必填 / 标签改为 付款金额 / 审批人改为 role.department_manager / 阈值改为 50000" /></label>
        <button className="btn secondary" type="button" onClick={suggest} disabled={busy !== null || !instruction.trim()}>{busy === "create" ? "生成建议中…" : "生成建议（不写入）"}</button>
      </div>
      {error && <p className="form-error">{error}</p>}
      {message && <p className="form-success">{message}</p>}
      {suggestion && (
        <div className="suggestion-card">
          <header><strong>{suggestion.title}</strong><span className={`status status-${suggestion.status === "open" ? "pending" : suggestion.status === "stale" ? "blocked" : "passed"}`}>{suggestion.status}</span></header>
          <p><b>理由：</b>{suggestion.rationale}</p>
          <p><b>影响：</b>{suggestion.impact}</p>
          <p><b>风险：</b>{suggestion.risk}</p>
          <div className="suggestion-ops">
            {suggestion.operations.map((op, i) => (
              <div key={i}><code>{op.op} {op.path}</code><span>{JSON.stringify(op.value)}</span></div>
            ))}
          </div>
          {suggestion.status === "stale" && <div className="notice warn">工件已变化：建议过期，不能接受。请基于最新基线重新生成。</div>}
          <div className="designer-toolbar-actions">
            <button className="btn primary" type="button" onClick={accept} disabled={busy !== null || suggestion.status !== "open"}>{busy === "accept" ? "生成候选中…" : "接受并生成 ChangeSet"}</button>
            <button className="btn secondary" type="button" onClick={ignore} disabled={busy !== null || suggestion.status !== "open"}>忽略</button>
          </div>
        </div>
      )}
    </div>
  );
}
