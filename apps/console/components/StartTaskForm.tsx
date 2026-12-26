"use client";

import { useState, type FormEvent } from "react";
import { normalizeFormValues } from "@/lib/form-values";

export type StartFormField = {
  id: string;
  key: string;
  label: string;
  type: string;
  required?: boolean;
  options?: { value: string; label?: string; disabled?: boolean }[];
};

export function StartTaskForm({
  projectId,
  processKey,
  fields,
  definitionSource = "accepted",
}: {
  projectId: string;
  processKey: string;
  fields: StartFormField[];
  definitionSource?: "accepted" | "release";
}) {
  const [values, setValues] = useState<Record<string, string>>({});
  const [fieldErrors, setFieldErrors] = useState<Record<string, string[]>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    setFieldErrors({});
    try {
      const response = await fetch(`/api/projects/${projectId}/instances`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ processKey, data: normalizeFormValues(fields, values), definitionSource }),
      });
      const data = await response.json().catch(() => ({}));
      if (!response.ok) {
        if (response.status === 422 && data.code === "FORM_VALIDATION_FAILED") {
          const states: { fieldKey: string; errors?: string[] }[] = data.details?.form?.fields ?? [];
          const next: Record<string, string[]> = {};
          for (const state of states) if (state.errors?.length) next[state.fieldKey] = state.errors;
          setFieldErrors(next);
          setError("请先修正表单中标出的字段。");
        } else {
          setError(data.detail ?? data.code ?? `请求失败（${response.status}）`);
        }
        setBusy(false);
        return;
      }
      window.location.assign(`/projects/${projectId}/tasks?started=1`);
    } catch {
      setError("请求失败，console 或 control API 暂不可达");
      setBusy(false);
    }
  }

  return (
    <form className="task-panel" onSubmit={submit}>
      {error && <div className="notice warn" role="alert">{error}</div>}
      {fields.length === 0 ? (
        <p className="muted">该流程没有绑定发起表单，提交后将直接创建任务并分配首位处理人。</p>
      ) : (
        <div className="task-form-grid">
          {fields.map((field) => (
            <label key={field.key} className={field.type === "textarea" ? "task-field wide" : "task-field"}>
              <span>{field.label}{field.required ? " *" : ""}</span>
              {field.type === "select" ? (
                <select value={values[field.key] ?? ""} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })}>
                  <option value="">请选择</option>
                  {field.options?.map((option) => (
                    <option key={option.value} value={option.value} disabled={option.disabled}>{option.label ?? option.value}</option>
                  ))}
                </select>
              ) : field.type === "textarea" ? (
                <textarea rows={3} value={values[field.key] ?? ""} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })} />
              ) : (
                <input
                  type={field.type === "number" || field.type === "currency" ? "number" : field.type === "date" ? "date" : "text"}
                  step={field.type === "currency" ? "0.01" : undefined}
                  value={values[field.key] ?? ""}
                  onChange={(e) => setValues({ ...values, [field.key]: e.target.value })}
                />
              )}
              {fieldErrors[field.key]?.length ? <small className="task-error">{fieldErrors[field.key].join(" · ")}</small> : null}
            </label>
          ))}
        </div>
      )}
      <div className="task-actions">
        <button className="btn primary" type="submit" disabled={busy}>{busy ? "提交中…" : "发起任务"}</button>
      </div>
    </form>
  );
}
