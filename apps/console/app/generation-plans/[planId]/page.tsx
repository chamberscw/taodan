import Link from "next/link";
import { notFound } from "next/navigation";
import { RunGenerationButton } from "@/components/RunGenerationButton";
import { fmtDate } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type { AppSpecRecord, CoverageView, GenerationPlan, GenerationTask } from "@/lib/types";

export const dynamic = "force-dynamic";

const KIND_LABEL: Record<string, string> = {
  permission: "应用角色与权限", rule: "规则集", form: "表单", process: "流程", view: "视图",
};
const STATUS_LABEL: Record<string, string> = {
  queued: "排队", running: "运行中", completed: "已完成", failed: "失败", cancelled: "已取消",
  pending: "待运行", complete: "完成", blocked: "被依赖阻塞",
};

export default async function GenerationPlanPage({ params }:
  { params: Promise<{ planId: string }> }) {
  const { planId } = await params;
  const planResult = await readJson<GenerationPlan>(`/v1/generation-plans/${planId}`);
  if (!planResult.data) notFound();
  const plan = planResult.data;
  const [appSpecResult, coverageResult] = await Promise.all([
    readJson<AppSpecRecord>(`/v1/app-specs/${plan.appSpecId}`),
    readJson<CoverageView>(`/v1/generation-plans/${planId}/coverage`),
  ]);
  const coverage = coverageResult.data;
  const complete = plan.tasks.filter((task) => task.status === "complete").length;

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        {appSpecResult.data && (
          <>
            <Link href={`/requirements/${appSpecResult.data.requirementId}`}>需求</Link><span>/</span>
          </>
        )}
        <span>生成计划</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">GENERATION PLAN · FR-02</p>
          <h1>先有依赖，再有生成。</h1>
          <p className="lede">
            计划绑定已确认 AppSpec v{plan.appSpecVersionNo}。每个任务标注输入、依赖和预期工件；
            任务只依赖已完成的前置工件，生成内容携带 provenance。
          </p>
        </div>
        <div className="stat-card">
          <span>计划状态</span>
          <strong className="stat-status">{STATUS_LABEL[plan.status] ?? plan.status}</strong>
          <small>{complete} / {plan.tasks.length} 个任务完成</small>
        </div>
      </section>

      <div className="kind-strip">
        <div className="kind-count"><strong>{plan.tasks.length}</strong><span>生成任务</span></div>
        <div className="kind-count"><strong>{complete}</strong><span>已完成</span></div>
        <div className="kind-count"><strong>{plan.tasks.filter((t) => t.status === "pending").length}</strong><span>待运行</span></div>
        <div className="kind-count"><strong>{coverage?.covered ?? 0}</strong><span>已覆盖需求</span></div>
        <div className="kind-count"><strong>{coverage?.assumptionOnly ?? 0}</strong><span>仅假设支撑</span></div>
        <div className="kind-count"><strong>{coverage?.uncovered ?? 0}</strong><span>未覆盖</span></div>
      </div>

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">DEPENDENCY-ORDERED TASKS</p>
                <h2>生成任务</h2>
              </div>
              <span className="muted">规则、权限 → 表单 → 流程 → 视图</span>
            </div>
            <div className="generation-tasks">
              {plan.tasks.map((task) => <TaskRow key={task.id} task={task} />)}
            </div>
            {plan.status === "queued" && <RunGenerationButton planId={plan.id} />}
            {plan.status === "failed" && (
              <div className="notice warn">生成失败。查看任务错误；修复后需要新建计划（不会覆盖已有工件）。</div>
            )}
            {plan.status === "cancelled" && <div className="notice warn">计划已取消。已完成的工件保留。</div>}
            {plan.status === "completed" && (
              <p className="form-success">全部生成任务完成。工件已写入项目，可在低代码工作台查看。</p>
            )}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">REQUIREMENT COVERAGE</p>
                <h2>需求—工件—依据</h2>
              </div>
              <span className="muted">{coverage?.total ?? 0} 条验收需求</span>
            </div>
            {!coverage || coverage.requirements.length === 0 ? (
              <div className="empty">暂无验收需求可计算覆盖。请在 AppSpec.acceptance 添加 requirementRef。</div>
            ) : (
              <div className="coverage-list">
                {coverage.requirements.map((requirement) => (
                  <article className="coverage-card" key={requirement.requirementRef}>
                    <header>
                      <div>
                        <code>{requirement.requirementRef}</code>
                        <span className="pill subtle">{requirement.priority}</span>
                      </div>
                      <span className={`status status-${requirement.status}`}>
                        {requirement.status === "covered" ? "已覆盖" : requirement.status === "assumption_only" ? "仅假设支撑" : "未覆盖"}
                      </span>
                    </header>
                    <p>{requirement.statement}</p>
                    <details>
                      <summary>{requirement.evidence.length} 条 provenance 证据</summary>
                      <ul className="evidence-list">
                        {requirement.evidence.slice(0, 40).map((evidence) => (
                          <li key={`${evidence.artifactKey}-${evidence.pointer}`}>
                            <code>{evidence.artifactKey}</code>
                            <span>{evidence.pointer}</span>
                            <em>{evidence.basis}</em>
                          </li>
                        ))}
                      </ul>
                    </details>
                  </article>
                ))}
              </div>
            )}
            <p className="fineprint">
              覆盖来自已生成工件的 provenance.requirementRefs；未覆盖和仅假设支撑都会显式列出。
              这是生成计划内的覆盖，不是 G0–G4 发布资格报告。
            </p>
          </div>
        </div>

        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">PLAN</p>
            <h2>计划信息</h2>
            <p className="fineprint">plan id {plan.id}</p>
            <p className="fineprint">appSpec v{plan.appSpecVersionNo} · createdAt {fmtDate(plan.createdAt)}</p>
            {appSpecResult.data && (
              <p><Link className="btn secondary" href={`/requirements/${appSpecResult.data.requirementId}`}>← 返回需求与 AppSpec</Link></p>
            )}
            <p className="fineprint">需要已确认的 AppSpec；草稿不能生成。</p>
          </div>

          <div className="panel">
            <p className="eyebrow">PROVENANCE</p>
            <h2>来源怎么读</h2>
            <ul className="security-notes">
              <li><code>requirementRefs</code>：指向 AppSpec.acceptance 的需求引用。</li>
              <li><code>basis</code>：explicit / inferred / assumption。</li>
              <li>字段、节点、规则行、视图列和授权 grant 都带 provenance。</li>
              <li>计划重跑是幂等的：同 digest 工件复用，绝不覆盖不同内容的同名工件。</li>
            </ul>
          </div>
        </aside>
      </section>
    </>
  );
}

function TaskRow({ task }: { task: GenerationTask }) {
  return (
    <article className="generation-task">
      <div className="task-order">{task.taskNo}</div>
      <div>
        <header>
          <h3>{KIND_LABEL[task.artifactKind] ?? task.artifactKind}</h3>
          <span className={`status status-${task.status}`}>{STATUS_LABEL[task.status] ?? task.status}</span>
        </header>
        <p>{task.expectedArtifactKey}</p>
        <div className="task-deps">
          {task.dependsOn.length === 0
            ? <span className="pill subtle">无前置依赖</span>
            : task.dependsOn.map((dep) => <span className="pill subtle" key={dep}>依赖 {dep}</span>)}
          {task.artifactId && (
            <a className="text-link" href={`/api/artifacts/${task.artifactId}`} target="_blank" rel="noreferrer">产物 JSON ↗</a>
          )}
        </div>
        {task.message && <p className="form-error">{task.message}</p>}
        <p className="fineprint">输入：{task.inputRefs.join(" · ")}</p>
      </div>
    </article>
  );
}
