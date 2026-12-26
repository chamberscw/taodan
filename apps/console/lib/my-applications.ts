import { readJson, type ReadResult } from "@/lib/server-api";

export type ViewColumn = { fieldRef: string; label: string; format: string; sortable: boolean };
export type ViewFilter = { id: string; fieldRef: string; label: string; control: string; options: string[] };
export type ViewAction = { id: string; label: string; kind: string };
export type ViewRow = {
  instanceId: string; processKey: string; processName: string; status: string;
  currentNodeId?: string | null; startedAt?: string | null; canWithdraw: boolean;
  values: Record<string, string>; maskedFields: string[];
};
export type MyApplicationsView = {
  viewArtifactKey: string; viewTitle: string; viewKind: string; roleId?: string | null;
  columns: ViewColumn[]; filters: ViewFilter[]; rowActions: ViewAction[];
  sortFieldRef?: string | null; sortDirection?: string | null;
  page: number; pageSize: number; total: number; totalPages: number;
  rows: ViewRow[]; hiddenFields: string[];
};
export type RawSearchParams = Record<string, string | string[] | undefined>;

export function firstParam(raw: RawSearchParams, key: string): string | undefined {
  const value = raw[key];
  return Array.isArray(value) ? value[0] : value;
}

/**
 * 把页面查询参数整理成视图接口参数：页码取自当前列表使用的 pageParam（任务中心内嵌面板用
 * myPage，独立页面用 page），筛选 id / sort / dir 原样转发，其余列表参数由服务端忽略。
 */
export function buildViewQuery(rawParams: RawSearchParams, pageParam: string): string {
  const sp = new URLSearchParams();
  for (const [key, value] of Object.entries(rawParams)) {
    const first = Array.isArray(value) ? value[0] : value;
    if (!first || key === pageParam) continue;
    if (key === "page" && pageParam !== "page") continue;
    sp.set(key, first);
  }
  const page = firstParam(rawParams, pageParam);
  if (page) sp.set("page", page);
  return sp.toString();
}

export async function loadMyApplications(
  projectId: string,
  rawParams: RawSearchParams,
  pageParam: string,
): Promise<ReadResult<MyApplicationsView>> {
  const qs = buildViewQuery(rawParams, pageParam);
  return readJson<MyApplicationsView>(`/v1/projects/${projectId}/runtime-views/my-applications${qs ? `?${qs}` : ""}`);
}

export type OpenTaskRow = {
  taskId: string; instanceId: string; title: string; nodeId: string;
  assigneeKind: string; assigneeRoleId?: string | null; assigneeUserId?: string | null;
  status: string; instanceStatus?: string | null; processKey: string; processName: string;
  dueAt?: string | null; overdue: boolean; createdAt?: string | null;
  values: Record<string, string>; maskedFields: string[];
  groupId?: string | null; approvalMode?: string | null; approvedCount?: number | null; totalTasks?: number | null;
};
export type OpenTasksView = {
  viewArtifactKey: string; viewTitle: string; viewKind: string; roleId?: string | null;
  columns: ViewColumn[]; filters: ViewFilter[]; rowActions: ViewAction[];
  sortFieldRef?: string | null; sortDirection?: string | null;
  page: number; pageSize: number; total: number; totalPages: number;
  rows: OpenTaskRow[]; hiddenFields: string[];
};

export async function loadOpenTasks(
  projectId: string,
  rawParams: RawSearchParams,
  pageParam: string,
): Promise<ReadResult<OpenTasksView>> {
  const qs = buildViewQuery(rawParams, pageParam);
  return readJson<OpenTasksView>(`/v1/projects/${projectId}/runtime-views/open-tasks${qs ? `?${qs}` : ""}`);
}

export type DoneTaskRow = {
  taskId: string; instanceId: string; title: string; nodeId: string;
  status: string; decision?: string | null; instanceStatus?: string | null;
  processKey: string; processName: string; completedAt?: string | null;
  values: Record<string, string>; maskedFields: string[];
};
export type DoneTasksView = {
  viewArtifactKey: string; viewTitle: string; viewKind: string; roleId?: string | null;
  columns: ViewColumn[]; filters: ViewFilter[]; rowActions: ViewAction[];
  sortFieldRef?: string | null; sortDirection?: string | null;
  page: number; pageSize: number; total: number; totalPages: number;
  rows: DoneTaskRow[]; hiddenFields: string[];
};

export async function loadDoneTasks(
  projectId: string,
  rawParams: RawSearchParams,
  pageParam: string,
): Promise<ReadResult<DoneTasksView>> {
  const qs = buildViewQuery(rawParams, pageParam);
  return readJson<DoneTasksView>(`/v1/projects/${projectId}/runtime-views/done-tasks${qs ? `?${qs}` : ""}`);
}
