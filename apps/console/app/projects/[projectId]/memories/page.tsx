import Link from "next/link";
import { notFound } from "next/navigation";
import { MemoryBoard } from "@/components/MemoryBoard";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";
type Memory = { id: string; kind: string; title: string; content: string; sourceRef: string; status: string; expiresAt?: string | null; createdAt: string; confirmedAt?: string | null; updatedAt: string };

export default async function MemoriesPage({ params, searchParams }: { params: Promise<{ projectId: string }>; searchParams: Promise<{ q?: string; status?: string }> }) {
  const { projectId } = await params; const sp = await searchParams;
  const qs = new URLSearchParams(); if (sp.q) qs.set("query", sp.q); if (sp.status) qs.set("status", sp.status);
  const [project, memories] = await Promise.all([readJson<{ name: string }>(`/v1/projects/${projectId}`), readJson<Memory[]>(`/v1/projects/${projectId}/memories?${qs.toString()}`)]);
  if (!project.data) notFound();
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${projectId}`}>{project.data.name}</Link><span>/</span><span>项目记忆</span></div>
      <section className="project-head"><div><p className="eyebrow">PROJECT MEMORY · CONFIRMED SOURCE OF TRUTH</p><h1>项目记忆</h1><p className="lede">确认后的决策、术语与约束作为后续生成的可追溯上下文；每条都有来源、有效期和确认状态，可以编辑或永久遗忘。</p><div className="hero-meta"><Link className="btn secondary" href={`/projects/${projectId}`}>返回项目 →</Link></div></div></section>
      <form method="get" className="panel toolbar-row"><input name="q" defaultValue={sp.q ?? ""} placeholder="搜索标题/内容/来源" /><select name="status" defaultValue={sp.status ?? ""}><option value="">全部状态</option><option value="proposed">待确认</option><option value="confirmed">已确认</option><option value="expired">已过期</option></select><button className="btn secondary" type="submit">筛选</button></form>
      {memories.error && <div className="notice warn">记忆接口不可用：{memories.error}</div>}
      <MemoryBoard projectId={projectId} memories={memories.data ?? []} />
    </>
  );
}
