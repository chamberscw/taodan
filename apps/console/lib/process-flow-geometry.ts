export type Point = { x: number; y: number };
export type Rect = { x: number; y: number; width: number; height: number };
export type PortSide = "top" | "right" | "bottom" | "left";

export type FlowLike = { id: string; from: string; to: string; condition?: unknown };
export type NodeLike = { id: string; type: string; name?: string };

export const PORT_SIDES: PortSide[] = ["top", "right", "bottom", "left"];

export function portPoint(rect: Rect, side: PortSide): Point {
  switch (side) {
    case "top": return { x: rect.x + rect.width / 2, y: rect.y };
    case "bottom": return { x: rect.x + rect.width / 2, y: rect.y + rect.height };
    case "left": return { x: rect.x, y: rect.y + rect.height / 2 };
    case "right": return { x: rect.x + rect.width, y: rect.y + rect.height / 2 };
  }
}

function normal(side: PortSide): Point {
  switch (side) {
    case "top": return { x: 0, y: -1 };
    case "bottom": return { x: 0, y: 1 };
    case "left": return { x: -1, y: 0 };
    case "right": return { x: 1, y: 0 };
  }
}

function isHorizontalSide(side: PortSide): boolean {
  return side === "left" || side === "right";
}

/** Choose the facing pair of ports based on node relative position. */
export function preferredPorts(from: Rect, to: Rect): { fromSide: PortSide; toSide: PortSide } {
  const dx = (to.x + to.width / 2) - (from.x + from.width / 2);
  const dy = (to.y + to.height / 2) - (from.y + from.height / 2);
  if (Math.abs(dx) >= Math.abs(dy)) {
    return dx >= 0 ? { fromSide: "right", toSide: "left" } : { fromSide: "left", toSide: "right" };
  }
  return dy >= 0 ? { fromSide: "bottom", toSide: "top" } : { fromSide: "top", toSide: "bottom" };
}

/** Remove duplicate and collinear intermediate points so orthogonal segments stay clean. */
export function simplifyPoints(points: Point[]): Point[] {
  const deduped: Point[] = [];
  for (const p of points) {
    const last = deduped[deduped.length - 1];
    if (!last || Math.abs(last.x - p.x) > 0.01 || Math.abs(last.y - p.y) > 0.01) {
      deduped.push({ x: p.x, y: p.y });
    }
  }
  const out: Point[] = [];
  for (let i = 0; i < deduped.length; i++) {
    const prev = out[out.length - 1];
    const next = deduped[i + 1];
    if (prev && next) {
      const sameX = Math.abs(prev.x - deduped[i].x) < 0.01 && Math.abs(deduped[i].x - next.x) < 0.01;
      const sameY = Math.abs(prev.y - deduped[i].y) < 0.01 && Math.abs(deduped[i].y - next.y) < 0.01;
      if (sameX || sameY) continue;
    }
    out.push(deduped[i]);
  }
  return out;
}

export function polylinePath(points: Point[]): string {
  return points.map((p, i) => `${i === 0 ? "M" : "L"}${round(p.x)} ${round(p.y)}`).join(" ");
}

function round(value: number): number {
  return Math.round(value * 100) / 100;
}

export function pointAlongPolyline(points: Point[], ratio: number): { point: Point; angle: number } {
  if (points.length === 0) return { point: { x: 0, y: 0 }, angle: 0 };
  if (points.length === 1) return { point: points[0], angle: 0 };
  const lengths: number[] = [];
  let total = 0;
  for (let i = 0; i < points.length - 1; i++) {
    const len = Math.hypot(points[i + 1].x - points[i].x, points[i + 1].y - points[i].y);
    lengths.push(len);
    total += len;
  }
  const target = Math.max(0, Math.min(1, ratio)) * total;
  let acc = 0;
  for (let i = 0; i < lengths.length; i++) {
    if (acc + lengths[i] >= target || i === lengths.length - 1) {
      const a = points[i];
      const b = points[i + 1];
      const local = lengths[i] === 0 ? 0 : (target - acc) / lengths[i];
      const angle = Math.atan2(b.y - a.y, b.x - a.x) * 180 / Math.PI;
      return { point: { x: a.x + (b.x - a.x) * local, y: a.y + (b.y - a.y) * local }, angle };
    }
    acc += lengths[i];
  }
  return { point: points[points.length - 1], angle: 0 };
}

export type FlowRoute = {
  points: Point[];
  d: string;
  start: Point;
  end: Point;
  fromSide: PortSide;
  toSide: PortSide;
  arrowPoint: Point;
  arrowAngle: number;
  labelPoint: Point;
};

/** Build a port-to-port orthogonal polyline with outward stubs, direction marker and label position. */
export function buildOrthogonalRoute(
  fromRect: Rect,
  toRect: Rect,
  options: { fromSide?: PortSide; toSide?: PortSide; stub?: number } = {},
): FlowRoute {
  const preferred = preferredPorts(fromRect, toRect);
  const fromSide = options.fromSide ?? preferred.fromSide;
  const toSide = options.toSide ?? preferred.toSide;
  const stub = options.stub ?? 22;
  const start = portPoint(fromRect, fromSide);
  const end = portPoint(toRect, toSide);
  const nFrom = normal(fromSide);
  const nTo = normal(toSide);
  const stubFrom = { x: start.x + nFrom.x * stub, y: start.y + nFrom.y * stub };
  const stubTo = { x: end.x + nTo.x * stub, y: end.y + nTo.y * stub };

  let bridge: Point[];
  if (isHorizontalSide(fromSide) && isHorizontalSide(toSide)) {
    const midX = (stubFrom.x + stubTo.x) / 2;
    bridge = [{ x: midX, y: stubFrom.y }, { x: midX, y: stubTo.y }];
  } else if (!isHorizontalSide(fromSide) && !isHorizontalSide(toSide)) {
    const midY = (stubFrom.y + stubTo.y) / 2;
    bridge = [{ x: stubFrom.x, y: midY }, { x: stubTo.x, y: midY }];
  } else if (isHorizontalSide(fromSide)) {
    bridge = [{ x: stubTo.x, y: stubFrom.y }];
  } else {
    bridge = [{ x: stubFrom.x, y: stubTo.y }];
  }

  const points = simplifyPoints([start, stubFrom, ...bridge, stubTo, end]);
  const mid = pointAlongPolyline(points, 0.5);
  return {
    points,
    d: polylinePath(points),
    start,
    end,
    fromSide,
    toSide,
    arrowPoint: mid.point,
    arrowAngle: mid.angle,
    labelPoint: { x: mid.point.x, y: mid.point.y - 15 },
  };
}

export type ConnectionCheck = { ok: boolean; reason?: string };

/** Client-side guard aligned with ProcessGraphValidator flow rules plus duplicate edges. */
export function checkFlowConnection(
  from: string,
  to: string,
  nodes: NodeLike[],
  flows: FlowLike[],
  ignoreFlowId?: string,
): ConnectionCheck {
  const source = nodes.find((n) => n.id === from);
  const target = nodes.find((n) => n.id === to);
  if (!source || !target) return { ok: false, reason: "起点或目标节点不存在" };
  if (from === to) return { ok: false, reason: "不能连接节点到自身" };
  if (source.type === "endEvent") return { ok: false, reason: `结束节点「${source.name || source.id}」不能有流出连线` };
  if (target.type === "startEvent") return { ok: false, reason: `开始节点「${target.name || target.id}」不能有流入连线` };
  if (flows.some((flow) => flow.id !== ignoreFlowId && flow.from === from && flow.to === to)) {
    return { ok: false, reason: "这两个节点之间已存在同向连线" };
  }
  return { ok: true };
}

function operandText(value: unknown): string {
  if (value && typeof value === "object") {
    const obj = value as Record<string, unknown>;
    if (typeof obj.var === "string") return obj.var.replace(/^form\./, "").replace(/^process\./, "");
    if ("lit" in obj) return typeof obj.lit === "string" ? obj.lit : JSON.stringify(obj.lit);
  }
  return typeof value === "string" ? value : JSON.stringify(value);
}

/** Human-readable summary of ConditionExpr JSON for edge labels. */
export function describeCondition(condition: unknown): string {
  if (condition === undefined || condition === null || condition === "") return "";
  if (typeof condition === "object") {
    const obj = condition as Record<string, unknown>;
    if (typeof obj.op === "string") {
      const symbols: Record<string, string> = { eq: "=", ne: "≠", gt: ">", gte: "≥", lt: "<", lte: "≤", in: "∈" };
      if (obj.op === "and" || obj.op === "or") {
        const joiner = obj.op === "and" ? " 且 " : " 或 ";
        const list = Array.isArray(obj.args) ? obj.args : [];
        return list.map(describeCondition).filter(Boolean).join(joiner) || obj.op;
      }
      if (obj.op === "isNull" || obj.op === "notNull") {
        return `${operandText(obj.value ?? obj.left)} ${obj.op === "isNull" ? "为空" : "不为空"}`;
      }
      if (obj.op === "in" && Array.isArray(obj.values)) {
        return `${operandText(obj.left)} ∈ [${obj.values.map(operandText).join(", ")}]`;
      }
      const right = obj.right !== undefined ? obj.right : obj.value;
      return `${operandText(obj.left)} ${symbols[obj.op] ?? obj.op} ${operandText(right)}`.trim();
    }
  }
  const text = typeof condition === "string" ? condition : JSON.stringify(condition);
  return text.length > 26 ? `${text.slice(0, 26)}…` : text;
}

export function flowKindLabel(flow: FlowLike, nodes: NodeLike[]): "默认流向" | "条件流向" | "顺序流向" {
  const source = nodes.find((n) => n.id === flow.from) as (NodeLike & { defaultFlow?: string }) | undefined;
  if (source?.defaultFlow && source.defaultFlow === flow.id) return "默认流向";
  if (flow.condition !== undefined && flow.condition !== null) return "条件流向";
  return "顺序流向";
}

function bfsOrder(nodes: NodeLike[], flows: FlowLike[]): { orderedIds: string[]; depth: Map<string, number> } {
  const start = nodes.find((n) => n.type === "startEvent") ?? nodes[0];
  if (!start) return { orderedIds: [], depth: new Map() };
  const outgoing = new Map<string, string[]>();
  for (const flow of flows) {
    const list = outgoing.get(flow.from) ?? [];
    list.push(flow.to);
    outgoing.set(flow.from, list);
  }
  const depth = new Map<string, number>([[start.id, 0]]);
  const orderedIds = [start.id];
  const queue = [start.id];
  while (queue.length > 0) {
    const current = queue.shift()!;
    for (const next of outgoing.get(current) ?? []) {
      if (!depth.has(next)) {
        depth.set(next, (depth.get(current) ?? 0) + 1);
        orderedIds.push(next);
        queue.push(next);
      }
    }
  }
  return { orderedIds, depth };
}

/** Linear display order following flows from startEvent (BFS discovery); unreachable nodes stay last in original order. */
export function orderNodesByFlow<T extends NodeLike>(nodes: T[], flows: FlowLike[]): T[] {
  if (nodes.length === 0) return [];
  const { orderedIds } = bfsOrder(nodes, flows);
  const byId = new Map(nodes.map((node) => [node.id, node]));
  const seen = new Set(orderedIds);
  const result: T[] = [];
  for (const id of orderedIds) {
    const node = byId.get(id);
    if (node) result.push(node);
  }
  for (const node of nodes) {
    if (!seen.has(node.id)) result.push(node);
  }
  return result;
}

/**
 * Display order for flows following the same traversal as orderNodesByFlow: grouped by source node order,
 * while flows from the same source keep their original array order (gateway branch evaluation priority).
 * Flows whose source node is missing stay last in original order.
 */
export function orderFlowsByFlow<T extends FlowLike>(nodes: NodeLike[], flows: T[]): T[] {
  if (flows.length <= 1) return [...flows];
  const sourceRank = new Map(orderNodesByFlow(nodes, flows).map((node, index) => [node.id, index]));
  const fallback = nodes.length;
  return flows
    .map((flow, index) => ({ flow, index, rank: sourceRank.get(flow.from) ?? fallback }))
    .sort((a, b) => a.rank - b.rank || a.index - b.index)
    .map((item) => item.flow);
}

/** Layer nodes from startEvent left-to-right (LR) or top-to-bottom (TB) so flow direction reads naturally. */
export function layoutByFlowDirection(
  nodes: NodeLike[],
  flows: FlowLike[],
  canvasWidth = 900,
  canvasHeight = 540,
  nodeWidth = 166,
  nodeHeight = 56,
  direction: "LR" | "TB" = "LR",
): Record<string, Point> {
  const positions: Record<string, Point> = {};
  if (nodes.length === 0) return positions;
  const { depth } = bfsOrder(nodes, flows);
  const orderIndex = new Map<string, number>();
  orderNodesByFlow(nodes, flows).forEach((node, index) => orderIndex.set(node.id, index));
  const maxReachableDepth = Math.max(0, ...depth.values());
  const unreachableLayer = maxReachableDepth + (depth.size < nodes.length ? 1 : 0);
  const layers = new Map<number, NodeLike[]>();
  for (const node of nodes) {
    const layer = depth.get(node.id) ?? unreachableLayer;
    const list = layers.get(layer) ?? [];
    list.push(node);
    layers.set(layer, list);
  }
  const sortedLayers = [...layers.entries()]
    .map(([layer, list]) => [layer, [...list].sort((a, b) => (orderIndex.get(a.id) ?? 0) - (orderIndex.get(b.id) ?? 0))] as const)
    .sort((a, b) => a[0] - b[0]);

  if (direction === "TB") {
    const stepY = 116;
    sortedLayers.forEach(([layer, layerNodes]) => {
      const count = layerNodes.length;
      const stepX = count > 1 ? 210 : 0;
      const totalW = stepX * (count - 1);
      const left = Math.max(20, (canvasWidth - totalW) / 2 - nodeWidth / 2);
      layerNodes.forEach((node, index) => {
        positions[node.id] = {
          x: Math.round(Math.max(10, left + index * stepX)),
          y: Math.round(Math.max(10, 30 + layer * stepY)),
        };
      });
    });
    return positions;
  }

  const stepX = 210;
  sortedLayers.forEach(([layer, layerNodes]) => {
    const gapY = 116;
    const total = gapY * (layerNodes.length - 1);
    const top = Math.max(20, (canvasHeight - total) / 2 - nodeHeight / 2);
    layerNodes.forEach((node, index) => {
      positions[node.id] = {
        x: Math.round(Math.max(10, 30 + layer * stepX)),
        y: Math.round(Math.max(10, top + index * gapY)),
      };
    });
  });
  return positions;
}

/** Canvas must never be smaller than the base size, and grows to include every node with a margin. */
export function canvasSizeFor(
  positions: Record<string, Point>,
  nodeWidth: number,
  nodeHeight: number,
  minWidth = 900,
  minHeight = 540,
  margin = 40,
): { width: number; height: number } {
  const points = Object.values(positions);
  if (points.length === 0) return { width: minWidth, height: minHeight };
  const maxX = Math.max(...points.map((p) => p.x + nodeWidth));
  const maxY = Math.max(...points.map((p) => p.y + nodeHeight));
  return {
    width: Math.max(minWidth, Math.ceil(maxX + margin)),
    height: Math.max(minHeight, Math.ceil(maxY + margin)),
  };
}

/** Find a non-overlapping spot for a newly added node (below existing nodes first, then top-left grid scan). */
export function findFreeNodePosition(
  positions: Record<string, Point>,
  canvasWidth: number,
  canvasHeight: number,
  nodeWidth: number,
  nodeHeight: number,
  margin = 14,
): Point {
  const existing = Object.values(positions);
  const overlaps = (x: number, y: number) => existing.some((p) =>
    x < p.x + nodeWidth + margin && x + nodeWidth + margin > p.x
    && y < p.y + nodeHeight + margin && y + nodeHeight + margin > p.y,
  );
  const clampX = (x: number): number => Math.max(12, Math.min(canvasWidth - nodeWidth - 12, Math.round(x)));

  const bottomY = existing.length ? Math.max(...existing.map((p) => p.y + nodeHeight)) + 34 : 36;
  const columnCount = Math.max(1, Math.floor((canvasWidth - 60) / (nodeWidth + 20)));
  for (let col = 0; col < columnCount; col++) {
    const candidate = { x: clampX(30 + col * (nodeWidth + 20)), y: Math.round(bottomY) };
    if (!overlaps(candidate.x, candidate.y)) return candidate;
  }
  // Canvas height grows with content, so scan rows downward instead of clamping back into a fixed box.
  for (let row = 0; row < 60; row++) {
    for (let col = 0; col < columnCount; col++) {
      const candidate = { x: clampX(30 + col * (nodeWidth + 20)), y: Math.round(36 + row * (nodeHeight + 40)) };
      if (!overlaps(candidate.x, candidate.y)) return candidate;
    }
  }
  return { x: clampX(30 + (existing.length % columnCount) * (nodeWidth + 20)), y: Math.round(bottomY) };
}

/** Merge persisted positions with flow-layout fallback for nodes without valid saved coordinates. */
export function resolveSavedPositions(
  saved: Record<string, { x: number; y: number }> | undefined,
  nodes: NodeLike[],
  flows: FlowLike[],
  canvasWidth = 900,
  canvasHeight = 540,
  nodeWidth = 166,
  nodeHeight = 56,
  direction: "LR" | "TB" = "LR",
): Record<string, Point> {
  const fallback = layoutByFlowDirection(nodes, flows, canvasWidth, canvasHeight, nodeWidth, nodeHeight, direction);
  const out: Record<string, Point> = {};
  for (const node of nodes) {
    const p = saved?.[node.id];
    if (p && Number.isFinite(p.x) && Number.isFinite(p.y)) {
      out[node.id] = {
        x: Math.round(Math.max(0, p.x)),
        y: Math.round(Math.max(0, p.y)),
      };
    } else {
      out[node.id] = fallback[node.id] ?? { x: 30, y: 30 };
    }
  }
  return out;
}

export function positionsEqual(a: Record<string, Point>, b: Record<string, Point>): boolean {
  const keysA = Object.keys(a);
  const keysB = Object.keys(b);
  if (keysA.length !== keysB.length) return false;
  return keysA.every((key) => b[key] !== undefined && Math.abs(a[key].x - b[key].x) < 0.01 && Math.abs(a[key].y - b[key].y) < 0.01);
}
