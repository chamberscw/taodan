export type ViewScene = "todo" | "my" | "done" | "generic";

type ViewSpecLike = {
  title?: string;
  kind?: string;
  columns?: unknown[];
  filters?: unknown[];
  sort?: unknown[];
  rowActions?: unknown[];
  roleBindings?: Array<{ roleId: string; isDefault?: boolean }>;
};

export function viewSpecOf(content: Record<string, unknown> | undefined): ViewSpecLike {
  const spec = content?.spec;
  return spec && typeof spec === "object" ? (spec as ViewSpecLike) : {};
}

type SlotItem = { id: string; artifactKey: string; kind: string; content: Record<string, unknown> };

/**
 * 「我的申请」视图槽位：与 RuntimeViewService.resolveMyApplicationsView 优先级一致，
 * 兜底 workbench 时排除明确的 .todo 视图，避免两个设计器入口指向同一个工件。
 */
export function resolveMyViewSlot<T extends SlotItem>(views: T[]): T | undefined {
  const list = views.filter((view) => view.kind === "view");
  return list.find((v) => v.artifactKey.endsWith(".my") && viewSpecOf(v.content).title?.includes("我的申请"))
    ?? list.find((v) => v.artifactKey.endsWith(".my"))
    ?? list.find((v) => viewSpecOf(v.content).title?.includes("我的申请"))
    ?? list.find((v) => {
      const kind = viewSpecOf(v.content).kind;
      return kind === "workbench" && !v.artifactKey.endsWith(".todo") && !v.artifactKey.endsWith(".done");
    });
}

/**
 * 「我的待办」视图槽位：与 RuntimeViewService.resolveTodoView 一致——.todo 后缀优先，
 * 其次标题含「待我审批 / 待办」（包含「我的待办」），最后回退 workbench 类型（排除 .my）。
 */
export function resolveTodoViewSlot<T extends SlotItem>(views: T[]): T | undefined {
  const list = views.filter((view) => view.kind === "view");
  return list.find((v) => v.artifactKey.endsWith(".todo"))
    ?? list.find((v) => {
      const title = viewSpecOf(v.content).title ?? "";
      return title.includes("待我审批") || title.includes("待办");
    })
    ?? list.find((v) => {
      const kind = viewSpecOf(v.content).kind;
      return kind === "workbench" && !v.artifactKey.endsWith(".my") && !v.artifactKey.endsWith(".done");
    });
}

/** 与 RuntimeViewService.resolveDoneView 一致：.done 后缀优先，其次标题含「我的已办 / 已办」，不回退抢其他视图。 */
export function resolveDoneViewSlot<T extends SlotItem>(views: T[]): T | undefined {
  const list = views.filter((view) => view.kind === "view");
  return list.find((v) => v.artifactKey.endsWith(".done"))
    ?? list.find((v) => {
      const title = viewSpecOf(v.content).title ?? "";
      return title.includes("我的已办") || title.includes("已办");
    });
}

export function viewSceneFor(artifact: { artifactKey: string; content: Record<string, unknown> }, explicit?: string): ViewScene {
  if (explicit === "todo" || explicit === "my" || explicit === "done") return explicit;
  const title = viewSpecOf(artifact.content).title ?? "";
  if (artifact.artifactKey.endsWith(".done") || title.includes("我的已办") || title.includes("已办")) return "done";
  if (artifact.artifactKey.endsWith(".todo") || title.includes("待我审批") || title.includes("待办")) return "todo";
  if (artifact.artifactKey.endsWith(".my") || title.includes("我的申请")) return "my";
  return "generic";
}
