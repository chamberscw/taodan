import Link from "next/link";
import { notFound } from "next/navigation";
import { ViewDesigner } from "@/components/ViewDesigner";
import { ViewRuntimePreview, type RuntimePreviewRow } from "@/components/ViewRuntimePreview";
import { fmtDate } from "@/lib/format";
import { loadDoneTasks, loadMyApplications, loadOpenTasks } from "@/lib/my-applications";
import { readJson } from "@/lib/server-api";
import type { ArtifactDetail, ArtifactSummary, DesignerViewDocument, FieldOption, Page, Project, RoleFieldAccess, RoleOption } from "@/lib/types";
import { viewSceneFor } from "@/lib/view-slots";

export const dynamic = "force-dynamic";

type PermissionContent = { spec?: { roles?: RoleOption[]; grants?: Array<{ roleId: string; fieldRules?: Array<{ fieldRef: string; access?: string; mask?: string }> }> } };
type FormContent = { spec?: { fields?: Array<{ id: string; key: string; label: string; type: string }> } };

function mergeAccess(previous: string | undefined, next: string): string {
  if (previous === "none" || next === "none") return "none";
  if (previous === "write" || next === "write") return "write";
  return "read";
}

const INSTANCE_STATUS: Record<string, string> = {
  running: "运行中",
  completed: "已完成",
  cancelled: "已取消",
  rejected: "已驳回",
};

export default async function ViewDesignerPage({ params, searchParams }: {
  params: Promise<{ artifactId: string }>;
  searchParams: Promise<{ scene?: string | string[] }>;
}) {
  const { artifactId } = await params;
  const { scene: sceneParam } = await searchParams;
  const explicitScene = Array.isArray(sceneParam) ? sceneParam[0] : sceneParam;
  const artifactResult = await readJson<ArtifactDetail>(`/v1/artifacts/${artifactId}`);
  if (!artifactResult.data || artifactResult.data.kind !== "view") notFound();
  const artifact = artifactResult.data;
  const scene = viewSceneFor(artifact, explicitScene);
  const designerTitle = scene === "todo" ? "我的待办视图设计器"
    : scene === "my" ? "我的申请视图设计器"
      : scene === "done" ? "我的已办视图设计器" : "视图设计器";

  const [projectResult, listResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${artifact.projectId}`),
    readJson<Page<ArtifactSummary>>(`/v1/projects/${artifact.projectId}/artifacts`),
  ]);
  if (!projectResult.data) notFound();
  const projectId = artifact.projectId;
  const items = listResult.data?.items ?? [];
  const details = await Promise.all(items.filter((item) => item.kind === "form" || item.kind === "permission")
    .map((item) => readJson<ArtifactDetail>(`/v1/artifacts/${item.id}`)));
  const docs = details.flatMap((result) => result.data ? [result.data] : []);
  const fields: FieldOption[] = docs.filter((doc) => doc.kind === "form").flatMap((doc) =>
    (((doc.content as FormContent).spec?.fields ?? [])).map((field) => ({ id: field.id, key: field.key, label: field.label, type: field.type })));
  const roleMap = new Map<string, RoleOption>();
  const access: RoleFieldAccess = {};
  for (const doc of docs.filter((item) => item.kind === "permission")) {
    const spec = (doc.content as PermissionContent).spec;
    for (const role of spec?.roles ?? []) roleMap.set(role.id, role);
    for (const grant of spec?.grants ?? []) {
      const roleAccess = (access[grant.roleId] ??= {});
      for (const rule of grant.fieldRules ?? []) {
        const prev = roleAccess[rule.fieldRef];
        roleAccess[rule.fieldRef] = { access: mergeAccess(prev?.access, rule.access ?? "read"), mask: rule.mask ?? prev?.mask ?? null };
      }
    }
  }

  let previewNode: React.ReactNode = null;
  if (scene === "todo") {
    const preview = await loadOpenTasks(projectId, { page: "1" }, "page");
    const view = preview.data;
    const openLabel = view?.rowActions.find((action) => action.kind === "openDetail")?.label ?? "处理待办";
    const rows: RuntimePreviewRow[] = (view?.rows ?? []).slice(0, 5).map((row) => ({
      key: row.taskId,
      title: row.title,
      subtitle: `${row.processName} · ${row.nodeId}`,
      href: `/tasks/${row.taskId}`,
      statusLabel: "待处理",
      timeText: fmtDate(row.dueAt),
      overdue: row.overdue,
      values: row.values,
      maskedFields: row.maskedFields,
      actionLabel: openLabel,
    }));
    previewNode = (
      <ViewRuntimePreview
        title="我的待办 · 当前已生效运行预览"
        firstColumnLabel="待办事项"
        timeColumnLabel="截止时间"
        sourceLabel={`/runtime-views/open-tasks（生效视图 ${view?.viewArtifactKey ?? "—"}）`}
        runtimeHref={`/projects/${projectId}/tasks?tab=todo`}
        runtimeLinkText="打开任务中心待办 tab"
        columns={view?.columns ?? []}
        rows={rows}
        total={view?.total ?? null}
        error={view ? null : preview.error ?? "RUNTIME_VIEW_NOT_FOUND"}
        hiddenFields={view?.hiddenFields ?? []}
      />
    );
  } else if (scene === "my") {
    const preview = await loadMyApplications(projectId, { page: "1" }, "page");
    const view = preview.data;
    const rows: RuntimePreviewRow[] = (view?.rows ?? []).slice(0, 5).map((row) => ({
      key: row.instanceId,
      title: row.processName,
      subtitle: `${row.processKey}${row.currentNodeId ? ` · ${row.currentNodeId}` : ""}`,
      href: `/instances/${row.instanceId}`,
      statusLabel: INSTANCE_STATUS[row.status] ?? row.status,
      timeText: fmtDate(row.startedAt),
      values: row.values,
      maskedFields: row.maskedFields,
      actionLabel: "打开申请",
    }));
    previewNode = (
      <ViewRuntimePreview
        title="我的申请 · 当前已生效运行预览"
        firstColumnLabel="申请"
        timeColumnLabel="发起时间"
        sourceLabel={`/runtime-views/my-applications（生效视图 ${view?.viewArtifactKey ?? "—"}）`}
        runtimeHref={`/projects/${projectId}/tasks?tab=mine`}
        runtimeLinkText="打开任务中心我的申请 tab"
        columns={view?.columns ?? []}
        rows={rows}
        total={view?.total ?? null}
        error={view ? null : preview.error ?? "RUNTIME_VIEW_NOT_FOUND"}
        hiddenFields={view?.hiddenFields ?? []}
      />
    );
  } else if (scene === "done") {
    const preview = await loadDoneTasks(projectId, { page: "1" }, "page");
    const view = preview.data;
    const openLabel = view?.rowActions.find((action) => action.kind === "openDetail")?.label ?? "查看详情";
    const rows: RuntimePreviewRow[] = (view?.rows ?? []).slice(0, 5).map((row) => ({
      key: row.taskId,
      title: row.title,
      subtitle: `${row.processName} · ${row.nodeId}`,
      href: `/instances/${row.instanceId}`,
      statusLabel: row.decision === "approved" ? "已同意" : row.decision === "rejected" ? "已驳回" : row.status === "completed" ? "已完成" : "已办理",
      statusClass: row.decision === "rejected" || row.status === "rejected" ? "rejected" : "completed",
      timeText: fmtDate(row.completedAt),
      values: row.values,
      maskedFields: row.maskedFields,
      actionLabel: openLabel,
    }));
    previewNode = (
      <ViewRuntimePreview
        title="我的已办 · 当前已生效运行预览"
        firstColumnLabel="已办事项"
        timeColumnLabel="办理时间"
        sourceLabel={`/runtime-views/done-tasks（生效视图 ${view?.viewArtifactKey ?? "—"}）`}
        runtimeHref={`/projects/${projectId}/studio`}
        runtimeLinkText="返回低代码工作台"
        columns={view?.columns ?? []}
        rows={rows}
        total={view?.total ?? null}
        error={view ? null : preview.error ?? "RUNTIME_VIEW_NOT_FOUND"}
        hiddenFields={view?.hiddenFields ?? []}
      />
    );
  }

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${projectId}`}>{projectResult.data.name}</Link><span>/</span>
        <Link href={`/projects/${projectId}/studio`}>低代码工作台</Link><span>/</span>
        <span>{designerTitle}</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">{scene === "todo" ? "MY TODO VIEW DESIGNER" : scene === "my" ? "MY APPLICATIONS VIEW DESIGNER" : scene === "done" ? "MY DONE VIEW DESIGNER" : "VIEW DESIGNER · FR-03-03"}</p>
          <h1>{designerTitle}</h1>
          <p className="lede">
            {scene === "todo"
              ? "配置任务中心「待办任务」tab 的列、筛选、排序、行操作与角色绑定；列值取自待办对应实例的表单数据，角色预览按 PermissionPolicy 标记脱敏或越权列。"
              : scene === "my"
                ? "配置「我的申请」列表的列、筛选、排序、行操作与角色绑定；角色预览按 PermissionPolicy 的字段规则标记脱敏或越权列。"
                : scene === "done"
                  ? "配置「我的已办」列表（当前身份已办理同意或驳回的任务）的列、筛选、排序、行操作与角色绑定；未配置排序时默认按办理时间倒序。"
                  : "调整列、筛选、排序、行操作与角色绑定；角色预览按 PermissionPolicy 的字段规则标记脱敏或越权列，越权配置会阻止保存。"}
          </p>
        </div>
        <div className="stat-card">
          <span>当前工件</span>
          <strong className="stat-status">{artifact.artifactKey}</strong>
          <small>rev {artifact.revisionNo} · {artifact.digest.slice(0, 12)}…</small>
          <div style={{ marginTop: 8 }}>
            <Link className="text-link" href={scene === "todo" ? `/projects/${projectId}/tasks?tab=todo` : scene === "my" ? `/projects/${projectId}/tasks?tab=mine` : `/projects/${projectId}/studio`}>
              {scene === "done" || scene === "generic" ? "返回低代码工作台 →" : "去任务中心看效果 →"}
            </Link>
          </div>
        </div>
      </section>
      <ViewDesigner artifactId={artifact.id} projectId={projectId} baseRevision={projectResult.data.draftRevision}
                    revisionNo={artifact.revisionNo} initialContent={artifact.content as unknown as DesignerViewDocument}
                    fields={fields} roles={[...roleMap.values()]} roleFieldAccess={access} scene={scene} />
      {previewNode}
    </>
  );
}
