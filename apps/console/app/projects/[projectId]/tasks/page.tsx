import Link from "next/link";
import { DoneTasksPanel } from "@/components/DoneTasksPanel";
import { MyApplicationsPanel } from "@/components/MyApplicationsPanel";
import { OpenTasksPanel } from "@/components/OpenTasksPanel";
import { Pagination, pageOf, pageSlice } from "@/components/Pagination";
import { fmtDate } from "@/lib/format";
import { loadDoneTasks, loadMyApplications, loadOpenTasks, type RawSearchParams } from "@/lib/my-applications";
import { readJson } from "@/lib/server-api";
import type { Project } from "@/lib/types";

export const dynamic = "force-dynamic";

type TaskView = { id: string; overdue: boolean };
type NotificationView = { id: string; title: string; kind: string; message?: string | null; createdAt: string; taskId?: string | null };
type StartableProcess = {
  processKey: string; name: string; releaseId?: string | null; releaseVersion?: number | null;
  firstTaskNodeId?: string | null; firstTaskTitle?: string | null; assigneeRoleId?: string | null;
  assigneeKind?: string | null;
};

export default async function TaskCenterPage({
  params,
  searchParams,
}: {
  params: Promise<{ projectId: string }>;
  searchParams: Promise<RawSearchParams>;
}) {
  const { projectId } = await params;
  const rawParams = await searchParams;
  const tab = rawParams.tab === "mine" ? "mine" : rawParams.tab === "done" ? "done" : "todo";
  const started = typeof rawParams.started === "string" ? rawParams.started : undefined;
  const notificationsPageRaw = typeof rawParams.notificationsPage === "string" ? rawParams.notificationsPage : undefined;

  const paramsForTab = (target: "todo" | "done" | "mine"): RawSearchParams => {
    if (target === tab) return rawParams;
    const pageKey = target === "todo" ? "tasksPage" : target === "done" ? "donePage" : "myPage";
    const value = rawParams[pageKey];
    const page = Array.isArray(value) ? value[0] : value;
    return page ? { [pageKey]: page } : {};
  };
  const [projectResult, taskResult, notificationResult, processResult, openTasksResult, doneTasksResult, myAppsResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${projectId}`),
    readJson<TaskView[]>(`/v1/projects/${projectId}/tasks?status=open`),
    readJson<NotificationView[]>(`/v1/projects/${projectId}/notifications?unreadOnly=true`),
    readJson<StartableProcess[]>(`/v1/projects/${projectId}/runtime-processes`),
    loadOpenTasks(projectId, paramsForTab("todo"), "tasksPage"),
    loadDoneTasks(projectId, paramsForTab("done"), "donePage"),
    loadMyApplications(projectId, paramsForTab("mine"), "myPage"),
  ]);
  const tasks = taskResult.data ?? [];
  const notifications = notificationResult.data ?? [];
  const processes = processResult.data ?? [];
  const notificationsPage = pageOf(notificationsPageRaw, notifications.length);
  const pagedNotifications = pageSlice(notifications, notificationsPage);

  const basePath = `/projects/${projectId}/tasks`;
  const todoTitle = openTasksResult.data?.viewTitle?.trim() || "待办任务";
  const doneTitle = doneTasksResult.data?.viewTitle?.trim() || "我的已办";
  const mineTitle = myAppsResult.data?.viewTitle?.trim() || "我的申请";
  const commonQuery = {
    started,
    notificationsPage: notificationsPage > 1 ? String(notificationsPage) : undefined,
  };
  const sharedPaginationQuery = {
    ...commonQuery,
    tab: tab !== "todo" ? tab : undefined,
    tasksPage: openTasksResult.data && openTasksResult.data.page > 1 ? String(openTasksResult.data.page) : undefined,
    donePage: doneTasksResult.data && doneTasksResult.data.page > 1 ? String(doneTasksResult.data.page) : undefined,
    myPage: myAppsResult.data && myAppsResult.data.page > 1 ? String(myAppsResult.data.page) : undefined,
  };
  const tabHref = (target: "todo" | "done" | "mine") => {
    const ownPageKey = target === "todo" ? "tasksPage" : target === "done" ? "donePage" : "myPage";
    const sp = new URLSearchParams();
    for (const [key, value] of Object.entries(sharedPaginationQuery)) {
      if (value && key !== ownPageKey) sp.set(key, value);
    }
    sp.set("tab", target);
    return `${basePath}?${sp.toString()}`;
  };

  return (
    <>
      <div className="crumbs"><Link href="/">工作台</Link><span>/</span><Link href={`/projects/${projectId}`}>{projectResult.data?.name ?? projectId.slice(0, 8)}</Link><span>/</span><span>任务中心</span></div>
      <section className="project-head">
        <div>
          <p className="eyebrow">RUNTIME · TASKS</p>
          <h1>任务中心</h1>
          <p className="lede">
            集中处理你的待办任务、回看已办记录与查看发起的申请；支持筛选、排序与分页（每页最多 10 条），展示列与字段权限按当前角色自动适配。
          </p>
          <div className="hero-meta">
            <Link className="btn secondary" href="/login">切换身份 →</Link>
          </div>
        </div>
        <div className="stat-card"><span>我的待办</span><strong>{tasks.length}</strong><small>逾期 {tasks.filter(t => t.overdue).length}</small></div>
      </section>
      {started === "1" && (
        <div className="notice success" role="status">任务已发起，已按发布版本分配首位处理人；可切到「我的申请」tab 查看进度或撤回。</div>
      )}
      {taskResult.error && <div className="notice warn">任务接口不可用：{taskResult.error}</div>}
      <section className="panel">
        <div className="section-head">
          <div><p className="eyebrow">START A TASK</p><h2>发起任务</h2></div>
          <span className="muted">{processes.length} 个可发起流程</span>
        </div>
        {processResult.error ? (
          <div className="notice warn">发起流程接口不可用：{processResult.error}</div>
        ) : processes.length === 0 ? (
          <div className="empty">当前没有可发起的流程。项目需要已生成或已接受的流程定义（含开始事件与首个用户任务）。</div>
        ) : (
          <ul className="task-list">
            {processes.map((process) => (
              <li key={process.processKey}>
                <div className="task-row">
                  <div>
                    <h3>{process.name}</h3>
                    <p>
                      {process.processKey} · {process.releaseVersion != null ? `v${process.releaseVersion}` : "草稿运行（未发布）"}
                      {process.firstTaskTitle ? ` · 首位处理：${process.firstTaskTitle}` : ""}
                      {process.assigneeRoleId ? `（${process.assigneeRoleId}）` : process.assigneeKind === "initiator" ? "（发起人）" : ""}
                    </p>
                  </div>
                  <div className="row-meta">
                    <Link className="btn tiny" href={`/projects/${projectId}/tasks/new?processKey=${encodeURIComponent(process.processKey)}`}>发起任务 →</Link>
                  </div>
                </div>
              </li>
            ))}
          </ul>
        )}
        <p className="fineprint">
          发起表单来自发布快照或当前已接受的 FormDef；有 active release 时按发布版本运行，否则使用当前草稿工件并在实例上标记为未发布。提交会创建实例并记录发起人为当前身份。
        </p>
      </section>

      <section className="panel">
        <div className="section-head">
          <div>
            <p className="eyebrow">{tab === "todo" ? "MY TODO" : tab === "done" ? "MY DONE" : "MY APPLICATIONS"}</p>
            <h2>{tab === "todo" ? todoTitle : tab === "done" ? doneTitle : mineTitle}</h2>
          </div>
          <div className="inline-actions">
            <span className="pill subtle">角色 {(tab === "todo" ? openTasksResult.data?.roleId : tab === "done" ? doneTasksResult.data?.roleId : myAppsResult.data?.roleId) ?? "—"}</span>
          </div>
        </div>
        <div className="task-tabs" role="tablist" aria-label="任务中心列表">
          <Link
            role="tab"
            aria-selected={tab === "todo"}
            className={`task-tab${tab === "todo" ? " active" : ""}`}
            href={tabHref("todo")}
          >
            {todoTitle} <span className="task-tab-count">{openTasksResult.data?.total ?? tasks.length}</span>
          </Link>
          <Link
            role="tab"
            aria-selected={tab === "done"}
            className={`task-tab${tab === "done" ? " active" : ""}`}
            href={tabHref("done")}
          >
            {doneTitle} <span className="task-tab-count">{doneTasksResult.data?.total ?? 0}</span>
          </Link>
          <Link
            role="tab"
            aria-selected={tab === "mine"}
            className={`task-tab${tab === "mine" ? " active" : ""}`}
            href={tabHref("mine")}
          >
            {mineTitle} <span className="task-tab-count">{myAppsResult.data?.total ?? 0}</span>
          </Link>
        </div>

        {tab === "todo" ? (
          <OpenTasksPanel
            view={openTasksResult.data}
            error={openTasksResult.error}
            basePath={basePath}
            pageParam="tasksPage"
            rawParams={rawParams}
            preservedKeys={["tab", "donePage", "myPage", "notificationsPage", "started"]}
          />
        ) : tab === "done" ? (
          <DoneTasksPanel
            view={doneTasksResult.data}
            error={doneTasksResult.error}
            basePath={basePath}
            pageParam="donePage"
            rawParams={rawParams}
            preservedKeys={["tab", "tasksPage", "myPage", "notificationsPage", "started"]}
          />
        ) : (
          <MyApplicationsPanel
            view={myAppsResult.data}
            error={myAppsResult.error}
            basePath={basePath}
            pageParam="myPage"
            rawParams={rawParams}
            preservedKeys={["tab", "tasksPage", "donePage", "notificationsPage", "started"]}
          />
        )}
      </section>

      <section className="panel">
        <div className="section-head">
          <div><p className="eyebrow">NOTIFICATIONS</p><h2>未读通知</h2></div>
          <span className="muted">{notifications.length} 条</span>
        </div>
        {notificationResult.error && <div className="notice warn">{notificationResult.error}</div>}
        {notifications.length === 0 ? <div className="empty">暂无未读通知。</div> : (
          <>
            <ul className="notification-list">
              {pagedNotifications.map((n) => (
                <li key={n.id}><strong>{n.title}</strong><p>{n.message}</p><time>{fmtDate(n.createdAt)}</time></li>
              ))}
            </ul>
            <Pagination basePath={basePath} pageParam="notificationsPage" page={notificationsPage} total={notifications.length} query={sharedPaginationQuery} />
          </>
        )}
      </section>
    </>
  );
}
