import Link from "next/link";
import { notFound } from "next/navigation";
import { WithdrawInstanceButton } from "@/components/WithdrawInstanceButton";
import { fmtDate, shortHash } from "@/lib/format";
import { instanceNodeState, reachedNodeIds } from "@/lib/instance-flow";
import { orderFlowsByFlow } from "@/lib/process-flow-geometry";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";

type InstanceView = {
  id: string; projectId: string; processKey: string; releaseId?: string | null; releaseVersion?: number | null;
  initiatorId?: string | null; currentNodeId?: string | null; status: string;
  data?: Record<string, unknown> | null; variables?: Record<string, unknown> | null;
  startedAt?: string; finishedAt?: string | null; updatedAt?: string;
};
type FormField = {
  id: string; key: string; label: string; type: string; required?: boolean;
  options?: { value: string; label?: string; disabled?: boolean }[];
};
type FormView = { formRef: string; title: string; form?: { spec?: { title?: string; fields?: FormField[] } } | null };
type TaskView = {
  id: string; nodeId: string; formRef?: string | null; title: string; assigneeKind: string;
  assigneeRoleId?: string | null; assigneeUserId?: string | null; status: string; decision?: string | null;
  dueAt?: string | null; overdue: boolean; createdAt?: string; completedAt?: string | null;
};
type ActionView = {
  id: string; taskId?: string | null; actorId: string; action: string; comment?: string | null;
  result?: unknown; createdAt: string;
};
type ProcessNode = {
  id: string; type: string; name?: string; formRef?: string | null;
  assignment?: { kind?: string; roleId?: string; userId?: string };
};
type ProcessFlow = { id: string; from: string; to: string; condition?: unknown };
type InstanceDetail = {
  instance: InstanceView; processName: string;
  process?: { spec?: { nodes?: ProcessNode[]; flows?: ProcessFlow[]; timers?: { id: string; duration: string; attachedTo?: string }[] } } | null;
  forms?: FormView[]; canWithdraw: boolean; tasks?: TaskView[]; timeline?: ActionView[];
};

const INSTANCE_STATUS: Record<string, string> = { running: "运行中", completed: "已完成", cancelled: "已取消" };
const TASK_STATUS: Record<string, string> = { open: "待处理", completed: "已同意", rejected: "已驳回", cancelled: "已取消" };
const ACTION_LABEL: Record<string, string> = { approve: "同意", reject: "驳回", transfer: "转交", withdraw: "撤回", cancel: "取消" };
const NODE_TYPE: Record<string, string> = { startEvent: "开始", endEvent: "结束", userTask: "用户任务", exclusiveGateway: "排他网关" };

function formatValue(field: FormField, value: unknown): string {
  if (value === null || value === undefined || value === "") return "—";
  if (typeof value === "boolean") return value ? "是" : "否";
  if (Array.isArray(value)) return value.length ? value.map((item) => formatValue(field, item)).join("、") : "—";
  if (typeof value === "object") return JSON.stringify(value);
  const text = String(value);
  const option = field.options?.find((item) => item.value === text);
  return option?.label ?? text;
}

function assigneeLabel(node: ProcessNode): string | null {
  const assignment = node.assignment;
  if (!assignment?.kind) return null;
  if (assignment.kind === "role") return `角色 ${assignment.roleId ?? "—"}`;
  if (assignment.kind === "initiator") return "发起人";
  if (assignment.kind === "user") return `用户 ${shortHash(assignment.userId)}`;
  return assignment.kind;
}

/** 从开始事件沿连线做广度优先排序，保证节点展示顺序与流程走向一致。 */
function orderedNodes(nodes: ProcessNode[], flows: ProcessFlow[]): ProcessNode[] {
  const start = nodes.find((node) => node.type === "startEvent") ?? nodes[0];
  const order: ProcessNode[] = [];
  const seen = new Set<string>();
  const queue = start ? [start] : [];
  while (queue.length > 0) {
    const node = queue.shift() as ProcessNode;
    if (seen.has(node.id)) continue;
    seen.add(node.id);
    order.push(node);
    for (const flow of flows) {
      if (flow.from !== node.id) continue;
      const next = nodes.find((candidate) => candidate.id === flow.to);
      if (next && !seen.has(next.id)) queue.push(next);
    }
  }
  for (const node of nodes) if (!seen.has(node.id)) order.push(node);
  return order;
}

export default async function InstanceDetailPage({ params }: { params: Promise<{ instanceId: string }> }) {
  const { instanceId } = await params;
  const result = await readJson<InstanceDetail>(`/v1/instances/${instanceId}/detail`);
  if (!result.data) notFound();
  const detail = result.data;
  const { instance } = detail;
  const forms = detail.forms ?? [];
  const tasks = detail.tasks ?? [];
  const timeline = detail.timeline ?? [];
  const nodes = detail.process?.spec?.nodes ?? [];
  const flows = detail.process?.spec?.flows ?? [];
  const timers = detail.process?.spec?.timers ?? [];
  const ordered = orderedNodes(nodes, flows);
  const tasksByNode = new Map<string, TaskView[]>();
  for (const task of tasks) tasksByNode.set(task.nodeId, [...(tasksByNode.get(task.nodeId) ?? []), task]);
  const reached = reachedNodeIds(nodes, flows, tasks, instance);
  const visibleNodes = ordered.filter((node) => reached.has(node.id));
  const hiddenNodeCount = ordered.length - visibleNodes.length;
  const visibleFlows = orderFlowsByFlow(ordered, flows.filter((flow) => reached.has(flow.from) && reached.has(flow.to)));
  const data = instance.data ?? {};
  const formKeys = new Set(forms.flatMap((view) => (view.form?.spec?.fields ?? []).map((field) => field.key)));
  const extraData = Object.entries(data).filter(([key]) => !formKeys.has(key));
  const variables = Object.entries(instance.variables ?? {});
  const nodeName = new Map(nodes.map((node) => [node.id, node.name || node.id]));

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${instance.projectId}/tasks`}>任务中心</Link><span>/</span>
        <span>{detail.processName}</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">INSTANCE · {shortHash(instance.id)}</p>
          <h1>{detail.processName}</h1>
          <p className="lede">
            流程 {instance.processKey} · {instance.releaseVersion != null ? `发布 v${instance.releaseVersion}（发布快照）` : "当前设计参数快照（未绑定发布）"}
            {" · "}发起人 <code>{shortHash(instance.initiatorId)}</code> · 发起于 {fmtDate(instance.startedAt)}
          </p>
          <div className="hero-meta">
            <span className={`status status-${instance.status}`}>{INSTANCE_STATUS[instance.status] ?? instance.status}</span>
            {instance.currentNodeId && <span className="pill subtle">当前节点 {nodeName.get(instance.currentNodeId) ?? instance.currentNodeId}</span>}
            {instance.finishedAt && <span className="pill subtle">结束于 {fmtDate(instance.finishedAt)}</span>}
            {detail.canWithdraw && <WithdrawInstanceButton instanceId={instance.id} />}
            <Link className="btn secondary" href={`/projects/${instance.projectId}/tasks`}>返回任务中心 →</Link>
          </div>
        </div>
        <div className="stat-card">
          <span>处理进度</span>
          <strong>{tasks.filter((task) => task.status === "completed").length}/{tasks.length}</strong>
          <small>任务 {tasks.length} 个 · 流转记录 {timeline.length} 条</small>
        </div>
      </section>
      {result.error && <div className="notice warn">实例接口不可用：{result.error}</div>}
      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div><p className="eyebrow">FORM DATA</p><h2>表单信息</h2></div>
              <span className="muted">{forms.length} 张表单 · 按实例绑定的流程版本解析</span>
            </div>
            {forms.length === 0 && extraData.length === 0 ? (
              <div className="empty">该实例没有可解析的表单定义或提交数据。</div>
            ) : (
              <div className="stack">
                {forms.map((view) => {
                  const fields = view.form?.spec?.fields ?? [];
                  return (
                    <div key={view.formRef}>
                      <div className="approval-row-head">
                        <strong>{view.title}</strong>
                        <code>{view.formRef}</code>
                      </div>
                      {fields.length === 0 ? (
                        <div className="empty">表单没有字段定义。</div>
                      ) : (
                        <dl className="form-data-list">
                          {fields.map((field) => (
                            <div className="form-data-row" key={field.id || field.key}>
                              <dt>{field.label || field.key}{field.required && <span className="req">*</span>}</dt>
                              <dd>{formatValue(field, data[field.key])}</dd>
                            </div>
                          ))}
                        </dl>
                      )}
                    </div>
                  );
                })}
                {extraData.length > 0 && (
                  <div>
                    <div className="approval-row-head"><strong>其他提交数据</strong><span className="muted">未在当前表单字段中定义</span></div>
                    <dl className="form-data-list">
                      {extraData.map(([key, value]) => (
                        <div className="form-data-row" key={key}>
                          <dt>{key}</dt>
                          <dd>{value === null || value === undefined || value === "" ? "—" : typeof value === "object" ? JSON.stringify(value) : String(value)}</dd>
                        </div>
                      ))}
                    </dl>
                  </div>
                )}
              </div>
            )}
          </div>
          <div className="panel">
            <div className="section-head">
              <div><p className="eyebrow">PROCESS</p><h2>流程信息</h2></div>
              <span className="muted">
                {visibleNodes.length} 个已到达节点 · {visibleFlows.length} 条连线
                {hiddenNodeCount > 0 ? ` · 已隐藏 ${hiddenNodeCount} 个未到达节点/网关` : ""}
              </span>
            </div>
            {ordered.length === 0 ? (
              <div className="empty">流程定义不可用（发布快照缺失或草稿已变更），以下仅展示实例的任务与流转记录。</div>
            ) : (
              <>
                <div className="instance-flow" aria-label="流程节点">
                  {visibleNodes.map((node, index) => {
                    const state = instanceNodeState(node, instance, tasksByNode);
                    const assignee = assigneeLabel(node);
                    return (
                      <span className="instance-flow-step" key={node.id}>
                        {index > 0 && <span className="flow-arrow" aria-hidden="true">→</span>}
                        <span className={`flow-node ${state.tone}`}>
                          <strong>{node.name || node.id}</strong>
                          <small>{NODE_TYPE[node.type] ?? node.type}{assignee ? ` · ${assignee}` : ""}{node.formRef ? ` · ${node.formRef}` : ""}</small>
                          <span className="flow-state">{state.label}</span>
                        </span>
                      </span>
                    );
                  })}
                </div>
                {visibleFlows.some((flow) => flow.condition) && (
                  <ul className="flow-edge-list">
                    {visibleFlows.map((flow) => (
                      <li key={flow.id}>
                        {nodeName.get(flow.from) ?? flow.from} → {nodeName.get(flow.to) ?? flow.to}
                        {flow.condition ? ` · 条件 ${JSON.stringify(flow.condition)}` : ""}
                      </li>
                    ))}
                  </ul>
                )}
                {timers.length > 0 && (
                  <p className="fineprint">
                    SLA 定时器：{timers.map((timer) => `${timer.id}（${timer.duration}${timer.attachedTo ? ` @ ${timer.attachedTo}` : ""}）`).join("、")}
                  </p>
                )}
              </>
            )}
            <div className="divider" />
            <p className="eyebrow">TASKS</p>
            {tasks.length === 0 ? <div className="empty">还没有生成运行任务。</div> : (
              <ul className="task-list">
                {tasks.map((task) => (
                  <li key={task.id}>
                    <Link className="task-row" href={`/tasks/${task.id}`}>
                      <div>
                        <h3>{task.title}</h3>
                        <p>
                          {task.nodeId} · {task.assigneeKind === "role" ? task.assigneeRoleId : task.assigneeKind === "initiator" ? "发起人" : task.assigneeUserId}
                          {task.completedAt ? ` · 完成于 ${fmtDate(task.completedAt)}` : task.dueAt ? ` · 截止 ${fmtDate(task.dueAt)}` : ""}
                        </p>
                      </div>
                      <div className="row-meta">
                        <span className={`status status-${task.status}`}>{TASK_STATUS[task.status] ?? task.status}</span>
                        {task.overdue && <span className="pill overdue">已逾期</span>}
                        <span className="muted">查看任务 →</span>
                      </div>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">TIMELINE</p>
            <h2>流转记录</h2>
            {timeline.length === 0 ? <div className="empty">暂无流转记录。</div> : (
              <ul className="timeline-list">
                {timeline.map((action) => (
                  <li key={action.id}>
                    <div className="timeline-head">
                      <strong>{ACTION_LABEL[action.action] ?? action.action}</strong>
                      <time className="muted">{fmtDate(action.createdAt)}</time>
                    </div>
                    <p>
                      操作人 <code>{shortHash(action.actorId)}</code>
                      {action.taskId ? ` · 任务 ${shortHash(action.taskId)}` : ""}
                      {action.comment ? ` · 意见：${action.comment}` : ""}
                    </p>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <div className="panel">
            <p className="eyebrow">CONTEXT</p>
            <h2>流程上下文</h2>
            <dl className="form-data-list">
              <div className="form-data-row"><dt>实例 ID</dt><dd><code>{instance.id}</code></dd></div>
              <div className="form-data-row"><dt>流程 Key</dt><dd>{instance.processKey}</dd></div>
              <div className="form-data-row"><dt>版本绑定</dt><dd>{instance.releaseVersion != null ? `v${instance.releaseVersion} · ${shortHash(instance.releaseId)}` : "草稿运行（未发布）"}</dd></div>
              <div className="form-data-row"><dt>发起人</dt><dd><code>{instance.initiatorId ?? "—"}</code></dd></div>
              <div className="form-data-row"><dt>当前节点</dt><dd>{instance.currentNodeId ? nodeName.get(instance.currentNodeId) ?? instance.currentNodeId : "—"}</dd></div>
              <div className="form-data-row"><dt>开始 / 结束</dt><dd>{fmtDate(instance.startedAt)} / {fmtDate(instance.finishedAt)}</dd></div>
            </dl>
            {variables.length > 0 && (
              <>
                <p className="eyebrow" style={{ marginTop: 14 }}>VARIABLES</p>
                <pre className="runtime-json">{JSON.stringify(Object.fromEntries(variables), null, 2)}</pre>
              </>
            )}
            <p className="fineprint">实例在发起时已锁定流程 / 表单 / 规则定义快照（绑定发布版本时来自发布清单，否则锁定发起时的当前已接受参数）；后续设计器修改不影响已发起实例。</p>
          </div>
        </aside>
      </section>
    </>
  );
}
