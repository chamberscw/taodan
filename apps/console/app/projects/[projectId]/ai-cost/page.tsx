import Link from "next/link";
import { notFound } from "next/navigation";
import { AiBudgetPanel, type Policy } from "@/components/AiBudgetPanel";
import { fmtDate } from "@/lib/format";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";
type Overview = { policy: Policy & { updatedAt?: string | null }; summary: { usedMicros: number; remainingMicros: number; usedPercent: number; status: string; activeAgentRuns: number; alerts: string[] } };
type Spend = { id: string; kind: string; amountMicros: number; promptTokens?: number | null; completionTokens?: number | null; provider?: string | null; model?: string | null; referenceId?: string | null; reason?: string | null; occurredAt: string };
function money(v: number) { return `${(v / 1_000_000).toFixed(4)}`; }

export default async function AiCostPage({ params }: { params: Promise<{ projectId: string }> }) {
  const { projectId } = await params;
  const [project, overview, spend] = await Promise.all([readJson<{ name: string }>(`/v1/projects/${projectId}`), readJson<Overview>(`/v1/projects/${projectId}/ai-budget`), readJson<Spend[]>(`/v1/projects/${projectId}/ai-spend?limit=100`)]);
  if (!project.data) notFound(); const o = overview.data;
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${projectId}`}>{project.data.name}</Link><span>/</span><span>AI 成本</span></div>
      <section className="project-head"><div><p className="eyebrow">AI COST GOVERNANCE</p><h1>AI 预算与成本</h1><p className="lede">按月控制项目 AI 支出与 AgentRun 并发；每次模型 token 用量写入不可手工修改的消费台账，预算变更与调整都有审计。</p><div className="hero-meta"><Link className="btn secondary" href={`/projects/${projectId}`}>返回项目 →</Link></div></div>
        <div className="stat-card"><span>本月已用</span><strong>{o ? money(o.summary.usedMicros) : "—"}</strong><small>{o ? `${o.summary.usedPercent.toFixed(1)}% · ${o.summary.status}` : ""}</small></div>
      </section>
      {overview.error && <div className="notice warn">AI 预算接口不可用：{overview.error}</div>}
      {o && <section className="two-column"><div className="panel"><div className="section-head"><div><p className="eyebrow">THIS MONTH</p><h2>预算使用</h2></div><span className="pill">{o.summary.status}</span></div><div className="impact-grid metric-grid"><span>预算 {money(o.policy.monthlyBudgetMicros)}</span><span>已用 {money(o.summary.usedMicros)}</span><span>剩余 {money(o.summary.remainingMicros)}</span><span>活跃 AgentRun {o.summary.activeAgentRuns} / {o.policy.maxConcurrentAgentRuns}</span></div><ul className="approval-list">{o.summary.alerts.map((a) => <li key={a}>{a}</li>)}</ul></div><div className="panel"><p className="eyebrow">LEDGER</p><h2>消费台账</h2>{!spend.data?.length ? <div className="empty">本月还没有 AI 消费。</div> : <ul className="task-list">{spend.data.slice(0, 40).map((s) => <li className="note-row" key={s.id}><strong>{s.kind} · {money(s.amountMicros)}</strong><p>{fmtDate(s.occurredAt)} · {s.provider ?? "manual"} {s.model ?? ""} · {s.promptTokens ?? 0}/{s.completionTokens ?? 0} tokens {s.reason ? `· ${s.reason}` : ""}</p></li>)}</ul>}</div></section>}
      {o && <AiBudgetPanel projectId={projectId} policy={o.policy} />}
    </>
  );
}
