import Link from "next/link";
import { Pagination } from "@/components/Pagination";
import { WithdrawInstanceButton } from "@/components/WithdrawInstanceButton";
import type { ViewAction, ViewColumn, ViewFilter } from "@/lib/my-applications";
import { firstParam, type RawSearchParams } from "@/lib/my-applications";

export type ViewListRow = {
  key: string;
  /** 左侧系统主列（流程名称 / 待办标题） */
  title: string;
  subtitle: string;
  href: string;
  statusLabel?: string;
  statusClass?: string;
  timeText: string;
  overdue?: boolean;
  values: Record<string, string>;
  maskedFields: string[];
  /** 设置后行尾显示撤回按钮 */
  withdrawInstanceId?: string;
};

export type ViewListSpec = {
  viewArtifactKey: string;
  viewKind: string;
  roleId?: string | null;
  page: number;
  columns: ViewColumn[];
  filters: ViewFilter[];
  rowActions: ViewAction[];
  sortFieldRef?: string | null;
  sortDirection?: string | null;
  total: number;
  hiddenFields: string[];
};

type ViewListPanelProps = {
  view: ViewListSpec | null;
  error: string | null;
  rows: ViewListRow[];
  basePath: string;
  pageParam: string;
  rawParams: RawSearchParams;
  preservedKeys?: string[];
  firstColumnLabel: string;
  timeColumnLabel: string;
  notFoundHint: string;
  emptyText: string;
  defaultActionLabel: string;
};

function formatCell(value: string, format: string) {
  if (!value) return <span className="cell-empty">—</span>;
  if (format === "amount") {
    const amount = Number(value);
    if (Number.isFinite(amount)) {
      return <span className="cell-amount">¥{amount.toLocaleString("zh-CN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}</span>;
    }
  }
  if (format === "badge") return <span className="pill subtle">{value}</span>;
  return <span>{value}</span>;
}

/**
 * 视图驱动的列表渲染：列、筛选、排序与行操作来自视图设计器保存的 ViewDef；首列与尾列
 * （状态/时间/操作）由调用方给出归一化后的行数据。任务中心两个 tab 与独立页共用。
 */
export function ViewListPanel({
  view, error, rows, basePath, pageParam, rawParams, preservedKeys = [],
  firstColumnLabel, timeColumnLabel, notFoundHint, emptyText, defaultActionLabel,
}: ViewListPanelProps) {
  if (error) {
    return (
      <div className="notice warn">
        {error === "CONTROL_API_404" ? notFoundHint : `视图列表接口不可用：${error}`}
      </div>
    );
  }
  if (!view) return null;

  const filterValues: Record<string, string> = {};
  for (const filter of view.filters) {
    const value = firstParam(rawParams, filter.id);
    if (value) filterValues[filter.id] = value;
  }
  const preserved: Record<string, string> = {};
  for (const key of preservedKeys) {
    const value = firstParam(rawParams, key);
    if (value) preserved[key] = value;
  }
  const hasActiveFilter = Object.keys(filterValues).length > 0;

  const hrefWith = (extra: Record<string, string | undefined>) => {
    const sp = new URLSearchParams();
    for (const [key, value] of Object.entries({ ...preserved, ...filterValues, ...extra })) {
      if (value) sp.set(key, value);
    }
    const qs = sp.toString();
    return qs ? `${basePath}?${qs}` : basePath;
  };
  const clearedFilters = Object.fromEntries(view.filters.map((filter) => [filter.id, undefined]));
  const sortHref = (fieldRef: string) =>
    hrefWith({ sort: fieldRef, dir: view.sortFieldRef === fieldRef && view.sortDirection === "asc" ? "desc" : "asc" });

  return (
    <>
      {view.filters.length > 0 && (
        <form className="view-filters" method="get" action={basePath}>
          {Object.entries(preserved).map(([key, value]) => (
            <input key={key} type="hidden" name={key} value={value} />
          ))}
          {view.filters.map((filter) => (
            <label key={filter.id}>
              <span>{filter.label}</span>
              {filter.control === "select" ? (
                <select name={filter.id} defaultValue={filterValues[filter.id] ?? ""}>
                  <option value="">全部</option>
                  {filter.options.map((option) => <option key={option} value={option}>{option}</option>)}
                </select>
              ) : (
                <input
                  name={filter.id}
                  type={filter.control === "date" ? "date" : "text"}
                  defaultValue={filterValues[filter.id] ?? ""}
                  placeholder={`筛选${filter.label}`}
                />
              )}
            </label>
          ))}
          {view.sortFieldRef && <input type="hidden" name="sort" value={view.sortFieldRef} />}
          {view.sortDirection && <input type="hidden" name="dir" value={view.sortDirection} />}
          <div className="view-filter-actions">
            <button className="btn primary" type="submit">筛选</button>
            <Link className="btn secondary" href={hrefWith({ ...clearedFilters, sort: undefined, dir: undefined })}>重置</Link>
          </div>
        </form>
      )}

      {view.total === 0 ? (
        <div className="empty">
          {hasActiveFilter
            ? <>没有符合筛选条件的记录。<Link className="text-link" href={hrefWith({ ...clearedFilters })}>清除筛选 →</Link></>
            : emptyText}
        </div>
      ) : (
        <>
          <div className="view-table-wrap">
            <table className="view-table">
              <thead>
                <tr>
                  <th>{firstColumnLabel}</th>
                  {view.columns.map((column) => (
                    <th key={column.fieldRef}>
                      {column.sortable ? (
                        <Link
                          className={`view-sort${view.sortFieldRef === column.fieldRef ? " active" : ""}`}
                          href={sortHref(column.fieldRef)}
                          aria-label={`按${column.label}排序`}
                        >
                          {column.label}
                          <span aria-hidden="true">
                            {view.sortFieldRef === column.fieldRef ? (view.sortDirection === "asc" ? "↑" : "↓") : "↕"}
                          </span>
                        </Link>
                      ) : column.label}
                    </th>
                  ))}
                  <th>状态</th>
                  <th>{timeColumnLabel}</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={row.key}>
                    <td>
                      <Link className="view-row-title" href={row.href}>{row.title}</Link>
                      <div className="cell-sub">{row.subtitle}</div>
                    </td>
                    {view.columns.map((column) => {
                      const value = row.values[column.fieldRef] ?? "";
                      const masked = row.maskedFields.includes(column.fieldRef);
                      return (
                        <td key={column.fieldRef}>
                          {masked
                            ? <span className="cell-masked" title="按角色字段权限脱敏">{value || "—"}</span>
                            : formatCell(value, column.format)}
                        </td>
                      );
                    })}
                    <td>{row.statusLabel && <span className={`status status-${row.statusClass ?? "open"}`}>{row.statusLabel}</span>}</td>
                    <td>
                      <time>{row.timeText}</time>
                      {row.overdue && <div><span className="pill overdue">已逾期</span></div>}
                    </td>
                    <td>
                      <div className="view-row-actions">
                        {(() => {
                          let withdrawRendered = false;
                          const buttons = view.rowActions.map((action, index) => {
                            const label = action.label?.trim() || defaultActionLabel;
                            if (action.kind === "withdraw" && row.withdrawInstanceId) {
                              withdrawRendered = true;
                              return <WithdrawInstanceButton key={action.id || index} instanceId={row.withdrawInstanceId} label={label} />;
                            }
                            // openDetail 打开行详情；approve/reject 等业务动作跳转到详情页由处理面板执行（需填表单与意见）。
                            return (
                              <Link key={action.id || index} className="btn tiny" href={row.href}>
                                {label}
                              </Link>
                            );
                          });
                          return (
                            <>
                              {buttons}
                              {view.rowActions.length === 0 && (
                                <Link className="btn tiny" href={row.href}>{defaultActionLabel} →</Link>
                              )}
                              {row.withdrawInstanceId && !withdrawRendered && (
                                <WithdrawInstanceButton instanceId={row.withdrawInstanceId} />
                              )}
                            </>
                          );
                        })()}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pagination
            basePath={basePath}
            pageParam={pageParam}
            page={view.page}
            total={view.total}
            query={{
              ...preserved,
              ...filterValues,
              sort: view.sortFieldRef ?? undefined,
              dir: view.sortDirection ?? undefined,
            }}
          />
        </>
      )}
    </>
  );
}
