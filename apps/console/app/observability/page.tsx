import Link from "next/link";
import { fmtDate } from "@/lib/format";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";

type Overview = {
  generatedAt: string;
  request: { since: string; total: number; serverErrors: number; clientErrors: number; errorRate: number; avgLatencyMs: number; maxLatencyMs: number; statusCounts: Record<string, number>; topRoutes: { route: string; requests: number; serverErrors: number; avgMs: number; maxMs: number }[] };
  business: { agentRuns: number; agentReviewReady: number; agentFailed: number; agentSuccessRate: number; feedbackTotal: number; feedbackHelpful: number; helpfulRate: number; evalRuns: number; evalGatePassed: number; evalPassRate: number; releases: number; rollbackCount: number; openInstances: number; completedInstances: number; openTasks: number; overdueTasks: number; auditEvents: number; auditSeals: number; averageTtfvSeconds?: number | null; aiSpendMicrosThisMonth?: number; aiEnabledProjects?: number; aiExceededProjects?: number };
  alerts: { code: string; severity: string; message: string; value?: string }[];
};

function pct(v: number) { return `${(v * 100).toFixed(1)}%`; }

export default async function ObservabilityPage() {
  const result = await readJson<Overview>("/v1/observability/overview");
  const o = result.data;
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><span>可观测性</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">OBSERVABILITY · FR-07-07</p>
          <h1>运行概览与告警</h1>
          <p className="lede">HTTP 请求、Agent、评测、发布、运行态和审计的证据视图；请求计数来自当前控制面进程，业务计数读取持久化记录。</p>
          <div className="hero-meta"><span className="pill">since {fmtDate(o?.request.since)}</span><span className="pill subtle">generated {fmtDate(o?.generatedAt)}</span></div>
        </div>
        <div className="stat-card"><span>活跃告警</span><strong>{o?.alerts.length ?? "—"}</strong><small>threshold rules</small></div>
      </section>
      {result.error && <div className="notice warn">可观测性接口不可用：{result.error}</div>}
      {o && (
        <>
          <section className="two-column">
            <div className="panel">
              <div className="section-head"><div><p className="eyebrow">REQUEST METRICS</p><h2>请求指标</h2></div><span className="muted">{o.request.total} requests</span></div>
              <div className="impact-grid metric-grid">
                <span>总请求 {o.request.total}</span><span>5xx {o.request.serverErrors}</span><span>4xx {o.request.clientErrors}</span><span>错误率 {pct(o.request.errorRate)}</span>
                <span>平均延迟 {o.request.avgLatencyMs.toFixed(1)} ms</span><span>最大延迟 {o.request.maxLatencyMs.toFixed(1)} ms</span>
              </div>
              {o.request.topRoutes.length > 0 && <ul className="task-list">{o.request.topRoutes.map((r) => <li className="note-row" key={r.route}><strong>{r.route}</strong><p>{r.requests} 次 · 5xx {r.serverErrors} · 平均 {r.avgMs.toFixed(1)} ms · 最大 {r.maxMs.toFixed(1)} ms</p></li>)}</ul>}
            </div>
            <div className="panel">
              <div className="section-head"><div><p className="eyebrow">ALERTS</p><h2>告警</h2></div><span className="muted">{o.alerts.length} 条</span></div>
              {o.alerts.length === 0 ? <div className="empty">当前没有告警。</div> : <ul className="approval-list">{o.alerts.map((a) => <li key={a.code}><span className="pill overdue">{a.severity}</span> {a.code} · {a.message}</li>)}</ul>}
            </div>
          </section>
          <section className="two-column" style={{ marginTop: 22 }}>
            <div className="panel">
              <div className="section-head"><div><p className="eyebrow">BUSINESS METRICS</p><h2>业务指标</h2></div></div>
              <div className="impact-grid metric-grid">
                <span>AgentRun {o.business.agentRuns} · 成功率 {pct(o.business.agentSuccessRate)}</span><span>Agent 失败 {o.business.agentFailed}</span>
                <span>反馈 {o.business.feedbackTotal} · 有帮助 {pct(o.business.helpfulRate)}</span><span>评测 {o.business.evalRuns} · 门禁通过 {pct(o.business.evalPassRate)}</span>
                <span>Release {o.business.releases} · 回滚 {o.business.rollbackCount}</span><span>TTFV 平均 {o.business.averageTtfvSeconds == null ? "—" : `${Math.round(o.business.averageTtfvSeconds)} s`}</span>
                <span>在途实例 {o.business.openInstances} · 完成 {o.business.completedInstances}</span><span>Open task {o.business.openTasks} · 逾期 {o.business.overdueTasks}</span>
                <span>审计事件 {o.business.auditEvents} · 审计封存 {o.business.auditSeals}</span>
                <span>AI 本月消费 {((o.business.aiSpendMicrosThisMonth ?? 0) / 1_000_000).toFixed(4)} · 启用预算 {o.business.aiEnabledProjects ?? 0} · 超额 {o.business.aiExceededProjects ?? 0}</span>
              </div>
            </div>
            <div className="panel"><p className="eyebrow">HOW TO READ</p><h2>口径</h2><ul className="approval-list"><li>错误率 = 5xx / 全部请求；低于 20 个请求不触发比例告警。</li><li>Agent 成功率 = review_ready/applied / 全部 AgentRun。</li><li>有帮助率 = helpful 反馈 / 全部反馈。</li><li>TTFV = 首次 requirement 到项目首次 prod deployment 的秒数平均。</li><li>告警为实时计算，不替代外部监控系统；暂无告警确认/值班路由。</li></ul></div>
          </section>
        </>
      )}
    </>
  );
}
