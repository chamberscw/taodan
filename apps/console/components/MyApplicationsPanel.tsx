import { ViewListPanel } from "@/components/ViewListPanel";
import { fmtDate } from "@/lib/format";
import type { MyApplicationsView, RawSearchParams } from "@/lib/my-applications";

const INSTANCE_STATUS: Record<string, string> = {
  running: "运行中",
  completed: "已完成",
  cancelled: "已取消",
  rejected: "已驳回",
};

type Props = {
  view: MyApplicationsView | null;
  error: string | null;
  basePath: string;
  pageParam: string;
  rawParams: RawSearchParams;
  preservedKeys?: string[];
};

export function MyApplicationsPanel({ view, error, basePath, pageParam, rawParams, preservedKeys = [] }: Props) {
  const rows = (view?.rows ?? []).map((row) => ({
    key: row.instanceId,
    title: row.processName,
    subtitle: `${row.processKey}${row.currentNodeId ? ` · 当前节点 ${row.currentNodeId}` : ""}`,
    href: `/instances/${row.instanceId}`,
    statusLabel: INSTANCE_STATUS[row.status] ?? row.status,
    statusClass: row.status,
    timeText: fmtDate(row.startedAt),
    values: row.values,
    maskedFields: row.maskedFields,
    withdrawInstanceId: row.canWithdraw ? row.instanceId : undefined,
  }));
  return (
    <ViewListPanel
      view={view}
      error={error}
      rows={rows}
      basePath={basePath}
      pageParam={pageParam}
      rawParams={rawParams}
      preservedKeys={preservedKeys}
      firstColumnLabel="申请"
      timeColumnLabel="发起时间"
      notFoundHint="项目还没有已接受的「我的申请」视图工件。请在低代码工作台 → 我的申请视图设计器中保存候选并审核通过后再打开本页。"
      emptyText="当前身份还没有发起过申请。从任务中心「发起任务」选择一个流程开始。"
      defaultActionLabel="打开申请"
    />
  );
}
