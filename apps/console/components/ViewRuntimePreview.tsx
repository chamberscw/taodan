import Link from "next/link";
import type { ViewColumn } from "@/lib/my-applications";

export type RuntimePreviewRow = {
  key: string;
  title: string;
  subtitle: string;
  href: string;
  statusLabel: string;
  statusClass?: string;
  timeText: string;
  overdue?: boolean;
  values: Record<string, string>;
  maskedFields: string[];
  actionLabel: string;
};

type Props = {
  title: string;
  firstColumnLabel: string;
  timeColumnLabel: string;
  sourceLabel: string;
  runtimeHref: string;
  runtimeLinkText: string;
  columns: ViewColumn[];
  rows: RuntimePreviewRow[];
  total: number | null;
  error: string | null;
  hiddenFields: string[];
};

/** 已生效视图工件的运行数据预览（服务端渲染）：与任务中心 tab 使用同一个接口与权限规则。 */
export function ViewRuntimePreview({ title, firstColumnLabel, timeColumnLabel, sourceLabel, runtimeHref, runtimeLinkText, columns, rows, total, error, hiddenFields }: Props) {
  return (
    <section className="panel" style={{ marginTop: 20 }}>
      <div className="section-head">
        <div>
          <p className="eyebrow">ACCEPTED RUNTIME PREVIEW</p>
          <h2>{title}</h2>
        </div>
        <div className="trial-tools">
          {total !== null && <span className="pill subtle">共 {total} 条 · 预览前 {rows.length} 条</span>}
          <Link className="text-link" href={runtimeHref}>{runtimeLinkText} →</Link>
        </div>
      </div>
      {error ? (
        <div className="notice warn">当前还没有可预览的已生效视图数据（{error}）。提交候选变更并通过 H2 审核后会自动生成运行列表。</div>
      ) : rows.length === 0 ? (
        <div className="empty">当前身份下暂无可预览的记录。</div>
      ) : (
        <div className="view-table-wrap">
          <table className="view-table">
            <thead>
              <tr>
                <th>{firstColumnLabel}</th>
                {columns.map((column) => <th key={column.fieldRef}>{column.label}</th>)}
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
                  {columns.map((column) => (
                    <td key={column.fieldRef}>
                      {row.maskedFields.includes(column.fieldRef)
                        ? <span className="cell-masked">{row.values[column.fieldRef] || "—"}</span>
                        : (row.values[column.fieldRef] || <span className="cell-empty">—</span>)}
                    </td>
                  ))}
                  <td><span className={`status status-${row.statusClass ?? "open"}`}>{row.statusLabel}</span></td>
                  <td>
                    {row.timeText}
                    {row.overdue && <div><span className="pill overdue">已逾期</span></div>}
                  </td>
                  <td><Link className="text-link" href={row.href}>{row.actionLabel} →</Link></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="fineprint">
        数据源 <code>{sourceLabel}</code>，展示的是<strong>当前已生效版本</strong>在当前登录身份与角色字段权限下的投影（非上方未提交的草稿修改）。
        {hiddenFields.length > 0 && <> 当前角色已按权限隐藏 {hiddenFields.length} 列（{hiddenFields.join("、")}）。</>}
      </p>
    </section>
  );
}
