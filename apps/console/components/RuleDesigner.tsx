"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import type { DesignerRuleDocument, DesignerRuleFinding, FieldOption, RuleEvaluationPreview } from "@/lib/types";
import { LocalSuggestionPanel } from "./LocalSuggestionPanel";
import { useDesignerHistory } from "@/lib/use-designer-history";
import { DesignerHistoryControls } from "./DesignerHistoryControls";
import { LockPanel } from "./LockPanel";

const OPS = ["eq", "ne", "gt", "gte", "lt", "lte", "in", "isNull", "notNull"];
const TYPES = ["text", "textarea", "number", "currency", "date", "select", "user", "department", "attachment", "boolean"];
const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
const suffix = () => Math.random().toString(36).slice(2, 7);

export function RuleDesigner({ artifactId, projectId, baseRevision, revisionNo, initialContent, fields }: {
  artifactId: string; projectId: string; baseRevision: number; revisionNo: number;
  initialContent: DesignerRuleDocument; fields: FieldOption[];
}) {
  const router = useRouter();
  const [doc, setDoc] = useState<DesignerRuleDocument>(() => clone(initialContent));
  const history = useDesignerHistory(doc, setDoc, `loom-designer:rule:${artifactId}:${revisionNo}`);
  const [findings, setFindings] = useState<DesignerRuleFinding[]>([]);
  const [sample, setSample] = useState<Record<string, string>>({});
  const [evaluation, setEvaluation] = useState<RuleEvaluationPreview | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const serialized = JSON.stringify(doc);

  useEffect(() => {
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      try {
        const response = await fetch("/api/lowcode/rules/validate", { method: "POST", headers: { "Content-Type": "application/json" }, body: serialized, signal: controller.signal });
        if (response.ok) setFindings((await response.json()) as DesignerRuleFinding[]);
      } catch { /* the next edit retries; save performs an authoritative check */ }
    }, 250);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [serialized]);

  function edit(mutate: (next: DesignerRuleDocument) => void) {
    history.record(doc);
    setDoc((previous) => { const next = clone(previous); mutate(next); return next; });
    setEvaluation(null);
    setError(null);
  }
  function updateInput(index: number, patch: Record<string, unknown>) { edit((next) => Object.assign(next.spec.inputs[index], patch)); }
  function updateOutput(index: number, patch: Record<string, unknown>) { edit((next) => Object.assign(next.spec.outputs[index], patch)); }
  function addInput() { edit((next) => next.spec.inputs.push({ key: `input_${suffix()}`, label: "新输入", type: "text" })); }
  function addOutput() { edit((next) => next.spec.outputs.push({ key: `output_${suffix()}`, label: "新输出", type: "boolean" })); }
  function removeInput(index: number) { edit((next) => next.spec.inputs.splice(index, 1)); }
  function removeOutput(index: number) { edit((next) => next.spec.outputs.splice(index, 1)); }

  function addRow() { edit((next) => next.spec.rows.push({ id: `row.new_${suffix()}`, conditions: [], outcomes: Object.fromEntries(next.spec.outputs.map((o) => [o.key, o.type === "boolean" ? false : ""])) })); }
  function removeRow(index: number) { edit((next) => next.spec.rows.splice(index, 1)); }
  function addCondition(rowIndex: number) { edit((next) => next.spec.rows[rowIndex].conditions.push({ input: next.spec.inputs[0]?.key ?? "", op: "eq", value: "" })); }
  function removeCondition(rowIndex: number, index: number) { edit((next) => next.spec.rows[rowIndex].conditions.splice(index, 1)); }
  function updateCondition(rowIndex: number, index: number, patch: Record<string, unknown>) {
    edit((next) => Object.assign(next.spec.rows[rowIndex].conditions[index], patch));
  }
  function conditionText(value: unknown): string {
    if (value === undefined || value === null) return "";
    if (Array.isArray(value)) return value.map(String).join(",");
    return String(value);
  }
  function setConditionValue(rowIndex: number, index: number, raw: string) {
    const op = doc.spec.rows[rowIndex].conditions[index].op;
    const value = raw.trim() === "" ? undefined : op === "in" ? raw.split(",").map((v) => v.trim()).filter(Boolean) : raw;
    updateCondition(rowIndex, index, { value });
  }
  function setOutcome(rowIndex: number, key: string, raw: string, type: string) {
    let value: unknown = raw;
    if (type === "boolean") value = raw === "true";
    else if ((type === "number" || type === "currency") && raw !== "") value = Number(raw);
    edit((next) => { next.spec.rows[rowIndex].outcomes[key] = value; });
  }

  async function runSample() {
    setError(null); setMessage(null);
    try {
      const inputs: Record<string, unknown> = {};
      for (const input of doc.spec.inputs) {
        const raw = sample[input.key] ?? "";
        if (raw === "") { inputs[input.key] = null; continue; }
        if (input.type === "number" || input.type === "currency") inputs[input.key] = Number(raw);
        else if (input.type === "boolean") inputs[input.key] = raw === "true";
        else inputs[input.key] = raw;
      }
      const response = await fetch("/api/lowcode/rules/evaluate-candidate", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ document: doc, inputs }) });
      if (!response.ok) throw new Error(`样例执行失败（HTTP ${response.status}）`);
      const result = await response.json() as { valid: boolean; evaluation?: RuleEvaluationPreview; error?: string };
      setEvaluation(result.evaluation ?? null);
      if (!result.valid) throw new Error(result.error ?? "设计校验未通过，先修正 findings。");
    } catch (e) { setError(e instanceof Error ? e.message : "样例执行失败"); }
  }

  async function submitCandidate() {
    setBusy(true); setError(null); setMessage(null);
    try {
      const validationResponse = await fetch("/api/lowcode/rules/validate", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(doc) });
      const validation = await validationResponse.json() as { valid: boolean; findings: DesignerRuleFinding[] };
      setFindings(validation.findings ?? []);
      if (!validation.valid) throw new Error("规则表存在错误，先修正 findings。");
      const response = await fetch(`/api/projects/${projectId}/change-sets`, {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ intent: `规则设计器：${doc.spec.name || "未命名规则"}`, baseRevision,
          operations: [{ artifactId, op: "replace", path: "/spec", value: doc.spec }] }),
      });
      if (!response.ok) { const p = await response.json().catch(() => null) as { detail?: string } | null; throw new Error(p?.detail ?? `提交候选失败（HTTP ${response.status}）`); }
      const cs = await response.json() as { id: string };
      const run = await fetch(`/api/change-sets/${cs.id}/validate`, { method: "POST" });
      if (!run.ok) throw new Error("候选已创建，但 validate 失败；请在候选页重试");
      const detail = await run.json() as { latestValidation?: { status: string; findings?: DesignerRuleFinding[] } };
      if (detail.latestValidation?.status === "blocked") {
        setFindings(detail.latestValidation.findings ?? []);
        throw new Error("G0–G4 校验被阻断：候选已创建但没有进入 H2 apply。请根据 findings 修复后重新提交。");
      }
      router.push(`/change-sets/${cs.id}`);
    } catch (e) { setError(e instanceof Error ? e.message : "提交失败"); }
    finally { setBusy(false); }
  }

  const invalid = findings.filter((finding) => finding.severity !== "warning");
  return (
    <div>
      <section className="designer-toolbar panel">
        <label><span>规则集名称</span><input className="designer-title-input" value={doc.spec.name} onChange={(e) => edit((next) => { next.spec.name = e.target.value; })} /></label>
        <label><span>命中策略 hitPolicy</span><select value={doc.spec.hitPolicy} onChange={(e) => edit((next) => { next.spec.hitPolicy = e.target.value; })}>{["unique", "first", "collect"].map((p) => <option key={p} value={p}>{p}</option>)}</select></label>
        <span className="pill subtle">base rev {baseRevision} · artifact rev {revisionNo}</span>
        <div className="designer-toolbar-actions">
          <Link className="btn secondary" href={`/history/${artifactId}`}>版本历史 →</Link>
          <button className="btn primary" type="button" onClick={submitCandidate} disabled={busy}>{busy ? "校验并提交中…" : "提交候选变更（H2 审核）"}</button>
        </div>
      </section>
      {error && <div className="notice warn">{error}</div>}
      {message && <div className="notice">{message}</div>}
      <LockPanel projectId={projectId} artifactId={artifactId} defaultPath="/spec" />
      <DesignerHistoryControls history={history} />
      <LocalSuggestionPanel artifactId={artifactId} defaultSelectionPath={doc.spec.rows[0] ? "/spec/rows/0" : "/spec"} />
      <div className="rule-designer-grid">
        <div className="stack">
          <div className="panel">
            <SectionTitle eyebrow="INPUT COLUMNS" title="输入列" onAdd={addInput} addLabel="+ 输入列" />
            <div className="rule-column-list">
              {doc.spec.inputs.map((input, i) => (
                <div className="rule-column-row" key={i}>
                  <input aria-label="输入 key" placeholder="key" value={input.key} onChange={(e) => updateInput(i, { key: e.target.value })} />
                  <input aria-label="输入标签" placeholder="label" value={input.label ?? ""} onChange={(e) => updateInput(i, { label: e.target.value })} />
                  <select value={input.type} onChange={(e) => updateInput(i, { type: e.target.value })}>{TYPES.map((t) => <option key={t}>{t}</option>)}</select>
                  <select value={input.fieldRef ?? ""} onChange={(e) => updateInput(i, { fieldRef: e.target.value || undefined })}>
                    <option value="">（无字段引用）</option>
                    {fields.map((f) => <option key={f.id} value={f.id}>{f.label} · {f.id}</option>)}
                  </select>
                  <button className="btn tiny" type="button" onClick={() => removeInput(i)}>删除</button>
                </div>
              ))}
            </div>
          </div>
          <div className="panel">
            <SectionTitle eyebrow="OUTPUT COLUMNS" title="输出列" onAdd={addOutput} addLabel="+ 输出列" />
            <div className="rule-column-list">
              {doc.spec.outputs.map((output, i) => (
                <div className="rule-column-row output" key={i}>
                  <input aria-label="输出 key" placeholder="key" value={output.key} onChange={(e) => updateOutput(i, { key: e.target.value })} />
                  <input aria-label="输出标签" placeholder="label" value={output.label ?? ""} onChange={(e) => updateOutput(i, { label: e.target.value })} />
                  <select value={output.type} onChange={(e) => updateOutput(i, { type: e.target.value })}>{TYPES.map((t) => <option key={t}>{t}</option>)}</select>
                  <button className="btn tiny" type="button" onClick={() => removeOutput(i)}>删除</button>
                </div>
              ))}
            </div>
          </div>
          <div className="panel">
            <SectionTitle eyebrow="DECISION TABLE" title="决策表" onAdd={addRow} addLabel="+ 规则行" />
            <div className="rule-rows">
              {doc.spec.rows.map((row, rowIndex) => (
                <article className="rule-row" key={rowIndex}>
                  <header>
                    <input value={row.id} onChange={(e) => edit((next) => { next.spec.rows[rowIndex].id = e.target.value; })} />
                    <button className="btn tiny" type="button" onClick={() => removeRow(rowIndex)}>删除行</button>
                  </header>
                  <div className="rule-conditions">
                    {row.conditions.map((condition, index) => (
                      <div className="condition-row" key={index}>
                        <select value={condition.input} onChange={(e) => updateCondition(rowIndex, index, { input: e.target.value })}>{doc.spec.inputs.map((input) => <option key={input.key} value={input.key}>{input.key}</option>)}</select>
                        <select value={condition.op} onChange={(e) => updateCondition(rowIndex, index, { op: e.target.value, value: e.target.value === "isNull" || e.target.value === "notNull" ? undefined : condition.value })}>{OPS.map((op) => <option key={op}>{op}</option>)}</select>
                        <input placeholder="value（in 用逗号分隔）" disabled={condition.op === "isNull" || condition.op === "notNull"} value={conditionText(condition.value)} onChange={(e) => setConditionValue(rowIndex, index, e.target.value)} />
                        <button className="btn tiny" type="button" onClick={() => removeCondition(rowIndex, index)}>×</button>
                      </div>
                    ))}
                    <button className="btn tiny" type="button" onClick={() => addCondition(rowIndex)}>+ 条件</button>
                  </div>
                  <div className="rule-outcomes">
                    {doc.spec.outputs.map((output) => (
                      <label key={output.key}><span>{output.key}{output.type === "boolean" ? " (boolean)" : ` (${output.type})`}</span>
                        {output.type === "boolean" ? (
                          <input type="checkbox" checked={row.outcomes[output.key] === true} onChange={(e) => setOutcome(rowIndex, output.key, e.target.checked ? "true" : "false", output.type)} />
                        ) : (
                          <input value={row.outcomes[output.key] === undefined ? "" : String(row.outcomes[output.key])} onChange={(e) => setOutcome(rowIndex, output.key, e.target.value, output.type)} />
                        )}
                      </label>
                    ))}
                  </div>
                </article>
              ))}
            </div>
          </div>
        </div>
        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">LIVE VALIDATION</p><h2>即时提示</h2>
            {findings.length === 0 ? <p className="form-success">规则设计校验通过。</p> : findings.map((finding) => (
              <div className="finding" key={`${finding.code}-${finding.path}`}>
                <strong>{finding.gate} · {finding.code} · {finding.severity}</strong><span>{finding.message}</span><code>{finding.path}</code>
              </div>
            ))}
            <p className="fineprint">检查输入/输出列重复、空条件、类型不匹配、矛盾上下界和无条件重复行。</p>
          </div>
          <div className="panel">
            <p className="eyebrow">SAMPLE EXECUTION</p><h2>样例执行</h2>
            <div className="sample-inputs">
              {doc.spec.inputs.map((input) => (
                <label key={input.key}><span>{input.label || input.key} ({input.type})</span>
                  <input value={sample[input.key] ?? ""} onChange={(e) => setSample((p) => ({ ...p, [input.key]: e.target.value }))} placeholder={input.type === "boolean" ? "true / false" : input.type === "number" ? "数字" : "样例值"} /></label>
              ))}
            </div>
            <button className="btn secondary" type="button" onClick={runSample}>运行样例</button>
            {evaluation && (
              <div className="trial-result">
                <p><strong>hitPolicy</strong> {evaluation.hitPolicy} · conflict {String(evaluation.conflict)}</p>
                <p><strong>命中行</strong>{evaluation.matchedRowIds.length ? evaluation.matchedRowIds.map((id) => <code key={id}>{id}</code>) : <span>无命中</span>}</p>
                {evaluation.outcomes.map((outcome, i) => <pre key={i}>{JSON.stringify(outcome, null, 2)}</pre>)}
              </div>
            )}
            <p className="fineprint">样例在当前编辑内容上运行，不落地工件。</p>
          </div>
        </aside>
      </div>
    </div>
  );
}

function SectionTitle({ eyebrow, title, onAdd, addLabel }: { eyebrow: string; title: string; onAdd: () => void; addLabel: string }) {
  return <div className="section-head"><div><p className="eyebrow">{eyebrow}</p><h2>{title}</h2></div><button className="btn secondary" type="button" onClick={onAdd}>{addLabel}</button></div>;
}
