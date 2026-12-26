import { ViewListPanel } from "@/components/ViewListPanel";
import { fmtDate } from "@/lib/format";
import type { DoneTasksView, RawSearchParams } from "@/lib/my-applications";

type Props = {
  view: DoneTasksView | null;
  error: string | null;
  basePath: string;
  pageParam: string;
  rawParams: RawSearchParams;
  preservedKeys?: string[];
};

export function DoneTasksPanel({ view, error, basePath, pageParam, rawParams, preservedKeys = [] }: Props) {
  const rows = (view?.rows ?? []).map((row) => {
    const rejected = row.decision === "rejected" || row.status === "rejected";
    return {
      key: row.taskId,
      title: row.title,
      subtitle: `${row.processName}${row.nodeId ? ` · ${row.nodeId}` : ""}`,
      href: `/instances/${row.instanceId}`,
      statusLabel: row.decision === "approved" ? "已同意" : rejected ? "已驳回" : row.status === "completed" ? "已完成" : "已办理",
      statusClass: rejected ? "rejected" : "completed",
      timeText: fmtDate(row.completedAt),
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
      firstColumnLabel="已办事项"
      timeColumnLabel="办理时间"
      notFoundHint="我的已办列表暂未配置，暂无法展示。请联系管理员确认后再试。"
      emptyText="你还没有办理完成的已办任务。处理过的待办会按当前身份记录在这里。"
      defaultActionLabel="查看详情"
    />
  );
}
