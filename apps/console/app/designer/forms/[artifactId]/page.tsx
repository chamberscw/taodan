import Link from "next/link";
import { notFound } from "next/navigation";
import { FormDesigner } from "@/components/FormDesigner";
import { readJson } from "@/lib/server-api";
import type { ArtifactDetail, DesignerDocument, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function FormDesignerPage({ params }:
  { params: Promise<{ artifactId: string }> }) {
  const { artifactId } = await params;
  const artifactResult = await readJson<ArtifactDetail>(`/v1/artifacts/${artifactId}`);
  if (!artifactResult.data || artifactResult.data.kind !== "form") notFound();
  const artifact = artifactResult.data;
  const projectResult = await readJson<Project>(`/v1/projects/${artifact.projectId}`);
  if (!projectResult.data) notFound();

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}/studio`}>低代码工作台</Link><span>/</span>
        <span>表单设计器</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">FORM DESIGNER · FR-03-01</p>
          <h1>表单是元数据，不是页面代码。</h1>
          <p className="lede">
            增删、复制、排序字段，编辑属性、校验、布局和条件显示；右栏实时预览。
            提交时先跑 G0/G1 校验，再生成 ChangeSet 进入 H2 审核。
          </p>
        </div>
        <div className="stat-card">
          <span>当前工件</span>
          <strong className="stat-status">{artifact.artifactKey}</strong>
          <small>rev {artifact.revisionNo} · {artifact.digest.slice(0, 12)}…</small>
        </div>
      </section>
      <FormDesigner artifactId={artifact.id} projectId={artifact.projectId}
                    baseRevision={projectResult.data.draftRevision}
                    revisionNo={artifact.revisionNo}
                    initialContent={artifact.content as unknown as DesignerDocument} />
    </>
  );
}
