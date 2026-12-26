import Link from "next/link";
import { notFound } from "next/navigation";
import { ProcessDesigner } from "@/components/ProcessDesigner";
import { readJson } from "@/lib/server-api";
import type { ArtifactDetail, ArtifactSummary, DesignerProcessDocument, Page, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function ProcessDesignerPage({ params }:
  { params: Promise<{ artifactId: string }> }) {
  const { artifactId } = await params;
  const artifactResult = await readJson<ArtifactDetail>(`/v1/artifacts/${artifactId}`);
  if (!artifactResult.data || artifactResult.data.kind !== "process") notFound();
  const artifact = artifactResult.data;
  const [projectResult, artifactListResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${artifact.projectId}`),
    readJson<Page<ArtifactSummary>>(`/v1/projects/${artifact.projectId}/artifacts`),
  ]);
  if (!projectResult.data) notFound();
  const formSummaries = (artifactListResult.data?.items ?? [])
    .filter((item) => item.kind === "form");
  const formKeys = formSummaries.map((item) => item.artifactKey);
  const formDetails = (await Promise.all(
    formSummaries.map((item) => readJson<ArtifactDetail>(`/v1/artifacts/${item.id}`)),
  )).flatMap((result) => (result.data ? [result.data] : []));
  const formFields = formDetails.flatMap((detail) => {
    const rawSpec = detail.content.spec;
    const spec = rawSpec && typeof rawSpec === "object"
      ? (rawSpec as { fields?: Array<{ key?: string; label?: string; type?: string }> })
      : {};
    return (spec.fields ?? [])
      .filter((field): field is { key: string; label?: string; type?: string } => Boolean(field.key))
      .map((field) => ({ formKey: detail.artifactKey, key: field.key, label: field.label, type: field.type }));
  });

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}/studio`}>低代码工作台</Link><span>/</span>
        <span>流程设计器</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">PROCESS DESIGNER · FR-03-02</p>
          <h1>节点有 ID，分支有理由。</h1>
          <p className="lede">
            画布默认按流向自动布局（支持横向左→右 / 纵向上→下），直接拖动节点可自由摆放，点「自动布局」恢复自动排列；滚轮缩放、按住空白处（或中键/抓手模式）拖动平移，支持一键适应屏幕与右下角小地图导航；按住节点端口拖出连线建立流向，选中连线点 × 删除。节点坐标随草稿自动保存，提交候选审核后持久化到流程工件。
            提交时只创建 ChangeSet，进入 H2 审核，不直接覆盖流程。
          </p>
        </div>
        <div className="stat-card">
          <span>当前流程工件</span>
          <strong className="stat-status">{artifact.artifactKey}</strong>
          <small>rev {artifact.revisionNo} · {artifact.digest.slice(0, 12)}…</small>
        </div>
      </section>
      <ProcessDesigner artifactId={artifact.id} projectId={artifact.projectId}
                       baseRevision={projectResult.data.draftRevision}
                       revisionNo={artifact.revisionNo} formKeys={formKeys} formFields={formFields}
                       initialContent={artifact.content as unknown as DesignerProcessDocument} />
    </>
  );
}
