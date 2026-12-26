import Link from "next/link";
import { notFound } from "next/navigation";
import { NewReleaseForm } from "@/components/NewReleaseForm";
import { fmtDate, shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { EffectiveAccess, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

type Release = {
  id: string;
  versionNo: number;
  status: string;
  bundleDigest: string;
  createdAt: string;
  requestedBy: string;
  approvedBy?: string | null;
  manifest?: { note?: string; rollbackPlan?: string; artifacts?: unknown[] };
  deployments?: { id: string; environment: string; status: string; trafficPercent: number }[];
};

export default async function ReleasesPage({ params }: { params: Promise<{ projectId: string }> }) {
  const { projectId } = await params;
  const [releasesResult, projectResult, accessResult] = await Promise.all([
    readJson<{ items: Release[] }>(`/v1/projects/${projectId}/releases`),
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<EffectiveAccess>(`/v1/access/me?projectId=${projectId}`),
  ]);
  if (!projectResult.data) notFound();
  const project = projectResult.data;
  const releases = releasesResult.data?.items ?? [];
  const actions = accessResult.data?.actions ?? [];
  const canRequest = actions.includes("release.request");
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${projectId}`}>{project.name}</Link><span>/</span><span>发布与审批</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">RELEASE · H3 APPROVAL</p>
          <h1>发布与审批</h1>
          <p className="lede">发布包是不可变快照。打开一个 release 查看自动生成的发布说明、变更影响、在途实例风险与 H3 独立审批。</p>
          <div className="hero-meta">
            <Link className="btn secondary" href={`/projects/${projectId}`}>返回项目 →</Link>
            {project.activeReleaseId && <span className="pill">生产生效版本 {releases.find((r) => r.id === project.activeReleaseId)?.versionNo ? `v${releases.find((r) => r.id === project.activeReleaseId)?.versionNo}` : project.activeReleaseId.slice(0, 8)}</span>}
          </div>
        </div>
        <div className="stat-card"><span>发布版本</span><strong>{releases.length}</strong><small>latest v{releases[0]?.versionNo ?? "—"}</small></div>
      </section>
      {releasesResult.error && <div className="notice warn">发布接口不可用：{releasesResult.error}</div>}
      <section className="two-column">
        <div className="panel">
          <div className="section-head"><div><p className="eyebrow">RELEASES</p><h2>发布包</h2></div><span className="muted">{releases.length} 个</span></div>
          {releases.length === 0 ? <div className="empty">还没有发布包。{canRequest ? "用右侧表单创建第一个发布包。" : ""}</div> : (
            <ul className="change-list">
              {releases.map((r) => (
                <li key={r.id}><Link className="change-row" href={`/releases/${r.id}`}>
                  <div>
                    <h3>v{r.versionNo} · {r.manifest?.note || "未填写发布说明"}</h3>
                    <p>{shortHash(r.bundleDigest)} · {fmtDate(r.createdAt)} · {r.manifest?.artifacts?.length ?? 0} artifacts</p>
                    {r.deployments && r.deployments.length > 0 && (
                      <p>{r.deployments.map((d) => `${d.environment}:${d.status}${d.trafficPercent < 100 ? `(${d.trafficPercent}%)` : ""}`).join(" · ")}</p>
                    )}
                  </div>
                  <span className={`status status-${r.status}`}>{r.status}</span>
                </Link></li>
              ))}
            </ul>
          )}
        </div>
        <aside className="stack">
          {canRequest ? (
            <div className="panel form-panel">
              <p className="eyebrow">NEW RELEASE</p>
              <h2>创建发布包</h2>
              <NewReleaseForm projectId={projectId} />
            </div>
          ) : (
            <div className="panel form-panel">
              <p className="eyebrow">READ ONLY · RELEASE.REQUEST REQUIRED</p>
              <h2>当前身份不能创建发布包</h2>
              <p className="fineprint">创建发布需要 <code>release.request</code>（应用所有者或构建者）。当前角色：{accessResult.data?.roles?.join(" / ") || "无"}。</p>
            </div>
          )}
        </aside>
      </section>
    </>
  );
}
