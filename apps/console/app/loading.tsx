/**
 * Route-level loading fallback. Every console page is a force-dynamic server
 * component that reads from the control API; this skeleton streams immediately
 * on navigation so the shell never looks frozen while those reads run.
 */
export default function Loading() {
  return (
    <div className="loading-shell" role="status" aria-live="polite" aria-busy="true">
      <span className="sr-only">正在加载页面数据…</span>
      <div className="skeleton loading-crumbs" />
      <div className="loading-head">
        <div className="skeleton loading-line w35" />
        <div className="skeleton loading-line w70 tall" />
        <div className="skeleton loading-line w55" />
      </div>
      <div className="loading-grid">
        <div className="panel loading-panel">
          <div className="skeleton loading-line w30" />
          <div className="skeleton loading-block" />
          <div className="skeleton loading-block short" />
        </div>
        <div className="panel loading-panel">
          <div className="skeleton loading-line w40" />
          <div className="skeleton loading-block" />
        </div>
      </div>
    </div>
  );
}
