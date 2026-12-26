import Link from "next/link";
import { notFound } from "next/navigation";
import { RuleDesigner } from "@/components/RuleDesigner";
import { readJson } from "@/lib/server-api";
import type { ArtifactDetail, ArtifactSummary, DesignerRuleDocument, FieldOption, Page, Project } from "@/lib/types";

export const dynamic = "force-dynamic";

export default async function RuleDesignerPage({ params }: { params: Promise<{ artifactId: string }> }) {
  const { artifactId } = await params;
  const artifactResult = await readJson<ArtifactDetail>(`/v1/artifacts/${artifactId}`);
  if (!artifactResult.data || artifactResult.data.kind !== "rule") notFound();
  const artifact = artifactResult.data;
  const [projectResult, listResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${artifact.projectId}`),
    readJson<Page<ArtifactSummary>>(`/v1/projects/${artifact.projectId}/artifacts`),
  ]);
  if (!projectResult.data) notFound();
  const forms = (listResult.data?.items ?? []).filter((item) => item.kind === "form");
  const details = await Promise.all(forms.map((form) => readJson<ArtifactDetail>(`/v1/artifacts/${form.id}`)));
  const fields: FieldOption[] = details.flatMap((result) => {
    const content = result.data?.content as { spec?: { fields?: Array<{ id: string; key: string; label: string; type: string }> } } | undefined;
    return (content?.spec?.fields ?? []).map((field) => ({ id: field.id, key: field.key, label: field.label, type: field.type }));
  });
  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <Link href={`/projects/${artifact.projectId}/studio`}>低代码工作台</Link><span>/</span>
        <span>规则设计器</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">RULE DESIGNER · FR-03-03</p>
          <h1>规则是可审查的决策表。</h1>
          <p className="lede">编辑输入/输出列、命中策略与规则行；重复列、空条件、类型不匹配和不可达行即时提示；样例执行显示命中行与输出。</p>
        </div>
        <div className="stat-card"><span>当前工件</span><strong className="stat-status">{artifact.artifactKey}</strong><small>rev {artifact.revisionNo} · {artifact.digest.slice(0, 12)}…</small></div>
      </section>
      <RuleDesigner artifactId={artifact.id} projectId={artifact.projectId} baseRevision={projectResult.data.draftRevision}
                    revisionNo={artifact.revisionNo} initialContent={artifact.content as unknown as DesignerRuleDocument}
                    fields={fields} />
    </>
  );
}
