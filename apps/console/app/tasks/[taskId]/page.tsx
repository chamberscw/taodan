import Link from "next/link";
import { notFound } from "next/navigation";
import { TaskActionPanel, type RuntimeField } from "@/components/TaskActionPanel";
import { fmtDate, shortHash } from "@/lib/format";
import { groupProgressLabel } from "@/lib/process-approval";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";

const TASK_STATUS: Record<string, string> = { open: "待处理", completed: "已同意", rejected: "已驳回", cancelled: "已取消" };
const INSTANCE_STATUS: Record<string, string> = { running: "运行中", completed: "已完成", cancelled: "已取消" };

type FormField = { id: string; key: string; label: string; type: string; required?: boolean; options?: { value: string; label?: string; disabled?: boolean }[] };
type FormState = { fieldId: string; fieldKey: string; visible: boolean; readOnly: boolean; required: boolean; errors: string[] };
type TaskDetail = {
  task: { id: string; projectId: string; instanceId: string; nodeId: string; title: string; status: string; decision?: string | null; dueAt?: string | null; overdue: boolean; assigneeKind: string; assigneeRoleId?: string | null; assigneeUserId?: string | null; groupId?: string | null; approvalMode?: string | null; approvedCount?: number | null; totalTasks?: number | null };
  instanceId: string; instanceStatus: string; initiatorId?: string | null; data?: Record<string, unknown> | null; variables?: Record<string, unknown> | null;
  form?: { spec?: { fields?: FormField[] } } | null; formState?: { valid: boolean; fields: FormState[] } | null; allowedActions: string[]; canWithdraw: boolean;
};

export default async function TaskPage({ params }: { params: Promise<{ taskId: string }> }) {
  const { taskId } = await params;
  const result = await readJson<TaskDetail>(`/v1/tasks/${taskId}`);
  if (!result.data) notFound();
  const detail = result.data;
  const groupProgress = groupProgressLabel(detail.task.approvalMode, detail.task.approvedCount, detail.task.totalTasks);
  const stateByKey = new Map((detail.formState?.fields ?? []).map((f) => [f.fieldKey, f]));
  const fields: RuntimeField[] = (detail.form?.spec?.fields ?? []).map((f) => {
    const state = stateByKey.get(f.key);
    return { id: f.id, key: f.key, label: f.label, type: f.type, required: state?.required ?? !!f.required, readOnly: state?.readOnly ?? false, visible: state?.visible ?? true, options: f.options, errors: state?.errors ?? [] };
  });
  const initialValues = Object.fromEntries(fields.map((f) => [f.key, detail.data?.[f.key] == null ? "" : String(detail.data[f.key])]));
  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${detail.task.projectId}/tasks`}>任务中心</Link><span>/</span><span>{detail.task.title}</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">RUNTIME TASK · {shortHash(detail.task.id)}</p>
          <h1>{detail.task.title}</h1>
          <p className="lede">实例 <Link href={`/instances/${detail.task.instanceId}`}>{shortHash(detail.task.instanceId)}</Link> · 节点 {detail.task.nodeId} · 参数按实例发起时锁定的流程快照执行。</p>
          <div className="hero-meta"><span className="pill">状态 {TASK_STATUS[detail.task.status] ?? detail.task.status}</span><span className="pill">实例 {INSTANCE_STATUS[detail.instanceStatus] ?? detail.instanceStatus}</span>{groupProgress && <span className="pill subtle">{groupProgress}</span>}{detail.task.overdue && <span className="pill overdue">已逾期</span>}<span className="pill subtle">截止 {fmtDate(detail.task.dueAt)}</span></div>
        </div>
        <div className="stat-card"><span>当前处理分配</span><strong className="task-role">{detail.task.assigneeKind === "role" ? "应用角色" : detail.task.assigneeKind === "initiator" ? "发起人" : "指定用户"}</strong><small>{detail.task.assigneeKind === "role" ? detail.task.assigneeRoleId : detail.task.assigneeKind === "initiator" ? "发起人本人" : detail.task.assigneeUserId}</small></div>
      </section>
      {result.error && <div className="notice warn">任务接口不可用：{result.error}</div>}
      {detail.formState && !detail.formState.valid && <div className="notice warn">表单还有校验问题，修正后才能同意。</div>}
      <section className="two-column">
        <div className="panel">
          <div className="section-head"><div><p className="eyebrow">TASK FORM</p><h2>当前任务表单</h2></div><span className="muted">字段可见性与必填由实例绑定的表单和规则共同决定</span></div>
          {!detail.form && <p className="fineprint">该节点未绑定 FormDef（无表单参数），可直接填写处理意见并执行同意 / 驳回 / 转交。</p>}
          <TaskActionPanel taskId={detail.task.id} projectId={detail.task.projectId} instanceId={detail.task.instanceId} allowed={detail.allowedActions} fields={fields} initialValues={initialValues} canWithdraw={detail.canWithdraw} />
        </div>
        <aside className="stack">
          <div className="panel"><p className="eyebrow">INSTANCE CONTEXT</p><h2>流程上下文</h2><p className="fineprint">发起人：<code>{detail.initiatorId ?? "—"}</code></p><pre className="runtime-json">{JSON.stringify({ variables: detail.variables ?? {}, data: detail.data ?? {} }, null, 2)}</pre></div>
          <div className="panel"><p className="eyebrow">NAVIGATION</p><Link className="btn secondary" href={`/projects/${detail.task.projectId}/tasks`}>返回任务中心 →</Link></div>
        </aside>
      </section>
    </>
  );
}
