"use client";

import type { DesignerHistory } from "@/lib/use-designer-history";

export function DesignerHistoryControls<T>({ history }: { history: DesignerHistory<T> }) {
  return (
    <div className="history-controls">
      <button className="btn tiny" type="button" onClick={history.undo} disabled={!history.canUndo}>↶ 撤销</button>
      <button className="btn tiny" type="button" onClick={history.redo} disabled={!history.canRedo}>↷ 重做</button>
      <span className="fineprint">{history.savedAt ? `本地草稿已自动保存 ${new Date(history.savedAt).toLocaleTimeString("zh-CN", { hour: "2-digit", minute: "2-digit", hour12: false })}` : "本地自动保存待命"}{history.restored ? " · 已恢复未提交草稿" : ""}</span>
    </div>
  );
}
