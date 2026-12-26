import Link from "next/link";
import { notFound } from "next/navigation";
import { DeleteProjectButton } from "@/components/DeleteProjectButton";
import { NewChangeSetForm } from "@/components/NewChangeSetForm";
import { NewRequirementForm } from "@/components/NewRequirementForm";
import { fmtDate, shortHash, truncate } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { ArtifactSummary, ChangeSetDetail, EffectiveAccess, Page, Project, Requirement } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function ProjectPage({ params }: { params: Promise<{ projectId: string }> }) {
  const { projectId } = await params;
  const [projectResult, requirementResult, artifactResult, changeSetResult, accessResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<Page<Requirement>>(`/v1/projects/${projectId}/requirements`),
    readJson<Page<ArtifactSummary>>(`/v1/projects/${projectId}/artifacts`),
    readJson<Page<ChangeSetDetail>>(`/v1/projects/${projectId}/change-sets`),
    readJson<EffectiveAccess>(`/v1/access/me?projectId=${projectId}`),
  ]);

  if (!projectResult.data) notFound();
  const project = projectResult.data;
  const requirements = requirementResult.data?.items ?? [];
  const artifacts = artifactResult.data?.items ?? [];
  const changeSets = changeSetResult.data?.items ?? [];
  const can = (action: string) => accessResult.data?.actions.includes(action) ?? false;
  const roles = accessResult.data?.roles?.join(" / ") || "no active role";

  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><span>{project.name}</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">PROJECT · {project.id}</p>
          <h1>{project.name}</h1>
          <p className="lede">{project.description || "未填写项目说明。"}</p>
          <div className="hero-meta">
            {can("artifact.edit") && <Link className="btn secondary" href={`/projects/${projectId}/studio`}>进入低代码工作台 →</Link>}
            {(can("project.member.read") || can("role.assign")) && <Link className="btn secondary" href={`/projects/${projectId}/access`}>平台角色与权限 →</Link>}
            {can("runtime.access") && <Link className="btn secondary" href={`/projects/${projectId}/tasks`}>任务中心 →</Link>}
            {can("release.read") && <Link className="btn secondary" href={`/projects/${projectId}/releases`}>发布与审批 →</Link>}
            {can("project.read") && <Link className="btn secondary" href={`/projects/${projectId}/memories`}>项目记忆 →</Link>}
            {can("project.read") && <Link className="btn secondary" href={`/projects/${projectId}/ai-cost`}>AI 成本 →</Link>}
            {can("project.delete") && <DeleteProjectButton projectId={projectId} projectName={project.name} />}
          </div>
        </div>
        <div className="stat-card">
          <span>草稿版本</span>
          <strong>{project.draftRevision}</strong>
          <small>If-Match: &ldquo;rev-{project.draftRevision}&rdquo;</small>
        </div>
      </section>

      {!can("project.read") && can("role.assign") ? (
        <div className="notice warn">
          平台管理员默认不读取项目工件、需求与候选变更；请通过「平台角色与权限」为项目分配角色
          （例如应用所有者、发布审批人 <code>release_approver</code>）。
        </div>
      ) : requirementResult.error && (
        <div className="notice warn">需求接口不可用：{requirementResult.error}</div>
      )}

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ARTIFACTS</p>
                <h2>已接受工件</h2>
              </div>
              <span className="muted">{artifacts.length} 个</span>
            </div>
            {artifacts.length === 0 ? (
              <div className="empty">还没有工件。可用 README 的演示 seed / curl 流程建立一份 FormDef。</div>
            ) : (
              <ul className="artifact-list">
                {artifacts.map((artifact) => (
                  <li key={artifact.id}>
                    <div className="artifact-icon">{artifact.kind.slice(0, 1).toUpperCase()}</div>
                    <div className="artifact-main">
                      <strong>{artifact.artifactKey}</strong>
                      <span>{artifact.kind} · rev {artifact.revisionNo ?? "—"} · {shortHash(artifact.digest)}</span>
                    </div>
                    <time>{fmtDate(artifact.updatedAt)}</time>
                  </li>
                ))}
              </ul>
            )}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">CHANGE SETS</p>
                <h2>候选变更</h2>
              </div>
              <span className="muted">{changeSets.length} 个</span>
            </div>
            {changeSets.length === 0 ? (
              <div className="empty">没有候选变更。用右侧表单创建一条 replace 操作，或通过 `/v1/change-sets` 提交完整 Operation[]。</div>
            ) : (
              <ul className="change-list">
                {changeSets.map((cs) => {
                  const stale = cs.projectDraftRevision !== undefined
                    && cs.baseRevision !== cs.projectDraftRevision
                    && (cs.status === "open" || cs.status === "in_review");
                  return (
                    <li key={cs.id}>
                      <Link className="change-row" href={`/change-sets/${cs.id}`}>
                        <div>
                          <h3>{cs.intent || cs.title || "未命名变更"}</h3>
                          <p>
                            base rev {cs.baseRevision}
                            {cs.projectDraftRevision !== undefined && <> / 当前草稿 rev {cs.projectDraftRevision}</>}
                            {" · "}{cs.origin} · {cs.operations.length} operations
                            {stale && <> · <strong>已过期，打开后可拒绝（放弃）</strong></>}
                          </p>
                        </div>
                        <span className={`status status-${cs.status}`}>{cs.status}</span>
                      </Link>
                    </li>
                  );
                })}
              </ul>
            )}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">REQUIREMENTS</p>
                <h2>需求原文</h2>
              </div>
              <span className="muted">{requirements.length} 条</span>
            </div>
            {requirements.length === 0 ? (
              <div className="empty">还没有需求。先提交原文，它不会被任何自动修复改写。</div>
            ) : (
              <ul className="requirement-list">
                {requirements.map((req) => (
                  <li key={req.id}>
                    <p>{truncate(req.sourceText, 220)}</p>
                    <span className="pill subtle">{req.status}</span>
                    <Link className="text-link" href={`/requirements/${req.id}`}>查看识别与 AppSpec →</Link>
                    <time>{fmtDate(req.createdAt)}</time>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>

        <aside className="stack">
          {can("spec.edit") ? (
            <div className="panel form-panel">
              <p className="eyebrow">NEW REQUIREMENT</p>
              <h2>提交需求</h2>
              <NewRequirementForm projectId={projectId} />
            </div>
          ) : (
            <div className="panel form-panel">
              <p className="eyebrow">READ ONLY · SPEC.EDIT REQUIRED</p>
              <h2>当前身份不能提交需求</h2>
              <p className="fineprint">当前角色：{roles}。提交需求需要 <code>spec.edit</code>；只读角色仍可查看需求、工件和发布记录。</p>
              <p className="fineprint">请到 <Link className="text-link" href="/login">登录 / 身份</Link> 切换为应用所有者或构建者，或请项目管理员在权限页分配可编辑角色。</p>
            </div>
          )}
          {can("change.request") ? (
            <div className="panel form-panel">
              <p className="eyebrow">NEW CHANGE SET</p>
              <h2>创建候选变更</h2>
              <NewChangeSetForm projectId={projectId} baseRevision={project.draftRevision}
                                artifacts={artifacts} />
              <p className="fineprint">
                这是纵切的 manual 分支：一次 replace 一个 JSON Pointer。完整 H2 会同时显示语义 Diff、
                原子组与权限；先让闸门跑起来，再长齐它。
              </p>
            </div>
          ) : (
            <div className="panel form-panel">
              <p className="eyebrow">READ ONLY · CHANGE.REQUEST REQUIRED</p>
              <h2>当前身份不能创建候选变更</h2>
              <p className="fineprint">需要 <code>change.request</code>。当前角色：{roles}。</p>
            </div>
          )}
        </aside>
      </section>
    </>
  );
}
