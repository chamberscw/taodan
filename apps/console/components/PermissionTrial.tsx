"use client";

import { useState } from "react";
import type { PermissionEvaluationResult, PermissionSpec } from "@/lib/types";

export function PermissionTrial({ artifactId, spec }: { artifactId: string; spec: PermissionSpec }) {
  const firstRole = spec.roles?.[0]?.id ?? "";
  const firstGrant = spec.grants?.[0];
  const [roleId, setRoleId] = useState(firstRole);
  const [action, setAction] = useState(firstGrant?.actions?.[0] ?? "read");
  const [actorId, setActorId] = useState("user.demo.purchase");
  const [recordText, setRecordText] = useState('{"submitter":"user.demo.purchase"}');
  const [result, setResult] = useState<PermissionEvaluationResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function evaluate(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      let record: Record<string, unknown>;
      try {
        record = JSON.parse(recordText) as Record<string, unknown>;
      } catch {
        throw new Error("record 必须是合法 JSON 对象");
      }
      const response = await fetch(`/api/lowcode/permissions/${artifactId}/check`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          roleIds: [roleId],
          action,
          resourceKind: firstGrant?.resource.kind ?? "entity",
          resourceId: firstGrant?.resource.id ?? "",
          actorId,
          departmentId: "dept.demo",
          record,
        }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `权限评估失败（HTTP ${response.status}）`);
      }
      setResult((await response.json()) as PermissionEvaluationResult);
    } catch (e) {
      setError(e instanceof Error ? e.message : "权限评估失败");
      setResult(null);
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="trial-form" onSubmit={evaluate}>
      <div className="trial-fields compact">
        <label className="trial-field">
          <span>角色</span>
          <select value={roleId} onChange={(e) => setRoleId(e.target.value)}>
            {(spec.roles ?? []).map((role) => <option key={role.id} value={role.id}>{role.name}</option>)}
          </select>
        </label>
        <label className="trial-field">
          <span>动作</span>
          <select value={action} onChange={(e) => setAction(e.target.value)}>
            {(firstGrant?.actions ?? ["read"]).map((a) => <option key={a} value={a}>{a}</option>)}
          </select>
        </label>
        <label className="trial-field">
          <span>actor.id</span>
          <input value={actorId} onChange={(e) => setActorId(e.target.value)} />
        </label>
      </div>
      <label className="trial-field">
        <span>record（用于 rowFilter）</span>
        <textarea rows={2} value={recordText} onChange={(e) => setRecordText(e.target.value)} />
      </label>
      {error && <p className="form-error">{error}</p>}
      <div className="trial-footer">
        <button className="btn primary" type="submit" disabled={busy}>
          {busy ? "评估中…" : "检查权限"}
        </button>
        {result && (
          <span className={`status ${result.allowed ? "status-passed" : "status-blocked"}`}>
            {result.allowed ? "allowed" : "denied"}
          </span>
        )}
      </div>
      {result && (
        <div className="trial-output">
          <p>matched grants · <code>{result.matchedGrantIds.join(", ") || "（无）"}</code></p>
          <pre>{JSON.stringify({ fieldAccess: result.fieldAccess, fieldMask: result.fieldMask }, null, 2)}</pre>
        </div>
      )}
    </form>
  );
}
