import Link from "next/link";
import { notFound } from "next/navigation";
import { RoleAssignmentPanel } from "@/components/RoleAssignmentPanel";
import { readJson, readPublicJson } from "@/lib/server-api";
import type {
  DemoIdentity,
  EffectiveAccess,
  Project,
  RoleAssignment,
  RoleDefinition,
} from "@/lib/types";

export const dynamic = "force-dynamic";

const SCOPE_LABEL: Record<string, string> = { TENANT: "租户级", PROJECT: "项目级" };

export default async function AccessPage({ params }: { params: Promise<{ projectId: string }> }) {
  const { projectId } = await params;
  const [projectResult, catalogResult, meResult, tenantResult, projectResultAssignments, identitiesResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<RoleDefinition[]>("/v1/access/catalog"),
    readJson<EffectiveAccess>(`/v1/access/me?projectId=${projectId}`),
    readJson<RoleAssignment[]>("/v1/access/assignments"),
    readJson<RoleAssignment[]>(`/v1/access/assignments?projectId=${projectId}`),
    readPublicJson<DemoIdentity[]>("/v1/auth/demo-identities"),
  ]);
  if (!projectResult.data) notFound();

  const roles = catalogResult.data ?? [];
  const me = meResult.data;
  const identities = identitiesResult.data ?? [];
  const tenantAssignments = tenantResult.data ?? [];
  const projectAssignments = projectResultAssignments.data ?? [];
  const denied = [meResult.error, tenantResult.error, projectResultAssignments.error]
    .filter((value): value is string => Boolean(value));

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <span>平台角色与权限</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">ACCESS CONTROL · FR-07-01</p>
          <h1>谁能做什么，由服务端决定。</h1>
          <p className="lede">
            租户级平台角色决定可以管理哪些平台能力，项目级角色只在该项目内生效。
            默认拒绝；平台角色和 AppSpec 生成的应用角色绝不混用。
          </p>
        </div>
      </section>

      {denied.length > 0 && (
        <div className="notice warn">
          权限接口返回 {denied.join(" / ")}。请确认已加载 demo seed，当前演示用户拥有 <code>role.assign</code>。
        </div>
      )}

      <div className="kind-strip">
        <div className="kind-count"><strong>{roles.length}</strong><span>平台角色</span></div>
        <div className="kind-count"><strong>{me?.actions.length ?? 0}</strong><span>当前有效动作</span></div>
        <div className="kind-count"><strong>{tenantAssignments.length}</strong><span>租户级分配</span></div>
        <div className="kind-count"><strong>{projectAssignments.length}</strong><span>项目级分配</span></div>
        <div className="kind-count"><strong>{platformActionCount(roles)}</strong><span>去重动作数</span></div>
        <div className="kind-count"><strong>{me?.roles.length ?? 0}</strong><span>当前角色数</span></div>
      </div>

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ROLE ASSIGNMENTS</p>
                <h2>角色分配</h2>
              </div>
            </div>
            <RoleAssignmentPanel projectId={projectId} roles={roles}
                                 tenantAssignments={tenantAssignments}
                                 projectAssignments={projectAssignments}
                                 identities={identities} me={me ?? null} />
            <p className="fineprint">
              仅有 <code>role.assign</code> 的租户管理员可以跨作用域授权。项目所有者只能授予自己拥有的动作，
              不能把自己的权限升级为发布审批、平台配置或 R3 复核权；<code>release_approver</code> 需要平台管理员分配。
            </p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ROLE CATALOG</p>
                <h2>平台角色目录</h2>
              </div>
              <span className="muted">LMA-PRD-002 §2.3</span>
            </div>
            <div className="role-grid">
              {roles.map((role) => (
                <article className="role-card" key={role.code}>
                  <header>
                    <h3>{role.label}</h3>
                    <code>{role.code}</code>
                  </header>
                  <p>{role.description}</p>
                  <div className="role-tags">
                    {role.assignableScopes.map((scope) => (
                      <span className="pill subtle" key={scope}>{SCOPE_LABEL[scope] ?? scope}</span>
                    ))}
                  </div>
                  <details>
                    <summary>{role.actions.length} 个动作</summary>
                    <div className="role-actions">
                      {role.actions.map((action) => <code key={action}>{action}</code>)}
                    </div>
                  </details>
                </article>
              ))}
            </div>
          </div>
        </div>

        <aside className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">CURRENT SESSION</p>
                <h2>当前有效权限</h2>
              </div>
            </div>
            {me ? (
              <>
                <p className="fineprint">actor <code>{me.userId}</code></p>
                <div className="role-tags">
                  {me.roles.length === 0
                    ? <span className="pill">无平台角色</span>
                    : me.roles.map((role) => <span className="pill" key={role}>{role}</span>)}
                </div>
                <div className="role-actions current-actions">
                  {me.actions.map((action) => <code key={action}>{action}</code>)}
                </div>
              </>
            ) : (
              <div className="empty">当前会话的有效权限不可读。</div>
            )}
            <p className="fineprint">
              平台管理员不会默认获得项目工件编辑或生产发布审批权；必须另行授予项目级角色。
              <code>release.approve</code> 还要求申请人 ≠ 审批人。
            </p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">DESIGN NOTES</p>
                <h2>边界</h2>
              </div>
            </div>
            <ul className="security-notes">
              <li>默认拒绝：没有有效分配就没有动作。</li>
              <li>租户级分配作用于整个租户；项目级分配只在该项目内生效。</li>
              <li>应用角色 <code>role.purchase_specialist</code> 等永远不会授权平台动作。</li>
              <li>越权由服务端返回 403 <code>POLICY_DENIED</code>，不检查客户端隐藏按钮。</li>
            </ul>
            <p className="fineprint">
              这是平台治理切片：OIDC 身份与全局拦截器尚未接入；当前 <code>WorkspaceContext</code> 使用配置的
              demo tenant / actor。
            </p>
          </div>
        </aside>
      </section>
    </>
  );
}

function platformActionCount(roles: RoleDefinition[]): number {
  return new Set(roles.flatMap((role) => role.actions)).size;
}
