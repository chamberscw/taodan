"use client";

import { useState } from "react";
import { normalizeFormValues } from "@/lib/form-values";

export type RuntimeField = {
  id: string;
  key: string;
  label: string;
  type: string;
  required: boolean;
  readOnly: boolean;
  visible?: boolean;
  options?: { value: string; label?: string; disabled?: boolean }[];
  errors?: string[];
};

export function TaskActionPanel({
  taskId, projectId, instanceId, allowed, fields, initialValues, canWithdraw,
}: {
  taskId: string; projectId: string; instanceId: string; allowed: string[];
  fields: RuntimeField[]; initialValues: Record<string, string>; canWithdraw: boolean;
}) {
  const [values, setValues] = useState<Record<string, string>>(initialValues);
  const [comment, setComment] = useState("");
  const [toUserId, setToUserId] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const enabled = allowed.length > 0;

  async function post(path: string, body: unknown, key: string) {
    setBusy(key); setError(null);
    try {
      const response = await fetch(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
      const data = await response.json().catch(() => ({}));
      if (!response.ok) { setError(data.detail ?? data.code ?? `请求失败（${response.status}）`); setBusy(null); return; }
      window.location.assign(`/projects/${projectId}/tasks`);
    } catch { setError("请求失败，console 或 control API 暂不可达"); setBusy(null); }
  }

  function act(action: "approve" | "reject") {
    post(`/api/tasks/${taskId}/actions`, { action, comment, data: normalizeFormValues(fields, values) }, action);
  }
  function transfer() { if (!toUserId.trim()) { setError("请填写转交目标的 userId"); return; } post(`/api/tasks/${taskId}/actions`, { action: "transfer", comment, toUserId: toUserId.trim() }, "transfer"); }
  function withdraw() { post(`/api/instances/${instanceId}/withdraw`, { reason: comment }, "withdraw"); }

  return (
    <div className="task-panel">
      {error && <div className="notice warn" role="alert">{error}</div>}
      <div className="task-form-grid">
        {fields.filter((f) => f.visible !== false).map((field) => (
          <label key={field.key} className={field.type === "textarea" ? "task-field wide" : "task-field"}>
            <span>{field.label}{field.required ? " *" : ""}</span>
            {field.type === "select" ? (
              <select disabled={!enabled || field.readOnly} value={values[field.key] ?? ""} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })}>
                <option value="">请选择</option>
                {field.options?.map((o) => <option key={o.value} value={o.value} disabled={o.disabled}>{o.label ?? o.value}</option>)}
              </select>
            ) : field.type === "textarea" ? (
              <textarea rows={3} disabled={!enabled || field.readOnly} value={values[field.key] ?? ""} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })} />
            ) : (
              <input type={field.type === "number" || field.type === "currency" ? "number" : field.type === "date" ? "date" : "text"}
                step={field.type === "currency" ? "0.01" : undefined} disabled={!enabled || field.readOnly}
                value={values[field.key] ?? ""} onChange={(e) => setValues({ ...values, [field.key]: e.target.value })} />
            )}
            {field.errors?.length ? <small className="task-error">{field.errors.join(" · ")}</small> : null}
          </label>
        ))}
      </div>
      {!enabled && <p className="muted">当前任务已关闭，表单仅可查看。</p>}
      {enabled && (
        <>
          <label className="task-field wide"><span>处理意见</span><textarea rows={2} value={comment} onChange={(e) => setComment(e.target.value)} placeholder="可选" /></label>
          <div className="task-actions">
            <button className="btn primary" type="button" disabled={busy !== null} onClick={() => act("approve")}>{busy === "approve" ? "提交中…" : "同意"}</button>
            <button className="btn secondary" type="button" disabled={busy !== null} onClick={() => act("reject")}>{busy === "reject" ? "提交中…" : "驳回并终止"}</button>
          </div>
          {allowed.includes("transfer") && (
            <div className="task-transfer">
              <label className="task-field"><span>转交给（userId）</span><input value={toUserId} onChange={(e) => setToUserId(e.target.value)} placeholder="019b0000-…" /></label>
              <button className="btn secondary" type="button" disabled={busy !== null} onClick={transfer}>{busy === "transfer" ? "转交中…" : "转交"}</button>
            </div>
          )}
        </>
      )}
      {canWithdraw && (
        <div className="task-withdraw">
          <button className="btn secondary" type="button" disabled={busy !== null} onClick={withdraw}>{busy === "withdraw" ? "撤回中…" : "发起人撤回流程"}</button>
        </div>
      )}
    </div>
  );
}
