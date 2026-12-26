import Link from "next/link";
import { notFound } from "next/navigation";
import { ReleaseWorkflowPanel } from "@/components/ReleaseWorkflowPanel";
import { fmtDate, shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { EffectiveAccess, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

type ArtifactChange = { artifactKey: string; kind: string; fromRevisionNo?: number | null; toRevisionNo?: number | null; changeType: string };
type Notes = { versionNo: number; summary: string; changes: ArtifactChange[]; risks: string[]; testEvidence: string[]; rollbackPlan: string; preflightStatus: string };
type Impact = { totalArtifacts: number; changedArtifacts: number; runningInstancesOnRelease: number; runningInstancesOnPrevious: number; openTasksOnRelease: number; scheduledTimersOnRelease: number; warnings: string[] };
type Approval = { id: string; status: string; requestedBy: string; requestedAt: string; decidedBy?: string | null; decidedAt?: string | null; decisionNote?: string | null; consumedAt?: string | null };
type Deployment = { id: string; releaseId: string; environment: string; status: string; trafficPercent: number; startedAt: string; finishedAt?: string | null };
type Release = {
  id: string; projectId: string; versionNo: number; status: string; bundleDigest: string; createdAt: string;
  requestedBy: string; approvedBy?: string | null; approvedAt?: string | null;
  manifest: { note?: string; rollbackPlan?: string; artifacts?: { artifactKey: string; kind: string; revisionNo: number; digest: string }[] };
  deployments?: Deployment[];
};
type Preflight = { status: string; checks: { key: string; status: string; message: string }[] };
type RollbackImpact = { targetReleaseId: string; targetVersion: number };

export default async function ReleasePage({ params }: { params: Promise<{ releaseId: string }> }) {
  const { releaseId } = await params;
  const releaseR = await readJson<Release>(`/v1/releases/${releaseId}`);
  if (!releaseR.data) notFound();
  const release = releaseR.data;
  const projectId = release.projectId;
  const [notesR, impactR, approvalsR, preflightR, accessR, projectR, rollbackR] = await Promise.all([
    readJson<Notes>(`/v1/releases/${releaseId}/notes`),
    readJson<Impact>(`/v1/releases/${releaseId}/impact`),
    readJson<Approval[]>(`/v1/releases/${releaseId}/approvals`),
    readJson<Preflight>(`/v1/releases/${releaseId}/preflight`),
    readJson<EffectiveAccess>(`/v1/access/me?projectId=${projectId}`),
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<RollbackImpact>(`/v1/releases/${releaseId}/rollback-impact`),
  ]);
  const notes = notesR.data; const impact = impactR.data;
  const approvals = approvalsR.data ?? [];
  const deployments = release.deployments ?? [];
  const latestPreflight = preflightR.data ?? null;
  const actions = accessR.data?.actions ?? [];
  const activeReleaseId = projectR.data?.activeReleaseId ?? null;
  const prodActive = activeReleaseId === releaseId;
  const rollbackAvailable = prodActive && Boolean(rollbackR.data?.targetReleaseId);
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${projectId}/releases`}>发布与审批</Link><span>/</span><span>v{release.versionNo}</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">H3 RELEASE GATE · v{release.versionNo}</p>
          <h1>发布审批与影响</h1>
          <p className="lede">{release.manifest?.note || "未填写发布说明"} · bundle {shortHash(release.bundleDigest)} · {fmtDate(release.createdAt)}</p>
          <div className="hero-meta">
            <span className="pill">状态 {release.status}</span>
            <span className="pill subtle">preflight {notes?.preflightStatus ?? "not_run"}</span>
            {prodActive && <span className="pill">当前生产版本</span>}
            {release.approvedBy && <span className="pill subtle">审批人 {release.approvedBy.slice(0, 8)}</span>}
          </div>
        </div>
        <div className="stat-card"><span>变更工件</span><strong>{notes?.changes.filter((c) => c.changeType !== "unchanged").length ?? "—"}</strong><small>共 {impact?.totalArtifacts ?? release.manifest?.artifacts?.length ?? "—"} 个</small></div>
      </section>
      {notesR.error && <div className="notice warn">发布说明不可用：{notesR.error}</div>}
      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head"><div><p className="eyebrow">RELEASE WORKFLOW</p><h2>发布流程与 H3 审批</h2></div><span className="muted">{approvals.length} 条审批</span></div>
            <ReleaseWorkflowPanel
              releaseId={releaseId}
              projectId={projectId}
              activeReleaseId={activeReleaseId}
              releaseApprovedBy={release.approvedBy ?? null}
              deployments={deployments}
              approvals={approvals}
              preflight={latestPreflight}
              rollbackAvailable={rollbackAvailable}
              actorId={accessR.data?.userId}
              canRequest={actions.includes("release.request")}
              canApprove={actions.includes("release.approve")}
              canTest={actions.includes("test.run")}
            />
            {approvals.length === 0 ? <div className="empty">还没有申请 H3 发布审批。</div> : <ul className="task-list">{approvals.map((a) => <li className="note-row" key={a.id}><div className="approval-row-head"><strong>{a.status}</strong><span className="muted">{fmtDate(a.requestedAt)}</span></div><p>申请 {a.requestedBy.slice(0, 8)} · 决定 {a.decidedBy?.slice(0, 8) ?? "—"}</p>{a.decisionNote && <p>意见：{a.decisionNote}</p>}{a.consumedAt && <p>已用于生产发布 {fmtDate(a.consumedAt)}</p>}</li>)}</ul>}
          </div>
          <div className="panel">
            <div className="section-head"><div><p className="eyebrow">RELEASE NOTES</p><h2>自动发布说明</h2></div><span className="muted">由 manifest diff 生成</span></div>
            {notes ? <><p>{notes.summary}</p>{notes.changes.length === 0 ? <div className="empty">没有工件差异。</div> : <ul className="task-list">{notes.changes.map((c) => <li className="note-row" key={c.artifactKey}><strong>{c.artifactKey}</strong><p>{c.kind} · {c.changeType} {c.fromRevisionNo != null ? `r${c.fromRevisionNo}` : "—"} → {c.toRevisionNo != null ? `r${c.toRevisionNo}` : "—"}</p></li>)}</ul>}<div className="divider" /><p className="eyebrow">RISKS</p><ul className="approval-list">{notes.risks.map((x) => <li key={x}>{x}</li>)}</ul><p className="fineprint">回滚方案：{notes.rollbackPlan || "未填写"}</p></> : <div className="empty">无法读取发布说明。</div>}
          </div>
        </div>
        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">DEPLOYMENTS</p><h2>环境部署</h2>
            {deployments.length === 0 ? <div className="empty">还没有环境部署。</div> : <ul className="task-list">{deployments.map((d) => <li className="note-row" key={d.id}><div className="approval-row-head"><strong>{d.environment}</strong><span className={`status status-${d.status}`}>{d.status}</span></div><p>{d.trafficPercent}% 流量 · {fmtDate(d.startedAt)}{d.finishedAt ? ` → ${fmtDate(d.finishedAt)}` : ""}</p></li>)}</ul>}
          </div>
          <div className="panel">
            <p className="eyebrow">IMPACT PREVIEW</p><h2>发布影响</h2>
            <div className="impact-grid"><span>在途实例 {impact?.runningInstancesOnRelease ?? 0}</span><span>上一版本实例 {impact?.runningInstancesOnPrevious ?? 0}</span><span>Open tasks {impact?.openTasksOnRelease ?? 0}</span><span>SLA timers {impact?.scheduledTimersOnRelease ?? 0}</span></div>
            {impact?.warnings?.length ? <ul className="approval-list">{impact.warnings.map((w) => <li key={w}>{w}</li>)}</ul> : <p className="muted">无运行态风险提示。</p>}
          </div>
          <div className="panel">
            <p className="eyebrow">PREFLIGHT</p><h2>发布前检查</h2>
            {latestPreflight ? <><p>状态 <strong>{latestPreflight.status}</strong></p><ul className="approval-list">{latestPreflight.checks?.map((c) => <li key={c.key}><span className={`status status-${c.status}`}>{c.status}</span> {c.key} · {c.message}</li>)}</ul></> : <div className="empty">尚无 preflight 记录，点击左侧「运行发布前检查」。</div>}
          </div>
        </aside>
      </section>
      <p className="fineprint">生产 promote 必须携带已通过且未使用的 H3 approvalId；审批需要独立 release_approver，申请人不能审批自己的发布。</p>
    </>
  );
}
