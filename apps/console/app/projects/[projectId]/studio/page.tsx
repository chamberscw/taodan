import Link from "next/link";
import { notFound } from "next/navigation";
import { DoneViewScaffoldButton } from "@/components/DoneViewScaffoldButton";
import { FormTrial } from "@/components/FormTrial";
import { PermissionTrial } from "@/components/PermissionTrial";
import { ProcessTrial } from "@/components/ProcessTrial";
import { RuleTrial } from "@/components/RuleTrial";
import { shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import { resolveDoneViewSlot, resolveMyViewSlot, resolveTodoViewSlot, viewSpecOf } from "@/lib/view-slots";
import type {
  ArtifactDetail,
  FormSpec,
  Page,
  PermissionSpec,
  ProcessSpec,
  Project,
  RuleSpec,
} from "@/lib/types";

export const dynamic = "force-dynamic";

function specOf<T>(artifact: ArtifactDetail | undefined): T | null {
  const spec = artifact?.content.spec;
  return spec && typeof spec === "object" ? (spec as T) : null;
}

const KIND_LABELS: Record<string, string> = {
  form: "表单",
  process: "流程",
  rule: "规则",
  view: "视图",
  permission: "权限",
  testcase: "用例",
};

export default async function LowcodeStudioPage({ params }:
  { params: Promise<{ projectId: string }> }) {
  const { projectId } = await params;
  const [projectResult, artifactResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<Page<{ id: string; kind: string; artifactKey: string; revisionNo?: number }>>(
      `/v1/projects/${projectId}/artifacts`),
  ]);
  if (!projectResult.data) notFound();

  const summaries = artifactResult.data?.items ?? [];
  const detailResults = await Promise.all(
    summaries.map((artifact) => readJson<ArtifactDetail>(`/v1/artifacts/${artifact.id}`)));
  const details = detailResults.flatMap((result) => result.data ? [result.data] : []);
  const first = (kind: string) => details.find((artifact) => artifact.kind === kind);

  const formArtifact = first("form");
  const formSpec = specOf<FormSpec>(formArtifact);
  const ruleArtifact = first("rule");
  const ruleSpec = specOf<RuleSpec>(ruleArtifact);
  const processArtifact = first("process");
  const processSpec = specOf<ProcessSpec>(processArtifact);
  const permissionArtifact = first("permission");
  const permissionSpec = specOf<PermissionSpec>(permissionArtifact);
  const views = details.filter((artifact) => artifact.kind === "view");
  const myViewArtifact = resolveMyViewSlot(views);
  const todoViewArtifact = resolveTodoViewSlot(views);
  const doneViewArtifact = resolveDoneViewSlot(views);
  const otherViews = views.filter((view) => view.id !== myViewArtifact?.id
    && view.id !== todoViewArtifact?.id && view.id !== doneViewArtifact?.id);

  const counts = Object.fromEntries(Object.keys(KIND_LABELS).map((kind) =>
    [kind, details.filter((artifact) => artifact.kind === kind).length]));

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <span>低代码工作台</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">LOW-CODE WORKBENCH · PREVIEW</p>
          <h1>少写页面，多跑语义。</h1>
          <p className="lede">
            这里直接读取已接受工件：表单可见 / 必填 / 校验、决策表、互斥网关图与字段级权限，
            都由同一份 lowcode IR 驱动。没有脚本，没有任意 SQL。
          </p>
        </div>
      </section>

      <div className="kind-strip">
        {Object.entries(KIND_LABELS).map(([kind, label]) => (
          <div className="kind-count" key={kind}>
            <strong>{counts[kind] ?? 0}</strong>
            <span>{label}</span>
          </div>
        ))}
      </div>

      {details.length === 0 && (
        <div className="notice warn">
          还没有低代码工件。请先加载 demo seed，或通过 ChangeSet / SQL 导入 FormDef 等工件。
        </div>
      )}

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">FORMDEF RUNTIME</p>
                <h2>{formSpec?.title ?? "表单试运行"}</h2>
              </div>
              {formArtifact && (
                <div className="trial-tools">
                  <span className="pill subtle">{formArtifact.artifactKey} · rev {formArtifact.revisionNo}</span>
                  <Link className="text-link" href={`/designer/forms/${formArtifact.id}`}>打开表单设计器 →</Link>
                </div>
              )}
            </div>
            {formArtifact && formSpec ? (
              <FormTrial artifactId={formArtifact.id} spec={formSpec} />
            ) : (
              <div className="empty">还没有可试运行的 FormDef。</div>
            )}
            <p className="fineprint">
              visibleWhen / readOnlyWhen / requiredWhen 由 ConditionExpr 计算；打开字段时会重新校验。
              这里的 roleIds 只是设计态模拟输入，不是生产权限来源。
            </p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">RULESET · DECISION TABLE</p>
                <h2>{ruleSpec?.name ?? "规则试运行"}</h2>
              </div>
              {ruleArtifact && (
                <div className="trial-tools">
                  <span className="pill subtle">{ruleArtifact.artifactKey}</span>
                  <Link className="text-link" href={`/designer/rules/${ruleArtifact.id}`}>打开规则编辑器 →</Link>
                </div>
              )}
            </div>
            {ruleArtifact && ruleSpec ? (
              <RuleTrial artifactId={ruleArtifact.id} spec={ruleSpec} />
            ) : (
              <div className="empty">还没有可试运行的 RuleSet。</div>
            )}
          </div>

          <section className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">VIEWDEF DESIGNERS · ROLE-AWARE PROJECTION</p>
                <h2>视图设计器</h2>
              </div>
              <span className="pill subtle">{views.length} 个视图工件</span>
            </div>
            <div className="view-designer-cards">
              <div className="view-designer-card">
                <div className="view-designer-card-head">
                  <p className="eyebrow">MY APPLICATIONS VIEW</p>
                  <h3>我的申请视图设计器</h3>
                </div>
                {myViewArtifact ? (() => {
                  const spec = viewSpecOf(myViewArtifact.content);
                  const cols = (spec.columns ?? []) as Array<{ fieldRef?: string; label?: string }>;
                  return (
                    <>
                      <p className="view-designer-card-desc">驱动任务中心「我的申请」tab 与独立页面，展示当前身份发起的流程实例。</p>
                      <div className="view-designer-card-meta">
                        <span className="pill subtle">{myViewArtifact.artifactKey} · rev {myViewArtifact.revisionNo}</span>
                        <span className="pill subtle">kind {spec.kind ?? "—"}</span>
                        <span className="view-designer-card-title">{spec.title ?? "未命名视图"}</span>
                      </div>
                      {cols.length > 0 && (
                        <div className="view-column-tags">
                          {cols.slice(0, 8).map((col, index) => <span key={col.fieldRef ?? index}>{col.label ?? col.fieldRef}</span>)}
                          {cols.length > 8 && <span>+{cols.length - 8} 列</span>}
                        </div>
                      )}
                      <p className="fineprint">共 {cols.length} 列 · 筛选 {spec.filters?.length ?? 0} · 排序 {spec.sort?.length ?? 0} · 行操作 {spec.rowActions?.length ?? 0} · 角色绑定 {spec.roleBindings?.length ?? 0}</p>
                      <div className="view-designer-card-actions">
                        <Link className="btn primary" href={`/designer/views/${myViewArtifact.id}?scene=my`}>打开我的申请视图设计器 →</Link>
                        <Link className="text-link" href={`/projects/${projectId}/tasks?tab=mine`}>查看运行效果 →</Link>
                      </div>
                    </>
                  );
                })() : (
                  <div className="empty">项目还没有「我的申请」（.my）视图工件。</div>
                )}
              </div>

              <div className="view-designer-card todo">
                <div className="view-designer-card-head">
                  <p className="eyebrow">MY TODO VIEW · WORKBENCH</p>
                  <h3>我的待办视图设计器</h3>
                </div>
                {todoViewArtifact ? (() => {
                  const spec = viewSpecOf(todoViewArtifact.content);
                  const cols = (spec.columns ?? []) as Array<{ fieldRef?: string; label?: string }>;
                  return (
                    <>
                      <p className="view-designer-card-desc">驱动任务中心「待办任务」tab：展示当前身份可处理的待办（分配给我或我持有的应用角色），点击行进入待办处理页，每页最多 10 条。</p>
                      <div className="view-designer-card-meta">
                        <span className="pill subtle">{todoViewArtifact.artifactKey} · rev {todoViewArtifact.revisionNo}</span>
                        <span className="pill subtle">kind {spec.kind ?? "—"}</span>
                        <span className="view-designer-card-title">{spec.title ?? "未命名视图"}</span>
                      </div>
                      {cols.length > 0 && (
                        <div className="view-column-tags">
                          {cols.slice(0, 8).map((col, index) => <span key={col.fieldRef ?? index}>{col.label ?? col.fieldRef}</span>)}
                          {cols.length > 8 && <span>+{cols.length - 8} 列</span>}
                        </div>
                      )}
                      <p className="fineprint">共 {cols.length} 列 · 筛选 {spec.filters?.length ?? 0} · 排序 {spec.sort?.length ?? 0} · 行操作 {spec.rowActions?.length ?? 0} · 角色绑定 {spec.roleBindings?.length ?? 0}</p>
                      <div className="view-designer-card-actions">
                        <Link className="btn primary" href={`/designer/views/${todoViewArtifact.id}?scene=todo`}>打开我的待办视图设计器 →</Link>
                        <Link className="text-link" href={`/projects/${projectId}/tasks?tab=todo`}>查看运行效果 →</Link>
                      </div>
                    </>
                  );
                })() : (
                  <div className="empty">项目还没有「待我审批 / 我的待办」（.todo 或标题含待办）视图工件。</div>
                )}
              </div>
              <div className="view-designer-card done">
                <div className="view-designer-card-head">
                  <p className="eyebrow">MY DONE VIEW</p>
                  <h3>我的已办视图设计器</h3>
                </div>
                {doneViewArtifact ? (() => {
                  const spec = viewSpecOf(doneViewArtifact.content);
                  const cols = (spec.columns ?? []) as Array<{ fieldRef?: string; label?: string }>;
                  return (
                    <>
                      <p className="view-designer-card-desc">展示「我的已办」列表的视图参数：数据为当前身份已办理（同意 / 驳回）的任务，默认按办理时间倒序，可配置视图列、筛选与排序。</p>
                      <div className="view-designer-card-meta">
                        <span className="pill subtle">{doneViewArtifact.artifactKey} · rev {doneViewArtifact.revisionNo}</span>
                        <span className="pill subtle">kind {spec.kind ?? "—"}</span>
                        <span className="view-designer-card-title">{spec.title ?? "未命名视图"}</span>
                      </div>
                      {cols.length > 0 && (
                        <div className="view-column-tags">
                          {cols.slice(0, 8).map((col, index) => <span key={col.fieldRef ?? index}>{col.label ?? col.fieldRef}</span>)}
                          {cols.length > 8 && <span>+{cols.length - 8} 列</span>}
                        </div>
                      )}
                      <p className="fineprint">共 {cols.length} 列 · 筛选 {spec.filters?.length ?? 0} · 排序 {spec.sort?.length ?? 0} · 行操作 {spec.rowActions?.length ?? 0} · 角色绑定 {spec.roleBindings?.length ?? 0}</p>
                      <div className="view-designer-card-actions">
                        <Link className="btn primary" href={`/designer/views/${doneViewArtifact.id}?scene=done`}>打开我的已办视图设计器 →</Link>
                        <Link className="text-link" href={`/projects/${projectId}/tasks?tab=done`}>查询运行效果 →</Link>
                      </div>
                    </>
                  );
                })() : (
                  <>
                    <p className="view-designer-card-desc">展示「我的已办」列表的视图参数：数据为当前身份已办理（同意 / 驳回）的任务，按办理时间倒序。</p>
                    <div className="view-designer-card-actions">
                      <DoneViewScaffoldButton projectId={projectId} />
                    </div>
                    <p className="fineprint">首次点击会按现有表单字段、角色绑定与权限规则生成默认 .done 视图工件（不覆盖已有视图），随后直接进入设计器修改。</p>
                  </>
                )}
              </div>
            </div>
            {otherViews.length > 0 && (
              <div className="view-other-list">
                {otherViews.map((view) => {
                  const spec = viewSpecOf(view.content);
                  return (
                    <div className="view-other-row" key={view.id}>
                      <div>
                        <strong>{spec.title ?? view.artifactKey}</strong>
                        <span className="pill subtle">{view.artifactKey} · kind {spec.kind ?? "—"} · {(spec.columns ?? []).length} 列</span>
                      </div>
                      <Link className="text-link" href={`/designer/views/${view.id}`}>打开视图设计器 →</Link>
                    </div>
                  );
                })}
              </div>
            )}
            <p className="fineprint">列、筛选、排序与行操作来自视图工件；列可见性与脱敏按角色绑定的 PermissionPolicy 字段规则执行，修改需提交候选变更并通过 H2 审核后生效。</p>
          </section>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">PROCESSDEF GRAPH · STATIC VALIDATION</p>
                <h2>{processSpec?.processKey ?? "流程校验"}</h2>
              </div>
              {processArtifact && (
                <div className="trial-tools">
                  <span className="pill subtle">{processArtifact.artifactKey}</span>
                  <Link className="text-link" href={`/designer/processes/${processArtifact.id}`}>打开流程设计器 →</Link>
                </div>
              )}
            </div>
            {processArtifact && processSpec ? (
              <ProcessTrial artifactId={processArtifact.id} spec={processSpec} />
            ) : (
              <div className="empty">还没有可校验的 ProcessDef。</div>
            )}
            <p className="fineprint">
              当前只做 G0/G1 结构检查：节点类型、可达性、默认分支、timer、formRef。
              BPMN 执行与 Flowable 引擎仍不在这一阶段。
            </p>
          </div>
        </div>

        <aside className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">PERMISSION POLICY</p>
                <h2>权限模拟</h2>
              </div>
            </div>
            {permissionArtifact && permissionSpec ? (
              <PermissionTrial artifactId={permissionArtifact.id} spec={permissionSpec} />
            ) : (
              <div className="empty">还没有可模拟的 PermissionPolicy。</div>
            )}
            <p className="fineprint">
              匹配角色 + resource + action 的 grant，再检查 rowFilter；多个 grant 的字段访问取最严格结果。
              `visibleWhen` 不是安全边界。
            </p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ACCEPTED ARTIFACTS</p>
                <h2>当前工件账本</h2>
              </div>
            </div>
            <ul className="artifact-list">
              {details.map((artifact) => (
                <li key={artifact.id}>
                  <div className="artifact-icon">{artifact.kind.slice(0, 1).toUpperCase()}</div>
                  <div className="artifact-main">
                    <strong>{artifact.artifactKey}</strong>
                    <span>{artifact.kind} · rev {artifact.revisionNo} · {shortHash(artifact.digest)}</span>
                  </div>
                  <details>
                    <summary>JSON</summary>
                    <pre className="json-preview">{JSON.stringify(artifact.content, null, 2)}</pre>
                  </details>
                </li>
              ))}
            </ul>
          </div>
        </aside>
      </section>
    </>
  );
}
