import { ViewListPanel } from "@/components/ViewListPanel";
import { fmtDate } from "@/lib/format";
import { groupProgressLabel } from "@/lib/process-approval";
import type { OpenTasksView, RawSearchParams } from "@/lib/my-applications";

type Props = {
  view: OpenTasksView | null;
  error: string | null;
  basePath: string;
  pageParam: string;
  rawParams: RawSearchParams;
  preservedKeys?: string[];
};

export function OpenTasksPanel({ view, error, basePath, pageParam, rawParams, preservedKeys = [] }: Props) {
  const rows = (view?.rows ?? []).map((row) => {
    const progress = groupProgressLabel(row.approvalMode, row.approvedCount, row.totalTasks);
    return {
      key: row.taskId,
      title: row.title,
      subtitle: `${row.processName}${row.nodeId ? ` · ${row.nodeId}` : ""}${progress ? ` · ${progress}` : ""}`,
      href: `/tasks/${row.taskId}`,
      statusLabel: "待处理",
      statusClass: "open",
      timeText: fmtDate(row.dueAt),
      overdue: row.overdue,
      values: row.values,
      maskedFields: row.maskedFields,
    };
  });
  return (
    <ViewListPanel
      view={view}
      error={error}
      rows={rows}
      basePath={basePath}
      pageParam={pageParam}
      rawParams={rawParams}
      preservedKeys={preservedKeys}
      firstColumnLabel="待办事项"
      timeColumnLabel="截止时间"
      notFoundHint="项目还没有已接受的「待我审批 / 我的待办」视图工件。请在低代码工作台 → 我的待办视图设计器中确认 .todo 视图并提交候选变更、审核通过后再打开任务中心。"
      emptyText="当前没有需要你处理的待办任务。待办按分配的用户或应用角色过滤；审批节点分配给应用角色但项目内无人持有时，会自动交给发起人办理。"
      defaultActionLabel="处理待办"
    />
  );
}
