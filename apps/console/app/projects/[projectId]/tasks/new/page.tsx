import Link from "next/link";
import { StartTaskForm, type StartFormField } from "@/components/StartTaskForm";
import { readJson } from "@/lib/server-api";

export const dynamic = "force-dynamic";

type StartableProcess = {
  processKey: string;
  name: string;
  releaseId?: string | null;
  releaseVersion?: number | null;
  startNodeId?: string | null;
  firstTaskNodeId?: string | null;
  firstTaskTitle?: string | null;
  formRef?: string | null;
  form?: { spec?: { title?: string; fields?: StartFormField[] } } | null;
  assigneeRoleId?: string | null;
};

export default async function NewTaskPage({
  params,
  searchParams,
}: {
  params: Promise<{ projectId: string }>;
  searchParams: Promise<{ processKey?: string; source?: string }>;
}) {
  const { projectId } = await params;
  const { processKey, source } = await searchParams;
  const definitionSource: "accepted" | "release" = source === "release" ? "release" : "accepted";
  const query = `?definitionSource=${definitionSource}`;
  const result = await readJson<StartableProcess[]>(`/v1/projects/${projectId}/runtime-processes${query}`);
  const processes = result.data ?? [];
  const process = (processKey ? processes.find((item) => item.processKey === processKey) : processes[0]) ?? null;
  const fields = process?.form?.spec?.fields ?? [];
  const sourceHref = (next: "accepted" | "release") =>
    `/projects/${projectId}/tasks/new?source=${next}${process?.processKey ? `&processKey=${encodeURIComponent(process.processKey)}` : ""}`;

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${projectId}/tasks`}>任务中心</Link><span>/</span>
        <span>发起任务</span>
      </div>
      {result.error && <div className="notice warn">发起流程接口不可用：{result.error}</div>}
      <section className="project-head">
        <div>
          <p className="eyebrow">RUNTIME · START TASK</p>
          <h1>{process ? process.name : "发起任务"}</h1>
          <p className="lede">
            {process ? (
              <>
                流程 <code>{process.processKey}</code> ·{" "}
                {definitionSource === "accepted"
                  ? "当前设计参数（发起时锁定快照）"
                  : process.releaseVersion != null
                    ? `发布版本 v${process.releaseVersion}`
                    : "当前已接受工件（未绑定发布版本）"}
                {process.firstTaskTitle ? ` · 首位处理：${process.firstTaskTitle}` : ""}
                {process.assigneeRoleId ? `（${process.assigneeRoleId}）` : ""}
              </>
            ) : (
              "当前没有找到可发起的流程。项目需要已有生成或接受的流程定义（含开始事件与首个用户任务）。"
            )}
          </p>
          <div className="hero-meta">
            <Link className={`btn ${definitionSource === "accepted" ? "primary" : "secondary"}`} href={sourceHref("accepted")}>
              当前设计参数（默认）
            </Link>
            <Link className={`btn ${definitionSource === "release" ? "primary" : "secondary"}`} href={sourceHref("release")}>
              生产发布版本
            </Link>
            <Link className="btn secondary" href={`/projects/${projectId}/tasks`}>返回任务中心 →</Link>
          </div>
        </div>
        {process && (
          <div className="stat-card">
            <span>发起表单</span>
            <strong>{fields.length}</strong>
            <small>{definitionSource === "accepted" ? "字段来自当前已接受 FormDef" : "字段来自发布快照 FormDef"}</small>
          </div>
        )}
      </section>
      {!process ? (
        <div className="panel">
          <div className="empty">
            {processes.length === 0
              ? "当前项目没有可发起的流程（尚未生成流程定义，或流程缺少开始事件/首个用户任务）。"
              : `未找到流程 ${processKey ?? ""}，请从任务中心重新选择。`}
          </div>
        </div>
      ) : (
        <>
          {definitionSource === "accepted" && process.releaseVersion != null && (
            <p className="fineprint">项目存在生产发布 v{process.releaseVersion}，但本次按当前设计器已接受的参数发起，并在发起时锁定流程快照。</p>
          )}
          <section className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">START FORM</p>
                <h2>{process.form?.spec?.title ?? "发起表单"}</h2>
              </div>
              <span className="muted">提交后按流程设计参数创建实例并分配首位处理人</span>
            </div>
            <StartTaskForm
              projectId={projectId}
              processKey={process.processKey}
              fields={fields}
              definitionSource={definitionSource}
            />
          </section>
        </>
      )}
    </>
  );
}
