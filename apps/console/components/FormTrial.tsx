"use client";

import { useState } from "react";
import type { FormEvaluationResult, FormFieldSpec, FormSpec } from "@/lib/types";

function initialValues(spec: FormSpec): Record<string, string> {
  return Object.fromEntries(spec.fields.map((field) => [field.key, ""]));
}

function exampleValues(spec: FormSpec): Record<string, string> {
  const next: Record<string, string> = {};
  for (const field of spec.fields) {
    if (field.type === "select") next[field.key] = field.options?.[0]?.value ?? "";
    else if (field.type === "currency") next[field.key] = "48000.00";
    else if (field.type === "number") next[field.key] = "1";
    else if (field.type === "date") next[field.key] = "2026-12-20";
    else next[field.key] = "示例";
  }
  return next;
}

function coerce(field: FormFieldSpec, raw: string): unknown {
  if (raw === "") return null;
  if (field.type === "number") {
    const parsed = Number(raw);
    return Number.isFinite(parsed) ? parsed : raw;
  }
  if (field.multiple) return raw.split(",").map((value) => value.trim()).filter(Boolean);
  return raw;
}

export function FormTrial({ artifactId, spec }: { artifactId: string; spec: FormSpec }) {
  const [values, setValues] = useState<Record<string, string>>(() => initialValues(spec));
  const [result, setResult] = useState<FormEvaluationResult | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function evaluate(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const payload = Object.fromEntries(
        spec.fields.map((field) => [field.key, coerce(field, values[field.key] ?? "")]),
      );
      const response = await fetch(`/api/lowcode/forms/${artifactId}/evaluate`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          values: payload,
          processVariables: {},
          actor: { id: "user.demo.purchase", roleIds: ["role.purchase_specialist"] },
        }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `评估失败（HTTP ${response.status}）`);
      }
      setResult((await response.json()) as FormEvaluationResult);
    } catch (e) {
      setError(e instanceof Error ? e.message : "评估失败");
      setResult(null);
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="trial-form" onSubmit={evaluate}>
      <div className="trial-tools">
        <span className="muted">{spec.fields.length} 个字段 · {spec.dataEntity}</span>
        <button className="btn tiny" type="button" onClick={() => setValues(exampleValues(spec))}>
          填入示例
        </button>
      </div>
      <div className="trial-fields">
        {spec.fields.map((field) => {
          const state = result?.fields.find((item) => item.fieldId === field.id);
          return (
            <label className={`trial-field ${state && !state.visible ? "field-hidden" : ""}`} key={field.id}>
              <span>
                {field.label}
                {field.required && <i className="required-dot">*</i>}
                {state && !state.visible && <em>当前隐藏</em>}
                {state?.readOnly && <em>只读</em>}
              </span>
              {field.type === "select" && field.options && !field.multiple ? (
                <select value={values[field.key]} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })}>
                  <option value="">请选择</option>
                  {field.options.map((option) => (
                    <option key={option.value} value={option.value} disabled={option.disabled}>
                      {option.label}
                    </option>
                  ))}
                </select>
              ) : field.type === "textarea" ? (
                <textarea rows={3} value={values[field.key]}
                          placeholder={field.placeholder ?? ""}
                          onChange={(e) => setValues({ ...values, [field.key]: e.target.value })} />
              ) : (
                <input value={values[field.key]} placeholder={field.placeholder ?? field.helpText ?? ""}
                       inputMode={field.type === "currency" || field.type === "number" ? "decimal" : undefined}
                       onChange={(e) => setValues({ ...values, [field.key]: e.target.value })} />
              )}
              {state?.errors.map((code) => <small className="field-error" key={code}>{code}</small>)}
            </label>
          );
        })}
      </div>
      {error && <p className="form-error">{error}</p>}
      <div className="trial-footer">
        <button className="btn primary" type="submit" disabled={busy}>
          {busy ? "评估中…" : "运行表单评估"}
        </button>
        {result && (
          <span className={`status ${result.valid ? "status-passed" : "status-blocked"}`}>
            {result.valid ? "valid · 通过" : "invalid · 未通过"}
          </span>
        )}
      </div>
    </form>
  );
}
