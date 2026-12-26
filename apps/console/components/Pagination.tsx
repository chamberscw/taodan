import Link from "next/link";

export const PAGE_SIZE = 10;

/** 解析 URL 中的页码，非法值回退到第 1 页，超出总页数时收敛到最后一页。 */
export function pageOf(raw: string | undefined, total: number): number {
  const parsed = Number.parseInt(raw ?? "", 10);
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));
  if (!Number.isFinite(parsed) || parsed < 1) return 1;
  return Math.min(parsed, pages);
}

export function pageSlice<T>(items: T[], page: number): T[] {
  const start = (page - 1) * PAGE_SIZE;
  return items.slice(start, start + PAGE_SIZE);
}

function pageWindow(page: number, pages: number): (number | "ellipsis")[] {
  const wanted = new Set<number>([1, pages, page - 1, page, page + 1]);
  const sorted = [...wanted].filter((n) => n >= 1 && n <= pages).sort((a, b) => a - b);
  const out: (number | "ellipsis")[] = [];
  let prev = 0;
  for (const n of sorted) {
    if (prev && n - prev > 1) out.push("ellipsis");
    out.push(n);
    prev = n;
  }
  return out;
}

type PaginationProps = {
  basePath: string;
  pageParam: string;
  page: number;
  total: number;
  query?: Record<string, string | undefined>;
};

/** 服务端渲染的翻页条：通过 URL 查询参数翻页，保留其他查询条件，每页固定 PAGE_SIZE 条。 */
export function Pagination({ basePath, pageParam, page, total, query = {} }: PaginationProps) {
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));
  if (total <= PAGE_SIZE) return null;
  const href = (target: number) => {
    const sp = new URLSearchParams();
    for (const [key, value] of Object.entries(query)) {
      if (key !== pageParam && value) sp.set(key, value);
    }
    if (target > 1) sp.set(pageParam, String(target));
    const qs = sp.toString();
    return qs ? `${basePath}?${qs}` : basePath;
  };
  return (
    <nav className="pagination" aria-label="分页">
      <span className="pagination-meta">第 {page} / {pages} 页 · 共 {total} 条 · 每页 {PAGE_SIZE} 条</span>
      <div className="pagination-links">
        {page > 1
          ? <Link className="btn tiny" href={href(page - 1)} rel="prev">← 上一页</Link>
          : <span className="btn tiny disabled" aria-disabled="true">← 上一页</span>}
        {pageWindow(page, pages).map((item, index) =>
          item === "ellipsis"
            ? <span key={`gap-${index}`} className="pagination-gap">…</span>
            : <Link
                key={item}
                className={`btn tiny${item === page ? " current" : ""}`}
                aria-current={item === page ? "page" : undefined}
                href={href(item)}
              >{item}</Link>,
        )}
        {page < pages
          ? <Link className="btn tiny" href={href(page + 1)} rel="next">下一页 →</Link>
          : <span className="btn tiny disabled" aria-disabled="true">下一页 →</span>}
      </div>
    </nav>
  );
}
