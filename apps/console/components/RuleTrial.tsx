"use client";

import { useState } from "react";
import { ruleExampleValues } from "@/lib/rule-examples";
import type { RuleEvaluationResult, RuleSpec } from "@/lib/types";

const OP_LABELS: Record<string, string> = {
  eq: "=", ne: "≠", gt: ">", gte: "≥", lt: "<", lte: "≤",
  in: "属于", isNull: "为空", notNull: "不为空",
};

function startingInputs(spec: RuleSpec): Record<string, string> {
  const next: Record<string, string> = {};
  for (const input of spec.inputs ?? []) {
    if (input.type === "currency") next[input.key] = "50000.00";
    else if (input.type === "number") next[input.key] = "1";
    else if (input.type === "boolean") next[input.key] = "false";
    else next[input.key] = "";
  }
  return next;
}

export function RuleTrial({ artifactId, spec }: { artifactId: string; spec: RuleSpec }) {
  const [inputs, setInputs] = useState<Record<string, string>>(() => startingInputs(spec));
  const [result, setResult] = useState<RuleEvaluationResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  function inputLabel(key: string) {
    return (spec.inputs ?? []).find((input) => input.key === key)?.label ?? key;
  }
  function conditionText(row: { conditions?: Array<{ input: string; op: string; value: unknown }> }) {
    if (!row.conditions || row.conditions.length === 0) return "（无条件 · 匹配任意输入）";
    return row.conditions.map((c) => {
      if (c.op === "isNull" || c.op === "notNull") return `${inputLabel(c.input)} ${OP_LABELS[c.op] ?? c.op}`;
      const val = Array.isArray(c.value) ? c.value.join(", ") : String(c.value ?? "");
      return `${inputLabel(c.input)} ${OP_LABELS[c.op] ?? c.op} ${val}`;
    }).join(" 且 ");
  }
  function formatValue(value: unknown) {
    if (value === true) return "是";
    if (value === false) return "否";
    return String(value ?? "—");
  }

  async function evaluate(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const payload: Record<string, unknown> = {};
      for (const input of spec.inputs ?? []) {
        const raw = (inputs[input.key] ?? "").trim();
        if (raw === "") continue;
        if (input.type === "number" || input.type === "currency") {
          const num = Number(raw);
          if (!Number.isFinite(num)) throw new Error(`「${input.label ?? input.key}」请输入有效数字`);
          payload[input.key] = num;
        } else if (input.type === "boolean") {
          payload[input.key] = raw === "true";
        } else {
          payload[input.key] = raw;
        }
      }
      const response = await fetch(`/api/lowcode/rules/${artifactId}/evaluate`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ inputs: payload }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `规则评估失败（HTTP ${response.status}）`);
      }
      setResult((await response.json()) as RuleEvaluationResult);
    } catch (e) {
      setError(e instanceof Error ? e.message : "规则评估失败");
      setResult(null);
    } finally {
      setBusy(false);
    }
  }

  const matchedOutcomes = result && result.outcomes.length > 0 ? result.outcomes : null;

  return (
    <form className="trial-form" onSubmit={evaluate}>
      <div className="trial-tools">
        <span className="muted">hitPolicy · {spec.hitPolicy} · {spec.rows?.length ?? 0} 行</span>
        <button className="btn tiny" type="button" onClick={() => setInputs(ruleExampleValues(spec))}>
          填入示例
        </button>
      </div>

      {spec.rows && spec.rows.length > 0 && (
        <div className="view-table-wrap" style={{ marginBottom: 14 }}>
          <table className="view-table">
            <thead>
              <tr><th>规则行</th><th>条件</th><th>输出结果</th></tr>
            </thead>
            <tbody>
              {spec.rows.map((row) => (
                <tr key={row.id} className={result?.matchedRowIds.includes(row.id) ? "rule-row-hit" : undefined}>
                  <td><code>{row.id}</code></td>
                  <td>{conditionText(row)}</td>
                  <td>
                    {(spec.outputs ?? []).map((output) => (
                      <span key={output.key}>{output.label ?? output.key} = {formatValue(row.outcomes?.[output.key])} </span>
                    ))}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      <div className="trial-fields compact">
        {(spec.inputs ?? []).map((input) => (
          <label className="trial-field" key={input.key}>
            <span>{input.label ?? input.key}</span>
            {input.type === "boolean" ? (
              <select value={inputs[input.key] ?? "false"} onChange={(e) => setInputs({ ...inputs, [input.key]: e.target.value })}>
                <option value="true">是（true）</option>
                <option value="false">否（false）</option>
              </select>
            ) : (
              <input
                type={input.type === "number" || input.type === "currency" ? "number" : input.type === "date" ? "date" : "text"}
                step={input.type === "currency" ? "0.01" : undefined}
                placeholder={input.type === "number" || input.type === "currency" ? "请输入数值" : `输入${input.label ?? input.key}`}
                value={inputs[input.key] ?? ""}
                onChange={(e) => setInputs({ ...inputs, [input.key]: e.target.value })}
              />
            )}
          </label>
        ))}
      </div>
      {error && <p className="form-error">{error}</p>}
      <div className="trial-footer">
        <button className="btn primary" type="submit" disabled={busy}>
          {busy ? "评估中…" : "运行规则"}
        </button>
      </div>
      {result && (
        <div className="trial-output">
          <p>
            命中规则行 <code>{result.matchedRowIds.join(", ") || "（无）"}</code>
            {result.conflict && <strong className="field-error"> · unique 命中冲突（多条规则同时满足）</strong>}
          </p>
          {matchedOutcomes ? matchedOutcomes.map((outcome, index) => (
            <div key={index} className="trial-outcome-line">
              {(spec.outputs ?? []).map((output) => (
                <span key={output.key} className="pill subtle" style={{ marginRight: 8 }}>
                  {output.label ?? output.key}：{formatValue(outcome[output.key])}
                </span>
              ))}
            </div>
          )) : <p className="muted">没有命中任何规则行，未产生输出。</p>}
          <pre>{JSON.stringify(result.outcomes, null, 2)}</pre>
        </div>
      )}
    </form>
  );
}
