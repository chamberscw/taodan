import Link from "next/link";
import { MyApplicationsPanel } from "@/components/MyApplicationsPanel";
import { shortHash } from "@/lib/format";
import { loadMyApplications, type RawSearchParams } from "@/lib/my-applications";

export const dynamic = "force-dynamic";

export default async function MyApplicationsPage({
  params,
  searchParams,
}: {
  params: Promise<{ projectId: string }>;
  searchParams: Promise<RawSearchParams>;
}) {
  const { projectId } = await params;
  const rawParams = await searchParams;
  const result = await loadMyApplications(projectId, rawParams, "page");
  const view = result.data;
  const basePath = `/projects/${projectId}/tasks/applications`;

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${projectId}/tasks`}>任务中心</Link><span>/</span>
        <span>我的申请</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">RUNTIME · MY APPLICATIONS</p>
          <h1>{view?.viewTitle ?? "我的申请"}</h1>
          <p className="lede">
            按低代码工作台「视图设计器」中已接受的视图工件渲染当前身份发起的申请：列、筛选、排序与行操作来自视图定义，
            列的可见性与脱敏由角色绑定和 PermissionPolicy 字段规则决定；每页最多 10 条。
          </p>
          <div className="hero-meta">
            <Link className="btn secondary" href={`/projects/${projectId}/tasks`}>← 返回任务中心</Link>
            <Link className="btn secondary" href="/login">切换身份 →</Link>
          </div>
        </div>
        <div className="stat-card">
          <span>我的申请</span>
          <strong>{view?.total ?? 0}</strong>
          <small>{view ? `第 ${view.page} / ${view.totalPages} 页 · 每页 ${view.pageSize} 条` : `项目 ${shortHash(projectId)}`}</small>
        </div>
      </section>

      {view && (
        <section className="panel">
          <div className="section-head">
            <div>
              <p className="eyebrow">VIEWDEF · {view.viewKind.toUpperCase()}</p>
              <h2>申请列表</h2>
            </div>
            <div className="inline-actions">
              <span className="pill subtle">{view.viewArtifactKey}</span>
              <span className="pill subtle">角色 {view.roleId ?? "未绑定"}</span>
            </div>
          </div>
          <MyApplicationsPanel
            view={view}
            error={result.error}
            basePath={basePath}
            pageParam="page"
            rawParams={rawParams}
          />
        </section>
      )}
      {!view && (
        <section className="panel">
          <MyApplicationsPanel view={null} error={result.error} basePath={basePath} pageParam="page" rawParams={rawParams} />
        </section>
      )}
    </>
  );
}
