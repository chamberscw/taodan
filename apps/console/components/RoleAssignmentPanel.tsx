"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { fmtDate } from "@/lib/format";
import type { DemoIdentity, EffectiveAccess, RoleAssignment, RoleDefinition } from "@/lib/types";

async function problem(response: Response, fallback: string): Promise<string> {
  const body = (await response.json().catch(() => null)) as { detail?: string } | null;
  return body?.detail ?? `${fallback}（HTTP ${response.status}）`;
}

export function RoleAssignmentPanel({ projectId, roles, tenantAssignments, projectAssignments, identities, me }: {
  projectId: string;
  roles: RoleDefinition[];
  tenantAssignments: RoleAssignment[];
  projectAssignments: RoleAssignment[];
  identities: DemoIdentity[];
  me: EffectiveAccess | null;
}) {
  const router = useRouter();
  const [scope, setScope] = useState<"project" | "tenant">("project");
  const [userId, setUserId] = useState(
    identities.some((identity) => identity.userId === "019b0000-0000-7000-8000-000000000003")
      ? "019b0000-0000-7000-8000-000000000003"
      : identities[0]?.userId ?? "");
  const [roleCode, setRoleCode] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const myActions = me?.actions ?? [];
  const tenantAdmin = myActions.includes("role.assign");
  const projectManager = tenantAdmin || myActions.includes("project.member.manage");
  const scopeToken = scope === "tenant" ? "TENANT" : "PROJECT";
  const scopeRoles = roles.filter((role) => role.assignableScopes.includes(scopeToken));
  const canGrant = (role: RoleDefinition) =>
    scope === "tenant" ? tenantAdmin : tenantAdmin || role.actions.every((action) => myActions.includes(action));
  const assignable = scopeRoles.filter(canGrant);
  const chosen = assignable.some((role) => role.code === roleCode) ? roleCode : assignable[0]?.code ?? "";

  const releaseApprovers = projectAssignments.filter((item) => item.roleCode === "release_approver");
  const demoApprover = identities.find((identity) => identity.roles.includes("release_approver"));

  async function grant(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!chosen || !userId.trim()) return;
    await submitGrant(userId.trim(), chosen, "grant");
  }

  async function submitGrant(targetUserId: string, targetRole: string, busyKey: string) {
    setBusy(busyKey);
    setError(null);
    setMessage(null);
    try {
      const response = await fetch("/api/access/assignments", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ userId: targetUserId, roleCode: targetRole, projectId: scope === "tenant" ? null : projectId }),
      });
      if (!response.ok) throw new Error(await problem(response, "授权失败"));
      setMessage(`已授予 …${targetUserId.slice(-4)} · ${targetRole}（${scope === "tenant" ? "租户级" : "项目级"}）。`);
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "授权失败");
    } finally {
      setBusy(null);
    }
  }

  async function revoke(assignment: RoleAssignment) {
    setBusy(`revoke-${assignment.userId}-${assignment.roleCode}`);
    setError(null);
    setMessage(null);
    try {
      const query = new URLSearchParams({ userId: assignment.userId, roleCode: assignment.roleCode });
      if (assignment.projectId) query.set("projectId", assignment.projectId);
      const response = await fetch(`/api/access/assignments?${query}`, { method: "DELETE" });
      if (!response.ok) throw new Error(await problem(response, "撤销失败"));
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "撤销失败");
    } finally {
      setBusy(null);
    }
  }

  return (
    <div>
      {releaseApprovers.length === 0 && (
        <div className="notice warn">
          <strong>当前项目还没有发布审批人（release_approver）。</strong>
          发布前检查的 <code>RELEASE_APPROVER_PRESENT</code> 会阻塞；该角色只能由平台管理员（持有 <code>role.assign</code>）授予。
          {demoApprover && (
            <>
              {" "}
              {tenantAdmin ? (
                <button className="btn tiny" type="button" disabled={busy !== null}
                        onClick={() => submitGrant(demoApprover.userId, "release_approver", "quick-approver")}>
                  {busy === "quick-approver" ? "分配中…" : `分配发布审批人（…${demoApprover.userId.slice(-4)}）`}
                </button>
              ) : (
                <span>请切换为平台管理员身份后分配（例如 …{demoApprover.userId.slice(-4)}）。</span>
              )}
            </>
          )}
        </div>
      )}

      {!projectManager ? (
        <div className="notice warn">
          当前身份没有 <code>role.assign</code> 或 <code>project.member.manage</code>，不能授权。
          请切换为平台管理员或该项目的应用所有者后再分配。
        </div>
      ) : (
        <form className="trial-form" onSubmit={grant}>
          <div className="trial-fields compact">
            <label className="trial-field">
              <span>作用域</span>
              <select value={scope} onChange={(e) => {
                const next = e.target.value as "project" | "tenant";
                setScope(next);
                setRoleCode("");
              }}>
                <option value="project">项目级（仅当前项目）</option>
                <option value="tenant">租户级（全租户）</option>
              </select>
            </label>
            <label className="trial-field">
              <span>用户 ID</span>
              {identities.length > 0 ? (
                <select value={userId} onChange={(e) => setUserId(e.target.value)}>
                  {identities.map((identity) => (
                    <option key={identity.userId} value={identity.userId}>
                      …{identity.userId.slice(-4)} · {identity.roles.join(", ")}
                    </option>
                  ))}
                </select>
              ) : (
                <input value={userId} onChange={(e) => setUserId(e.target.value)}
                       placeholder="用户 UUID" />
              )}
            </label>
            <label className="trial-field">
              <span>平台角色</span>
              <select value={chosen} onChange={(e) => setRoleCode(e.target.value)}>
                {scopeRoles.map((role) => {
                  const allowed = canGrant(role);
                  return (
                    <option key={role.code} value={role.code} disabled={!allowed}>
                      {role.label}（{role.code}）{allowed ? "" : " · 需平台管理员"}
                    </option>
                  );
                })}
              </select>
            </label>
          </div>
          {scope === "project" && !tenantAdmin && (
            <p className="fineprint">
              应用所有者只能授予动作不超过自身的项目角色；<code>release_approver</code> 含 <code>release.approve</code>，
              需由平台管理员分配。
            </p>
          )}
          {error && <p className="form-error">{error}</p>}
          {message && <p className="form-success">{message}</p>}
          <div className="trial-footer">
            <button className="btn primary" type="submit" disabled={busy !== null || !chosen || !userId.trim()}>
              {busy === "grant" ? "处理中…" : "授予角色"}
            </button>
            <span className="fineprint">平台角色与 AppSpec 应用角色严格分离；默认拒绝。</span>
          </div>
        </form>
      )}

      <div className="assignments-grid">
        <AssignmentList title="租户级分配" items={tenantAssignments} busy={busy} onRevoke={revoke} />
        <AssignmentList title="当前项目分配" items={projectAssignments} busy={busy} onRevoke={revoke} />
      </div>
    </div>
  );
}

function AssignmentList({ title, items, busy, onRevoke }: {
  title: string;
  items: RoleAssignment[];
  busy: string | null;
  onRevoke: (assignment: RoleAssignment) => void;
}) {
  return (
    <div className="assignment-box">
      <h3>{title} <small>{items.length}</small></h3>
      {items.length === 0 ? <p className="fineprint">暂无分配。</p> : (
        <ul>
          {items.map((item) => (
            <li key={`${item.userId}-${item.roleCode}`}>
              <div>
                <strong>{item.roleLabel}</strong>
                <code>{item.roleCode}</code>
              </div>
              <span className="assignment-user">{item.userId}</span>
              <div className="assignment-meta">
                <time>{fmtDate(item.grantedAt)}</time>
                <button className="btn tiny" type="button"
                        disabled={busy !== null}
                        onClick={() => onRevoke(item)}>撤销</button>
              </div>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
