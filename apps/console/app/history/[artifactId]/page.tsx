import Link from "next/link";
import { notFound } from "next/navigation";
import { fmtDate, shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { ArtifactDetail, ArtifactHistoryView } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function ArtifactHistoryPage({ params }: { params: Promise<{ artifactId: string }> }) {
  const { artifactId } = await params;
  const [historyResult, artifactResult] = await Promise.all([
    readJson<ArtifactHistoryView>(`/v1/artifacts/${artifactId}/revisions`),
    readJson<ArtifactDetail>(`/v1/artifacts/${artifactId}`),
  ]);
  if (!historyResult.data || !artifactResult.data) notFound();
  const history = historyResult.data;
  const artifact = artifactResult.data;
  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}`}>项目</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}/studio`}>低代码工作台</Link><span>/</span>
        <span>版本历史</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">REVISION HISTORY · FR-03-07</p>
          <h1>{history.artifactKey}</h1>
          <p className="lede">每个 revision 不可变；显示操作者、时间、来源与相对上一版的结构摘要。当前指向 rev {history.currentRevisionNo}。</p>
        </div>
        <div className="stat-card"><span>工件类型</span><strong className="stat-status">{history.kind}</strong><small>{history.revisions.length} 个 revision</small></div>
      </section>
      <div className="panel">
        <div className="section-head"><div><p className="eyebrow">IMMUTABLE REVISIONS</p><h2>修订列表</h2></div>{/* current pointer is shown per row */}</div>
        <div className="history-list">
          {history.revisions.map((revision) => (
            <article className={`history-row ${revision.current ? "current" : ""}`} key={revision.revisionId}>
              <div className="history-number">r{revision.revisionNo}</div>
              <div className="history-main">
                <header>
                  <strong>{revision.current ? "当前版本" : "历史版本"} · {revision.origin}</strong>
                  {revision.current && <span className="pill subtle">current</span>}
                </header>
                <p>{revision.summary} · {revision.changeCount} 个语义变化</p>
                <span className="fineprint">by {shortHash(revision.createdBy)} · {fmtDate(revision.createdAt)} · digest {shortHash(revision.digest)}</span>
                <div className="history-links">
                  <a className="text-link" href={`/api/artifacts/${artifactId}/revisions/${revision.revisionNo}`} target="_blank" rel="noreferrer">查看该版本 JSON ↗</a>
                  {revision.sourceChangeSetId && <Link className="text-link" href={`/change-sets/${revision.sourceChangeSetId}`}>来源 ChangeSet →</Link>}
                </div>
              </div>
            </article>
          ))}
        </div>
        <p className="fineprint">历史来源于 control.artifact_revision；sourceChangeSetId 只对通过 ChangeSet 的修订存在，首版/导入版本为手工或 Agent 来源。</p>
      </div>
    </>
  );
}
