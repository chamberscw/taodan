import Link from "next/link";
import { DeleteProjectButton } from "@/components/DeleteProjectButton";
import { NewProjectForm } from "@/components/NewProjectForm";
import { fmtDate } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { EffectiveAccess, Page, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function HomePage() {
  const [result, accessResult] = await Promise.all([
    readJson<Page<Project>>("/v1/projects"),
    readJson<EffectiveAccess>("/v1/access/me"),
  ]);
  const projects = result.data?.items ?? [];
  const tenantActions = accessResult.data?.actions ?? [];
  const canCreateProject = tenantActions.includes("project.create") || tenantActions.includes("role.assign");
  // Tenant-level project.delete covers every listed project; project-scoped owners use the detail page.
  const canDeleteProject = tenantActions.includes("project.delete");

  return (
    <>
      <section className="hero">
        <p className="eyebrow">LOW-CODE CONTROL PLANE · WALKING SKELETON</p>
        <h1>把变更收进可校验的版本里。</h1>
        <p className="lede">
          这是《低代码数据结构详细设计》与 LMA-LC-011 的首个可运行纵切：项目、需求、低代码工件与
          ChangeSet 的 OCC 应用。不是完整产品；它是下一步迭代能落脚的工程地基。
        </p>
        <div className="hero-meta">
          <span className="pill">Next.js 16 · App Router</span>
          <span className="pill">Spring Boot 3.5 · jOOQ 3.20</span>
          <span className="pill">MySQL 8.4</span>
        </div>
      </section>

      {result.error && (
        <div className="notice warn">
          <strong>control API 暂不可达。</strong> {result.error}。请先启动 MySQL 与
          <code> services/control</code>（见仓库 README）。
        </div>
      )}

      <section className="two-column">
        <div className="panel project-panel">
          <div className="section-head">
            <div>
              <p className="eyebrow">PROJECTS</p>
              <h2>项目</h2>
            </div>
            <span className="muted">{projects.length} 个</span>
          </div>
          {projects.length === 0 ? (
            <div className="empty">
              <p>当前身份没有可访问的项目。</p>
              <p>{canCreateProject
                ? "从右侧创建项目；若已被邀请为构建者但看不到项目，请项目管理员在「平台角色与权限」中分配项目级角色。"
                : "请项目管理员分配项目级角色，或切换到可创建项目的平台管理员/应用所有者身份。"}</p>
            </div>
          ) : (
            <ul className="project-list">
              {projects.map((project) => (
                <li key={project.id}>
                  <Link className="project-row" href={`/projects/${project.id}`}>
                    <div>
                      <h3>{project.name}</h3>
                      <p>{project.description || "尚无项目说明"}</p>
                    </div>
                    <div className="row-meta">
                      <span className="pill subtle">draft rev {project.draftRevision}</span>
                      <time>{fmtDate(project.updatedAt ?? project.createdAt)}</time>
                    </div>
                  </Link>
                  <div className="project-quick">
                    <Link className="btn tiny" href={`/projects/${project.id}/tasks`}>任务中心 →</Link>
                    {tenantActions.includes("role.assign") && (
                      <Link className="btn tiny" href={`/projects/${project.id}/access`}>权限 →</Link>
                    )}
                    {canDeleteProject && (
                      <DeleteProjectButton projectId={project.id} projectName={project.name} variant="row" />
                    )}
                  </div>
                </li>
              ))}
            </ul>
          )}
          <p className="fineprint">
            项目列表只显示当前身份有权访问的项目。构建者、发布审批人等是项目级角色，需要项目管理员在权限页分配。
          </p>
        </div>

        {canCreateProject ? (
          <aside className="panel form-panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">NEW PROJECT</p>
                <h2>新建项目</h2>
              </div>
            </div>
            <NewProjectForm />
            <div className="divider" />
            <p className="fineprint">
              创建项目会把 `draft_revision` 初始化为 0；OCC 基线只在
              ChangeSet apply 成功时增加。
            </p>
          </aside>
        ) : (
          <aside className="panel form-panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">READ ONLY · PROJECT.CREATE / ROLE.ASSIGN REQUIRED</p>
                <h2>当前身份不能创建项目</h2>
              </div>
            </div>
            <p className="fineprint">
              创建项目需要租户级 <code>project.create</code> 或 <code>role.assign</code>。
              当前身份是项目级成员；请切换到平台管理员，或请其创建项目后在
              「平台角色与权限」页分配项目角色。
            </p>
          </aside>
        )}
      </section>
    </>
  );
}
