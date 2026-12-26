"use client";

import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { LocalSuggestionPanel } from "./LocalSuggestionPanel";
import { useDesignerHistory } from "@/lib/use-designer-history";
import { DesignerHistoryControls } from "./DesignerHistoryControls";
import { LockPanel } from "./LockPanel";
import {
  PORT_SIDES,
  buildOrthogonalRoute,
  canvasSizeFor,
  checkFlowConnection,
  describeCondition,
  findFreeNodePosition,
  flowKindLabel,
  layoutByFlowDirection,
  orderFlowsByFlow,
  orderNodesByFlow,
  polylinePath,
  portPoint,
  positionsEqual,
  resolveSavedPositions,
  type Point,
  type PortSide,
} from "@/lib/process-flow-geometry";
import {
  clampScale,
  clientToWorld,
  contentBounds,
  fitToViewport,
  mergeBounds,
  minimapMapping,
  minimapToWorld,
  panViewport,
  viewportCenteredOn,
  zoomAtPoint,
  type ViewportTransform,
} from "@/lib/process-viewport";
import type { DesignerProcessDocument, DesignerProcessFlow, DesignerProcessNode, ProcessValidationResult } from "@/lib/types";
import {
  CONDITION_OP_OPTIONS,
  buildConditionExpr,
  defaultConditionFor,
  normalizeGatewayBranches,
  parseConditionDraft,
  type ConditionVarOption,
} from "@/lib/process-conditions";
import { explainProcessFinding, findingSelection } from "@/lib/process-findings";
import {
  APPROVAL_MODE_OPTIONS,
  approvalBadge,
  approvalModeOf,
  isMultiApprovalMode,
  normalizeRequiredApprovals,
  type ApprovalMode,
} from "@/lib/process-approval";

type Selection = { kind: "node" | "flow"; id: string } | null;
type DraftLink = {
  from: string;
  fromSide: PortSide;
  toId?: string;
  toSide?: PortSide;
  cursor: Point;
  ok: boolean;
  reason?: string;
};
const NODE_W = 166;
const NODE_H = 56;
const CANVAS_W = 900;
const CANVAS_H = 540;
const TYPES = ["startEvent", "endEvent", "userTask", "exclusiveGateway"];
const TYPE_LABEL: Record<string, string> = {
  startEvent: "开始", endEvent: "结束", userTask: "用户任务", exclusiveGateway: "排他网关",
};
const TYPE_FULL_LABEL: Record<string, string> = {
  startEvent: "开始事件", endEvent: "结束事件", userTask: "用户任务", exclusiveGateway: "排他网关",
};
const PORT_LABEL: Record<PortSide, string> = { top: "上", right: "右", bottom: "下", left: "左" };
const VIEWPORT_H = 560;
const MINI_W = 184;
const MINI_H = 112;

function clone<T>(value: T): T { return JSON.parse(JSON.stringify(value)) as T; }
function suffix(): string { return Math.random().toString(36).slice(2, 7); }
function defaultNameFor(type: string): string {
  if (type === "startEvent") return "开始";
  if (type === "endEvent") return "结束";
  if (type === "exclusiveGateway") return "条件网关";
  return "用户任务";
}

function labelFor(node: DesignerProcessNode): string {
  if (node.name && node.name.trim()) return node.name;
  return defaultNameFor(node.type);
}

export function ProcessDesigner({ artifactId, projectId, baseRevision, revisionNo, initialContent, formKeys, formFields }: {
  artifactId: string; projectId: string; baseRevision: number; revisionNo: number;
  initialContent: DesignerProcessDocument; formKeys: string[];
  formFields: Array<{ formKey: string; key: string; label?: string; type?: string }>;
}) {
  const router = useRouter();
  const [doc, setDoc] = useState<DesignerProcessDocument>(() => clone(initialContent));
  const history = useDesignerHistory(doc, setDoc, `loom-designer:process:${artifactId}:${revisionNo}`);
  const [layoutMode, setLayoutMode] = useState<"auto" | "manual">("auto");
  const [positions, setPositions] = useState<Record<string, Point>>(() =>
    layoutByFlowDirection(initialContent.spec.nodes, initialContent.spec.flows,
      CANVAS_W, CANVAS_H, NODE_W, NODE_H, initialContent.spec.layout?.direction ?? "LR"));
  const positionsRef = useRef<Record<string, Point>>(positions);
  positionsRef.current = positions;
  const [selection, setSelection] = useState<Selection>(() =>
    initialContent.spec.nodes.length ? { kind: "node", id: initialContent.spec.nodes[0].id } : null);
  const [routePorts, setRoutePorts] = useState<Record<string, { fromSide?: PortSide; toSide?: PortSide }>>({});
  const [layoutDirection, setLayoutDirection] = useState<"LR" | "TB">(initialContent.spec.layout?.direction ?? "LR");
  const [draftLink, setDraftLink] = useState<DraftLink | null>(null);
  const [validation, setValidation] = useState<ProcessValidationResult | null>(null);
  const [validationBusy, setValidationBusy] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const dragRef = useRef<{ id: string; dx: number; dy: number; moved: boolean } | null>(null);
  const linkDragRef = useRef<{ from: string; fromSide: PortSide; startX: number; startY: number; moved: boolean } | null>(null);
  const graphRef = useRef({ nodes: doc.spec.nodes, flows: doc.spec.flows });
  graphRef.current = { nodes: doc.spec.nodes, flows: doc.spec.flows };
  const actionsRef = useRef<{
    addFlow: (from: string, to: string, extra?: { fromSide?: PortSide; toSide?: PortSide }) => boolean;
  }>({ addFlow: () => false });
  const viewportContainerRef = useRef<HTMLDivElement>(null);
  const minimapSvgRef = useRef<SVGSVGElement>(null);
  const [viewport, setViewport] = useState<ViewportTransform>({ scale: 1, x: 0, y: 0 });
  const viewportRef = useRef<ViewportTransform>(viewport);
  viewportRef.current = viewport;
  const [viewportSize, setViewportSize] = useState({ width: 900, height: VIEWPORT_H });
  const [panMode, setPanMode] = useState(false);
  const [isPanning, setIsPanning] = useState(false);
  const [showMinimap, setShowMinimap] = useState(true);
  const panDragRef = useRef<{ pointerId: number; startX: number; startY: number; startViewport: ViewportTransform } | null>(null);
  const miniDragRef = useRef(false);
  const initialFitRef = useRef(false);

  const nodes = doc.spec.nodes;
  const flows = doc.spec.flows;
  const canvasSize = canvasSizeFor(positions, NODE_W, NODE_H, CANVAS_W, CANVAS_H);
  const timers = doc.spec.timers ?? [];
  const selectedNode = selection?.kind === "node" ? nodes.find((node) => node.id === selection.id) ?? null : null;
  const selectedFlow = selection?.kind === "flow" ? flows.find((flow) => flow.id === selection.id) ?? null : null;
  const serialized = JSON.stringify(doc);
  const selectedNodeIndex = selection?.kind === "node" ? nodes.findIndex((node) => node.id === selection.id) : -1;
  const suggestionPath = selectedNodeIndex >= 0 ? `/spec/nodes/${selectedNodeIndex}` : "/spec";
  const findingsPanelRef = useRef<HTMLDivElement>(null);
  const conditionVarOptions: ConditionVarOption[] = (() => {
    const options: ConditionVarOption[] = [];
    const seen = new Set<string>();
    for (const field of formFields) {
      if (!field.key || seen.has(field.key)) continue;
      seen.add(field.key);
      options.push({
        ref: `form.${field.key}`,
        label: `${field.label || field.key}（form.${field.key}）`,
        type: field.type,
      });
    }
    for (const variable of doc.spec.variables ?? []) {
      if (!variable.key || seen.has(`process.${variable.key}`)) continue;
      seen.add(`process.${variable.key}`);
      options.push({
        ref: `process.${variable.key}`,
        label: `流程变量 · ${variable.key}（process.${variable.key}）`,
        type: variable.type,
      });
    }
    return options;
  })();
  function varTypeOf(varRef: string): string | undefined {
    return conditionVarOptions.find((option) => option.ref === varRef)?.type;
  }

  useEffect(() => {
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      setValidationBusy(true);
      try {
        const response = await fetch(`/api/lowcode/processes/validate?projectId=${projectId}`, {
          method: "POST", headers: { "Content-Type": "application/json" }, body: serialized,
          signal: controller.signal,
        });
        if (response.ok) setValidation((await response.json()) as ProcessValidationResult);
      } catch (e) {
        if (!controller.signal.aborted) setValidation(null);
      } finally {
        if (!controller.signal.aborted) setValidationBusy(false);
      }
    }, 250);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [serialized, projectId]);

  function edit(mutate: (next: DesignerProcessDocument) => void) {
    history.record(doc);
    setDoc((previous) => { const next = clone(previous); mutate(next); return next; });
    setError(null);
  }

  function commitPositions(next: Record<string, Point>, direction: "LR" | "TB" = layoutDirection) {
    positionsRef.current = next;
    setPositions(next);
    edit((draft) => {
      draft.spec.layout = { ...(draft.spec.layout ?? {}), direction, positions: next };
    });
  }

  function addNode(type: string) {
    const id = `${type}_${suffix()}`;
    const node: DesignerProcessNode = { id, type, name: TYPE_LABEL[type] ?? type };
    if (type === "userTask") node.assignment = { kind: "initiator" };
    if (type === "exclusiveGateway") node.defaultFlow = "";
    const nextPositions = layoutMode === "auto"
      ? layoutByFlowDirection([...nodes, node], flows, CANVAS_W, CANVAS_H, NODE_W, NODE_H, layoutDirection)
      : (() => {
          const currentCanvas = canvasSizeFor(positionsRef.current, NODE_W, NODE_H, CANVAS_W, CANVAS_H);
          return {
            ...positionsRef.current,
            [id]: findFreeNodePosition(positionsRef.current, currentCanvas.width, currentCanvas.height, NODE_W, NODE_H),
          };
        })();
    positionsRef.current = nextPositions;
    setPositions(nextPositions);
    edit((draft) => {
      draft.spec.nodes.push(node);
      draft.spec.layout = { ...(draft.spec.layout ?? {}), direction: layoutDirection, positions: nextPositions };
    });
    setSelection({ kind: "node", id });
  }

  function deleteNode(id: string) {
    const removedFlowIds = new Set(flows.filter((flow) => flow.from === id || flow.to === id).map((flow) => flow.id));
    edit((next) => {
      next.spec.nodes = next.spec.nodes.filter((node) => node.id !== id);
      next.spec.flows = next.spec.flows.filter((flow) => flow.from !== id && flow.to !== id);
      for (const node of next.spec.nodes) {
        if (node.defaultFlow && removedFlowIds.has(node.defaultFlow)) node.defaultFlow = "";
        if (node.type === "exclusiveGateway") {
          normalizeGatewayBranches(next.spec.nodes, next.spec.flows, node.id, undefined, conditionVarOptions);
        }
      }
      if (next.spec.timers) next.spec.timers = next.spec.timers.filter((timer) => timer.attachedTo !== id);
      if (next.spec.layout?.positions) delete next.spec.layout.positions[id];
    });
    if (selection?.kind === "node" && selection.id === id) setSelection(null);
  }

  function nodeName(id: string): string {
    const node = nodes.find((item) => item.id === id);
    return node ? labelFor(node) : id;
  }

  function addFlow(from: string, to: string, extra?: { fromSide?: PortSide; toSide?: PortSide }): boolean {
    const check = checkFlowConnection(from, to, nodes, flows);
    if (!check.ok) { setError(check.reason ?? "无法建立连线"); return false; }
    const flow: DesignerProcessFlow = { id: `flow.${suffix()}`, from, to };
    const sourceIsGateway = nodes.find((node) => node.id === from)?.type === "exclusiveGateway";
    edit((next) => {
      next.spec.flows.push(flow);
      if (sourceIsGateway) {
        normalizeGatewayBranches(next.spec.nodes, next.spec.flows, from, undefined, conditionVarOptions);
      }
    });
    if (extra?.fromSide || extra?.toSide) {
      setRoutePorts((previous) => ({ ...previous, [flow.id]: { fromSide: extra?.fromSide, toSide: extra?.toSide } }));
    }
    setSelection({ kind: "flow", id: flow.id });
    setMessage(sourceIsGateway
      ? `已添加网关分支：${nodeName(from)} → ${nodeName(to)}（非默认分支已自动填入示例条件，可在右侧修改）`
      : `已添加流向：${nodeName(from)} → ${nodeName(to)}`);
    return true;
  }

  function removeFlow(flowId: string) {
    const target = flows.find((flow) => flow.id === flowId);
    edit((next) => {
      next.spec.flows = next.spec.flows.filter((flow) => flow.id !== flowId);
      for (const node of next.spec.nodes) {
        if (node.defaultFlow === flowId) node.defaultFlow = "";
        if (node.type === "exclusiveGateway") {
          normalizeGatewayBranches(next.spec.nodes, next.spec.flows, node.id, undefined, conditionVarOptions);
        }
      }
    });
    setRoutePorts((previous) => {
      const copy = { ...previous };
      delete copy[flowId];
      return copy;
    });
    if (selection?.kind === "flow" && selection.id === flowId) setSelection(null);
    if (target) setMessage(`已删除连线：${nodeName(target.from)} → ${nodeName(target.to)}`);
  }

  function updateFlowEndpoints(flowId: string, patch: { from?: string; to?: string }) {
    const current = flows.find((flow) => flow.id === flowId);
    if (!current) return;
    const nextFrom = patch.from ?? current.from;
    const nextTo = patch.to ?? current.to;
    const check = checkFlowConnection(nextFrom, nextTo, nodes, flows, flowId);
    if (!check.ok) { setError(check.reason ?? "无法修改连线端点"); return; }
    edit((next) => {
      const flow = next.spec.flows.find((item) => item.id === flowId);
      if (flow) { flow.from = nextFrom; flow.to = nextTo; }
      if (nextFrom !== current.from) {
        const oldSource = next.spec.nodes.find((node) => node.id === current.from);
        if (oldSource?.defaultFlow === flowId) oldSource.defaultFlow = "";
        for (const sourceId of [current.from, nextFrom]) {
          normalizeGatewayBranches(next.spec.nodes, next.spec.flows, sourceId, undefined, conditionVarOptions);
        }
      } else {
        normalizeGatewayBranches(next.spec.nodes, next.spec.flows, nextFrom, undefined, conditionVarOptions);
      }
    });
    setRoutePorts((previous) => {
      const copy = { ...previous };
      delete copy[flowId];
      return copy;
    });
    setError(null);
    setMessage(`流向已调整：${nodeName(nextFrom)} → ${nodeName(nextTo)}`);
  }

  function reverseFlow(flow: DesignerProcessFlow) {
    updateFlowEndpoints(flow.id, { from: flow.to, to: flow.from });
  }

  function setDefaultFlowById(flowId: string) {
    const flow = flows.find((item) => item.id === flowId);
    if (!flow) return;
    const source = nodes.find((node) => node.id === flow.from);
    if (!source || source.type !== "exclusiveGateway") return;
    edit((next) => {
      normalizeGatewayBranches(next.spec.nodes, next.spec.flows, flow.from, flow.id, conditionVarOptions);
    });
    setMessage(`已将「${nodeName(flow.from)} → ${nodeName(flow.to)}」设为该排他网关的默认分支（默认分支不附带条件，其余分支已保留/补齐条件）`);
  }

  function setDefaultFlow(flow: DesignerProcessFlow) {
    setDefaultFlowById(flow.id);
  }

  function setFlowCondition(flowId: string, condition: Record<string, unknown> | undefined) {
    edit((next) => {
      const flow = next.spec.flows.find((item) => item.id === flowId);
      if (!flow) return;
      if (condition === undefined) delete flow.condition;
      else flow.condition = condition;
    });
  }

  function fillStarterCondition(flowId: string) {
    const starter = defaultConditionFor(conditionVarOptions);
    if (!starter) {
      setError("当前项目还没有可用的表单字段或已声明流程变量，无法生成条件；请先在表单设计器添加字段或声明流程变量。");
      return;
    }
    setFlowCondition(flowId, starter);
    setMessage("已填入示例条件，可在右侧下拉框与输入框中继续调整");
  }

  function setRouteSide(flowId: string, sideKey: "fromSide" | "toSide", side: PortSide | "") {
    setRoutePorts((previous) => ({
      ...previous,
      [flowId]: { ...previous[flowId], [sideKey]: side || undefined },
    }));
  }


  function canvasPoint(clientX: number, clientY: number): Point {
    const rect = viewportContainerRef.current?.getBoundingClientRect();
    return rect ? clientToWorld(clientX, clientY, viewportRef.current, { left: rect.left, top: rect.top }) : { x: 0, y: 0 };
  }

  function startPortConnect(event: React.PointerEvent<HTMLSpanElement>, id: string, side: PortSide) {
    if (event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();
    const sourceNode = nodes.find((node) => node.id === id);
    if (sourceNode?.type === "endEvent") {
      setError(`结束节点「${labelFor(sourceNode)}」不能有流出连线`);
      return;
    }
    linkDragRef.current = { from: id, fromSide: side, startX: event.clientX, startY: event.clientY, moved: false };
    const cursor = canvasPoint(event.clientX, event.clientY);
    setDraftLink({ from: id, fromSide: side, cursor, ok: false });
    setError(null);
  }

  useEffect(() => {
    function targetUnderPointer(clientX: number, clientY: number): { id: string; side?: PortSide } | null {
      const stack = document.elementsFromPoint(clientX, clientY);
      const nodeEl = stack.map((el) => el.closest<HTMLElement>("[data-node-id]")).find(Boolean) ?? null;
      if (!nodeEl) return null;
      const portEl = stack.map((el) => el.closest<HTMLElement>("[data-port-side]")).find((el) => el && nodeEl.contains(el));
      const rawSide = portEl?.dataset.portSide;
      const side = PORT_SIDES.find((item) => item === rawSide);
      return { id: nodeEl.dataset.nodeId ?? "", side };
    }
    function onPointerMove(event: PointerEvent) {
      const drag = linkDragRef.current;
      if (!drag) return;
      if (Math.hypot(event.clientX - drag.startX, event.clientY - drag.startY) > 5) drag.moved = true;
      const rect = viewportContainerRef.current?.getBoundingClientRect();
      const cursor = rect
        ? clientToWorld(event.clientX, event.clientY, viewportRef.current, { left: rect.left, top: rect.top })
        : { x: 0, y: 0 };
      const hit = targetUnderPointer(event.clientX, event.clientY);
      const graph = graphRef.current;
      if (hit && hit.id !== drag.from) {
        const check = checkFlowConnection(drag.from, hit.id, graph.nodes, graph.flows);
        setDraftLink({ from: drag.from, fromSide: drag.fromSide, toId: hit.id, toSide: hit.side, cursor, ok: check.ok, reason: check.reason });
      } else {
        setDraftLink({ from: drag.from, fromSide: drag.fromSide, cursor, ok: false, reason: hit ? "不能连接节点到自身" : undefined });
      }
    }
    function onPointerUp(event: PointerEvent) {
      const drag = linkDragRef.current;
      if (!drag) return;
      linkDragRef.current = null;
      setDraftLink(null);
      if (!drag.moved) {
        setMessage("请按住端口拖动到目标节点松开完成连线");
        return;
      }
      const hit = targetUnderPointer(event.clientX, event.clientY);
      if (hit && hit.id) actionsRef.current.addFlow(drag.from, hit.id, { fromSide: drag.fromSide, toSide: hit.side });
    }
    window.addEventListener("pointermove", onPointerMove);
    window.addEventListener("pointerup", onPointerUp);
    return () => {
      window.removeEventListener("pointermove", onPointerMove);
      window.removeEventListener("pointerup", onPointerUp);
    };
  }, []);

  actionsRef.current = { addFlow };

  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      const target = event.target as HTMLElement | null;
      const tag = target?.tagName;
      if (event.key === "Escape") {
        if (linkDragRef.current) { linkDragRef.current = null; setDraftLink(null); setMessage("已取消正在拖出的连线"); }
        return;
      }
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || target?.isContentEditable) return;
      if ((event.key === "Delete" || event.key === "Backspace") && selection) {
        event.preventDefault();
        if (selection.kind === "flow") removeFlow(selection.id);
        else deleteNode(selection.id);
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  });

  function fitPositionsToView(targetPositions: Record<string, Point>, size = viewportSize) {
    const bounds = contentBounds(targetPositions, NODE_W, NODE_H, canvasSize.width, canvasSize.height);
    setViewport(fitToViewport(bounds, size.width, size.height, { padding: 44, maxScale: 1.2, minScale: 0.1 }));
  }

  function fitToView() {
    fitPositionsToView(positions);
  }

  function resetActualSize() {
    const bounds = contentBounds(positions, NODE_W, NODE_H, canvasSize.width, canvasSize.height);
    const center = { x: bounds.x + bounds.width / 2, y: bounds.y + bounds.height / 2 };
    setViewport(viewportCenteredOn(center, { scale: 1, x: 0, y: 0 }, viewportSize.width, viewportSize.height));
  }

  function zoomByFactor(factor: number) {
    setViewport((previous) => zoomAtPoint(previous, previous.scale * factor, { x: viewportSize.width / 2, y: viewportSize.height / 2 }));
  }

  function applyFlowLayout(direction: "LR" | "TB" = layoutDirection) {
    setLayoutMode("auto");
    const nextPositions = layoutByFlowDirection(nodes, flows, CANVAS_W, CANVAS_H, NODE_W, NODE_H, direction);
    commitPositions(nextPositions, direction);
    fitPositionsToView(nextPositions);
    setMessage(direction === "TB"
      ? "已按流向自动布局（纵向 上 → 下）并保存到流程草稿坐标（提交 H2 审核后持久化生效）"
      : "已按流向自动布局（横向 左 → 右）并保存到流程草稿坐标（提交 H2 审核后持久化生效）");
  }

  useEffect(() => {
    const el = viewportContainerRef.current;
    if (!el) return;
    const updateSize = () => setViewportSize({ width: el.clientWidth, height: el.clientHeight });
    updateSize();
    const observer = new ResizeObserver(updateSize);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (initialFitRef.current || viewportSize.width <= 0) return;
    initialFitRef.current = true;
    fitPositionsToView(positions, viewportSize);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [viewportSize]);

  useEffect(() => {
    const el = viewportContainerRef.current;
    if (!el) return;
    function onWheel(event: WheelEvent) {
      event.preventDefault();
      const unit = event.deltaMode === 1 ? 16 : 1;
      const factor = Math.exp(-event.deltaY * unit * 0.0015);
      const rect = el!.getBoundingClientRect();
      const anchor = { x: event.clientX - rect.left, y: event.clientY - rect.top };
      setViewport((previous) => zoomAtPoint(previous, previous.scale * factor, anchor));
    }
    el.addEventListener("wheel", onWheel, { passive: false });
    return () => el.removeEventListener("wheel", onWheel);
  }, []);

  function onViewportPointerDown(event: React.PointerEvent<HTMLDivElement>) {
    const targetEl = event.target as Element;
    if (targetEl.closest(".canvas-viewport-controls") || targetEl.closest(".canvas-minimap") || targetEl.closest(".process-interactive")) return;
    const onNode = Boolean(targetEl.closest("[data-node-id]"));
    const leftPan = event.button === 0 && (panMode || !onNode);
    const middlePan = event.button === 1;
    if (!leftPan && !middlePan) return;
    if (!onNode && event.button === 0) setSelection(null);
    event.preventDefault();
    panDragRef.current = { pointerId: event.pointerId, startX: event.clientX, startY: event.clientY, startViewport: viewport };
    setIsPanning(true);
    event.currentTarget.setPointerCapture(event.pointerId);
  }

  function onViewportPointerMove(event: React.PointerEvent<HTMLDivElement>) {
    const pan = panDragRef.current;
    if (!pan || pan.pointerId !== event.pointerId) return;
    setViewport(panViewport(pan.startViewport, event.clientX - pan.startX, event.clientY - pan.startY));
  }

  function endViewportPan(event: React.PointerEvent<HTMLDivElement>) {
    if (!panDragRef.current || panDragRef.current.pointerId !== event.pointerId) return;
    panDragRef.current = null;
    setIsPanning(false);
    try { event.currentTarget.releasePointerCapture(event.pointerId); } catch { /* already released */ }
  }

  function moveFromMinimap(clientX: number, clientY: number) {
    const svg = minimapSvgRef.current;
    if (!svg) return;
    const rect = svg.getBoundingClientRect();
    const pointInMap = { x: clientX - rect.left, y: clientY - rect.top };
    const mapping = minimapMapping(mergeBounds(
      contentBounds(positions, NODE_W, NODE_H, canvasSize.width, canvasSize.height),
      { x: -viewport.x / viewport.scale, y: -viewport.y / viewport.scale, width: viewportSize.width / viewport.scale, height: viewportSize.height / viewport.scale },
    ), MINI_W, MINI_H, 8);
    const world = minimapToWorld(pointInMap, mapping);
    setViewport((previous) => viewportCenteredOn(world, previous, viewportSize.width, viewportSize.height));
  }

  function onMinimapPointerDown(event: React.PointerEvent<HTMLDivElement>) {
    if (event.button !== 0) return;
    event.preventDefault();
    event.stopPropagation();
    miniDragRef.current = true;
    event.currentTarget.setPointerCapture(event.pointerId);
    moveFromMinimap(event.clientX, event.clientY);
  }

  function onMinimapPointerMove(event: React.PointerEvent<HTMLDivElement>) {
    if (!miniDragRef.current) return;
    event.stopPropagation();
    moveFromMinimap(event.clientX, event.clientY);
  }

  function endMinimapPointer(event: React.PointerEvent<HTMLDivElement>) {
    if (!miniDragRef.current) return;
    miniDragRef.current = false;
    try { event.currentTarget.releasePointerCapture(event.pointerId); } catch { /* already released */ }
  }

  useEffect(() => {
    // Default auto mode derives positions from flow topology; manual mode follows persisted/draft coordinates.
    if (dragRef.current) return;
    const dir = doc.spec.layout?.direction ?? "LR";
    const next = layoutMode === "auto"
      ? layoutByFlowDirection(nodes, flows, CANVAS_W, CANVAS_H, NODE_W, NODE_H, dir)
      : resolveSavedPositions(doc.spec.layout?.positions, nodes, flows, CANVAS_W, CANVAS_H, NODE_W, NODE_H, dir);
    if (!positionsEqual(positionsRef.current, next)) {
      positionsRef.current = next;
      setPositions(next);
    }
    if (dir !== layoutDirection) setLayoutDirection(dir);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [doc, layoutMode]);


  useEffect(() => {
    if (!selection) return;
    const exists = selection.kind === "node"
      ? nodes.some((node) => node.id === selection.id)
      : flows.some((flow) => flow.id === selection.id);
    if (!exists) setSelection(null);
  }, [selection, nodes, flows]);

  function focusNodeInView(id: string) {
    const pos = positions[id];
    if (!pos) return;
    setViewport((previous) => viewportCenteredOn(
      { x: pos.x + NODE_W / 2, y: pos.y + NODE_H / 2 },
      previous,
      viewportSize.width,
      viewportSize.height,
    ));
  }

  function onNodePointerDown(event: React.PointerEvent<HTMLDivElement>, id: string) {
    if (event.button !== 0 || panMode) return;
    if ((event.target as HTMLElement).closest("[data-port-side]")) return;
    if (!positions[id] || !viewportContainerRef.current) return;
    event.stopPropagation();
    const rect = viewportContainerRef.current.getBoundingClientRect();
    const world = clientToWorld(event.clientX, event.clientY, viewportRef.current, { left: rect.left, top: rect.top });
    dragRef.current = { id, dx: world.x - positions[id].x, dy: world.y - positions[id].y, moved: false };
    event.currentTarget.setPointerCapture(event.pointerId);
    setSelection({ kind: "node", id });
  }

  function onNodePointerMove(event: React.PointerEvent<HTMLDivElement>) {
    const drag = dragRef.current;
    if (!drag || !viewportContainerRef.current) return;
    const rect = viewportContainerRef.current.getBoundingClientRect();
    const world = clientToWorld(event.clientX, event.clientY, viewportRef.current, { left: rect.left, top: rect.top });
    const next = {
      ...positionsRef.current,
      [drag.id]: {
        x: Math.max(0, Math.round(world.x - drag.dx)),
        y: Math.max(0, Math.round(world.y - drag.dy)),
      },
    };
    if (next[drag.id].x !== positionsRef.current[drag.id]?.x || next[drag.id].y !== positionsRef.current[drag.id]?.y) {
      drag.moved = true;
      positionsRef.current = next;
      setPositions(next);
    }
  }

  function endDrag(event: React.PointerEvent<HTMLDivElement>) {
    const drag = dragRef.current;
    if (drag) {
      try { event.currentTarget.releasePointerCapture(event.pointerId); } catch { /* pointer capture already released */ }
      if (drag.moved) {
        if (layoutMode === "auto") {
          // Dragging a node expresses manual placement intent; persist current positions and leave auto mode.
          commitPositions(positionsRef.current, layoutDirection);
          setLayoutMode("manual");
          setMessage("已切换为手动布局，节点坐标已保存到流程草稿（点击「自动布局」可恢复按流向排列）");
        } else {
          commitPositions(positionsRef.current);
          setMessage("节点坐标已保存到流程草稿（随自动草稿保存；提交候选变更并通过 H2 审核后持久化到工件版本）");
        }
      }
    }
    dragRef.current = null;
  }

  function updateNode(patch: Partial<DesignerProcessNode>) {
    if (!selectedNode) return;
    edit((next) => {
      const node = next.spec.nodes.find((item) => item.id === selectedNode.id);
      if (node) Object.assign(node, patch);
    });
  }

  function setTimer(minutes: string) {
    if (!selectedNode) return;
    if (!minutes.trim()) {
      edit((next) => { next.spec.timers = (next.spec.timers ?? []).filter((timer) => timer.attachedTo !== selectedNode.id); });
      return;
    }
    edit((next) => {
      next.spec.timers = next.spec.timers ?? [];
      const existing = next.spec.timers.find((timer) => timer.attachedTo === selectedNode.id);
      if (existing) existing.duration = minutes;
      else next.spec.timers.push({ id: `timer.${suffix()}`, attachedTo: selectedNode.id, duration: minutes });
    });
  }

  function setApprovalMode(mode: ApprovalMode) {
    if (!selectedNode) return;
    edit((next) => {
      const node = next.spec.nodes.find((item) => item.id === selectedNode.id);
      if (!node) return;
      if (mode === "single") {
        delete node.approvalMode;
        delete node.requiredApprovals;
      } else {
        node.approvalMode = mode;
        if (mode === "ratio") node.requiredApprovals = normalizeRequiredApprovals(node.requiredApprovals ?? 1);
        else delete node.requiredApprovals;
      }
    });
    const option = APPROVAL_MODE_OPTIONS.find((item) => item.value === mode);
    setMessage(mode === "single"
      ? "审批方式：单人审批（按节点审批人生成一条待办）"
      : `审批方式：${option?.label ?? mode}（按应用角色全部持有人逐人生成待办）`);
  }

  function setRequiredApprovals(value: string) {
    if (!selectedNode) return;
    edit((next) => {
      const node = next.spec.nodes.find((item) => item.id === selectedNode.id);
      if (node) node.requiredApprovals = normalizeRequiredApprovals(value);
    });
  }

  function setAssignmentKind(kind: string) {
    if (!selectedNode) return;
    const resetApproval = kind !== "role" && isMultiApprovalMode(approvalModeOf(selectedNode));
    edit((next) => {
      const node = next.spec.nodes.find((item) => item.id === selectedNode.id);
      if (!node) return;
      node.assignment = { ...node.assignment, kind };
      if (resetApproval) {
        delete node.approvalMode;
        delete node.requiredApprovals;
      }
    });
    if (resetApproval) setMessage("会签 / 或签 / 比例会签仅支持应用角色（按角色持有人逐人生成待办），审批方式已重置为单人审批。");
  }

  function documentWithCurrentLayout(): DesignerProcessDocument {
    const next = clone(doc);
    next.spec.layout = { direction: layoutDirection, positions: positionsRef.current };
    return next;
  }

  async function validateNow(candidateDoc: DesignerProcessDocument): Promise<ProcessValidationResult | null> {
    const response = await fetch(`/api/lowcode/processes/validate?projectId=${projectId}`, {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(candidateDoc),
    });
    if (!response.ok) return null;
    const result = (await response.json()) as ProcessValidationResult;
    setValidation(result);
    return result;
  }

  async function submitCandidate() {
    setBusy(true); setError(null); setMessage(null);
    try {
      const candidateDoc = documentWithCurrentLayout();
      const current = await validateNow(candidateDoc);
      if (!current) throw new Error("校验 API 失败");
      if (!current.valid) {
        const summary = current.findings.slice(0, 3)
          .map((f) => `${explainProcessFinding(f).title}（${f.code}）`).join("；");
        findingsPanelRef.current?.scrollIntoView({ behavior: "smooth", block: "nearest" });
        throw new Error(`流程定义未通过 G0–G2 校验（共 ${current.findings.length} 项）：${summary}${current.findings.length > 3 ? " 等" : ""}。下方「实时校验」已列出中文修复指引，点击条目可定位到对应节点或连线。`);
      }
      const response = await fetch(`/api/projects/${projectId}/change-sets`, {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          intent: `流程设计器：${doc.spec.processKey || "未命名流程"}`,
          baseRevision,
          operations: [{ artifactId, op: "replace", path: "/spec", value: candidateDoc.spec }],
        }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `提交候选失败（HTTP ${response.status}）`);
      }
      const changeSet = (await response.json()) as { id: string };
      const run = await fetch(`/api/change-sets/${changeSet.id}/validate`, { method: "POST" });
      if (!run.ok) throw new Error("候选已创建，但 validate 失败；请在候选页重试");
      router.push(`/change-sets/${changeSet.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "提交失败");
    } finally { setBusy(false); }
  }

  function addTimerIfMissing() {
    if (!selectedNode) return;
    setTimer("PT24H");
  }

  function flowTargetName(flowId: string): string {
    const flow = flows.find((item) => item.id === flowId);
    return flow ? `${nodeName(flow.from)} → ${nodeName(flow.to)}` : flowId;
  }

  function nodeRect(id: string) {
    const pos = positions[id];
    return pos ? { x: pos.x, y: pos.y, width: NODE_W, height: NODE_H } : null;
  }
  const flowRoutes = flows.flatMap((flow) => {
    const fromRect = nodeRect(flow.from);
    const toRect = nodeRect(flow.to);
    if (!fromRect || !toRect) return [];
    const portOverride = routePorts[flow.id] ?? {};
    const route = buildOrthogonalRoute(fromRect, toRect, portOverride);
    const kind = flowKindLabel(flow, nodes);
    const conditionText = describeCondition(flow.condition);
    return [{ flow, route, title: conditionText ? `${kind}：${conditionText}` : kind }];
  });
  const draftGeometry = (() => {
    if (!draftLink) return null;
    const fromRect = nodeRect(draftLink.from);
    if (!fromRect) return null;
    if (draftLink.toId) {
      const toRect = nodeRect(draftLink.toId);
      if (toRect) return buildOrthogonalRoute(fromRect, toRect, { fromSide: draftLink.fromSide, toSide: draftLink.toSide });
    }
    const start = portPoint(fromRect, draftLink.fromSide);
    const midX = (start.x + draftLink.cursor.x) / 2;
    const points = [start, { x: midX, y: start.y }, { x: midX, y: draftLink.cursor.y }, draftLink.cursor];
    return { d: polylinePath(points), points, start, end: draftLink.cursor };
  })();
  const reverseCheck = selectedFlow ? checkFlowConnection(selectedFlow.to, selectedFlow.from, nodes, flows, selectedFlow.id) : null;
  const selectedFlowSource = selectedFlow ? nodes.find((node) => node.id === selectedFlow.from) : null;
  const orderedNodes = orderNodesByFlow(nodes, flows);
  const orderedFlows = orderFlowsByFlow(nodes, flows);
  const visibleWorldRect = {
    x: -viewport.x / viewport.scale,
    y: -viewport.y / viewport.scale,
    width: viewportSize.width / viewport.scale,
    height: viewportSize.height / viewport.scale,
  };
  const miniMapBounds = mergeBounds(contentBounds(positions, NODE_W, NODE_H, canvasSize.width, canvasSize.height), visibleWorldRect);
  const miniMap = minimapMapping(miniMapBounds, MINI_W, MINI_H, 8);
  const miniViewportRect = {
    x: miniMap.offsetX + visibleWorldRect.x * miniMap.scale,
    y: miniMap.offsetY + visibleWorldRect.y * miniMap.scale,
    width: visibleWorldRect.width * miniMap.scale,
    height: visibleWorldRect.height * miniMap.scale,
  };

  return (
    <div>
      <section className="designer-toolbar panel">
        <div>
          <p className="eyebrow">PROCESSKEY</p>
          <strong>{doc.spec.processKey}</strong>
        </div>
        <span className="pill subtle">base rev {baseRevision}</span>
        <span className="pill subtle">artifact rev {revisionNo}</span>
        <div className="designer-toolbar-actions">
          <a className="btn secondary" href={`/history/${artifactId}`}>版本历史 →</a>
          <button className="btn primary" type="button" onClick={submitCandidate} disabled={busy}>
            {busy ? "校验并提交中…" : "提交候选变更（H2 审核）"}
          </button>
        </div>
      </section>
      <LockPanel projectId={projectId} artifactId={artifactId} defaultPath={suggestionPath} />
      <DesignerHistoryControls history={history} />
      <LocalSuggestionPanel artifactId={artifactId} defaultSelectionPath={suggestionPath} />
      {message && <div className="notice">{message}</div>}
      {error && <div className="notice warn">{error}</div>}

      <div className="process-designer-grid">
        <div className="stack">
          <div className={`panel process-canvas-panel${draftLink ? " dragging-link" : ""}`}>
            <div className="section-head">
              <div><p className="eyebrow">PROCESS CANVAS</p><h2>流程画布</h2></div>
              <span className="muted">按住节点端口拖到目标建连线 · {nodes.length} 节点 · {flows.length} 条连线</span>
            </div>
            <div className="flow-legend">
              <span><i className="legend-line solid" />顺序流向</span>
              <span><i className="legend-line dashed" />条件流向</span>
              <span className="muted">终点箭头指示流向 · 选中连线点 × 删除 · 坐标随草稿自动保存</span>
            </div>
            <div className={`process-canvas-viewport${isPanning ? " panning" : ""}${panMode ? " pan-mode" : ""}`}
                 ref={viewportContainerRef} style={{ height: VIEWPORT_H }}
                 onPointerDown={onViewportPointerDown} onPointerMove={onViewportPointerMove}
                 onPointerUp={endViewportPan} onPointerCancel={endViewportPan}>
              <div className="process-canvas-world"
                   style={{ width: canvasSize.width, height: canvasSize.height, transform: `translate(${viewport.x}px, ${viewport.y}px) scale(${viewport.scale})` }}>
              <div className="process-canvas" style={{ width: canvasSize.width, height: canvasSize.height }}>
                <svg className="process-edges" width={canvasSize.width} height={canvasSize.height}>
                  <defs>
                    <marker id="process-arrow" markerWidth="10" markerHeight="10" refX="8" refY="4" orient="auto">
                      <path d="M0,0 L8,4 L0,8 z" fill="#6b8f92" />
                    </marker>
                    <marker id="process-arrow-selected" markerWidth="10" markerHeight="10" refX="8" refY="4" orient="auto">
                      <path d="M0,0 L8,4 L0,8 z" fill="#0b6a6e" />
                    </marker>
                  </defs>
                  {flowRoutes.map(({ flow, route, title }) => {
                    const selected = selection?.kind === "flow" && selection.id === flow.id;
                    const hasCondition = flow.condition !== undefined && flow.condition !== null;
                    return (
                      <g key={flow.id} className={`process-edge-group${selected ? " selected" : ""}${hasCondition ? " conditional" : ""}`}>
                        <title>{`${nodeName(flow.from)} → ${nodeName(flow.to)} · ${title} · ${flow.id}`}</title>
                        <path d={route.d} fill="none" stroke="transparent" strokeWidth={18} strokeLinecap="round" strokeLinejoin="round"
                              vectorEffect="non-scaling-stroke"
                              className="process-edge-hit process-interactive"
                              onPointerDown={(event) => event.stopPropagation()}
                              onClick={(event) => { event.stopPropagation(); setSelection({ kind: "flow", id: flow.id }); }} />
                        <path d={route.d} fill="none" vectorEffect="non-scaling-stroke"
                              className={`process-edge-line${hasCondition ? " conditional" : ""}${selected ? " selected" : ""}`}
                              markerEnd={`url(#${selected ? "process-arrow-selected" : "process-arrow"})`} />
                        {selected && (
                          <g className="process-edge-delete process-interactive" role="button" aria-label={`删除连线 ${nodeName(flow.from)} 到 ${nodeName(flow.to)}`}
                             transform={`translate(${route.labelPoint.x} ${route.labelPoint.y})`}
                             onPointerDown={(e) => e.stopPropagation()}
                             onClick={(e) => { e.stopPropagation(); removeFlow(flow.id); }}>
                            <title>{`删除此连线（${nodeName(flow.from)} → ${nodeName(flow.to)}），可通过撤销恢复`}</title>
                            <circle r={10} />
                            <text textAnchor="middle" dominantBaseline="central">×</text>
                          </g>
                        )}
                      </g>
                    );
                  })}
                  {draftGeometry && draftLink && (
                    <g className="process-draft-link">
                      <path d={draftGeometry.d} fill="none"
                            stroke={draftLink.toId ? (draftLink.ok ? "#2e8b57" : "#c0533b") : "#0b6a6e"}
                            strokeWidth={2.5} strokeDasharray="6 4" />
                      <circle cx={draftGeometry.end.x} cy={draftGeometry.end.y} r={5}
                              fill={draftLink.toId && draftLink.ok ? "#2e8b57" : "#0b6a6e"} />
                      <g transform={`translate(${Math.min(canvasSize.width - 150, draftGeometry.end.x + 12)} ${Math.max(24, draftGeometry.end.y - 14)})`}>
                        <rect x={0} y={-13} width={168} height={24} rx={6} fill="#ffffff" stroke="#c9dadc" />
                        <text x={8} y={3} fontSize={11} fill="#2b4c4f">
                          {draftLink.toId ? (draftLink.ok ? "松开左键完成连线" : draftLink.reason ?? "不可连接") : "拖到目标节点松开；Esc 取消"}
                        </text>
                      </g>
                    </g>
                  )}
                </svg>
                {nodes.map((node) => {
                  const isTargetCandidate = draftLink && draftLink.from !== node.id
                    && checkFlowConnection(draftLink.from, node.id, nodes, flows).ok;
                  const isHoveredTarget = draftLink?.toId === node.id;
                  const badge = node.type === "userTask" ? approvalBadge(node) : null;
                  return (
                    <div key={node.id}
                         data-node-id={node.id}
                         className={`process-canvas-node node-${node.type}${selection?.kind === "node" && selection.id === node.id ? " selected" : ""}${isTargetCandidate ? " connect-target" : ""}${isHoveredTarget ? (draftLink.ok ? " connect-drop-ok" : " connect-drop-bad") : ""}`}
                         style={{ left: positions[node.id]?.x ?? 0, top: positions[node.id]?.y ?? 0, width: NODE_W, height: NODE_H }}
                         onPointerDown={(event) => onNodePointerDown(event, node.id)}
                         onPointerMove={onNodePointerMove} onPointerUp={endDrag} onPointerCancel={endDrag}
                         title={`${labelFor(node)} · ${node.id}（${TYPE_FULL_LABEL[node.type] ?? node.type}${badge ? ` · ${badge}` : ""}）`}>
                      <strong title={labelFor(node)}>{labelFor(node)}</strong>
                      <small>{TYPE_FULL_LABEL[node.type] ?? node.type}{badge ? ` · ${badge}` : ""}</small>
                      {node.type !== "endEvent" && PORT_SIDES.map((side) => (
                        <span key={side} role="button" tabIndex={0}
                              data-port-side={side}
                              aria-label={`${labelFor(node)} ${PORT_LABEL[side]}侧连线端口`}
                              title="按住拖出连线到目标节点松开即可连线"
                              className={`process-port port-${side}${draftLink?.from === node.id && draftLink.fromSide === side ? " active" : ""}`}
                              onClick={(event) => { event.preventDefault(); event.stopPropagation(); }}
                              onKeyDown={(event) => {
                                if (event.key === "Enter" || event.key === " ") {
                                  event.preventDefault();
                                  event.stopPropagation();
                                  setMessage("请按住端口拖动到目标节点松开完成连线");
                                }
                              }}
                              onPointerDown={(event) => startPortConnect(event, node.id, side)} />
                      ))}
                    </div>
                  );
                })}
                {nodes.length === 0 && <div className="empty canvas-empty">还没有节点，从下方添加一个开始事件。</div>}
              </div>
              </div>

              <div className="canvas-viewport-controls" role="toolbar" aria-label="画布视图操作">
                <button className={`view-control-btn${panMode ? " active" : ""}`} type="button"
                        aria-pressed={panMode} title="开启后按住节点也可拖动平移画布"
                        onClick={() => setPanMode((value) => !value)}>抓手</button>
                <span className="view-control-divider" />
                <button className="view-control-btn" type="button" aria-label="缩小画布" title="缩小"
                        onClick={() => zoomByFactor(1 / 1.2)}>−</button>
                <button className="view-control-btn zoom-percent" type="button" title="恢复 100% 并居中内容"
                        onClick={resetActualSize}>{Math.round(viewport.scale * 100)}%</button>
                <button className="view-control-btn" type="button" aria-label="放大画布" title="放大"
                        onClick={() => zoomByFactor(1.2)}>＋</button>
                <button className="view-control-btn" type="button" title="按流向自动布局并适应屏幕"
                        onClick={() => applyFlowLayout()}>自动布局</button>
                <button className="view-control-btn" type="button" title="缩放到全部节点可见并居中"
                        onClick={fitToView}>适应屏幕</button>
                <span className="view-control-divider" />
                <button className={`view-control-btn${showMinimap ? " active" : ""}`} type="button"
                        aria-pressed={showMinimap} onClick={() => setShowMinimap((value) => !value)}>小地图</button>
              </div>

              {showMinimap && (
                <div className="canvas-minimap"
                     onPointerDown={onMinimapPointerDown} onPointerMove={onMinimapPointerMove}
                     onPointerUp={endMinimapPointer} onPointerCancel={endMinimapPointer}
                     title="点击或拖动小地图移动主画布视野">
                  <svg ref={minimapSvgRef} width={MINI_W} height={MINI_H} viewBox={`0 0 ${MINI_W} ${MINI_H}`}>
                    {flowRoutes.map(({ flow, route }) => (
                      <path key={`mini-${flow.id}`}
                            d={polylinePath(route.points.map((p) => ({
                              x: miniMap.offsetX + p.x * miniMap.scale,
                              y: miniMap.offsetY + p.y * miniMap.scale,
                            })))}
                            fill="none" stroke="#9ab7b8" strokeWidth={0.8} />
                    ))}
                    {nodes.map((node) => {
                      const pos = positions[node.id] ?? { x: 0, y: 0 };
                      const fill = node.type === "startEvent" ? "#8ed3ba" : node.type === "endEvent" ? "#efb49f"
                        : node.type === "exclusiveGateway" ? "#e4c874" : "#94bfc2";
                      return (
                        <rect key={`mini-node-${node.id}`}
                              x={miniMap.offsetX + pos.x * miniMap.scale} y={miniMap.offsetY + pos.y * miniMap.scale}
                              width={Math.max(3, NODE_W * miniMap.scale)} height={Math.max(2, NODE_H * miniMap.scale)} rx={1.5}
                              fill={selection?.kind === "node" && selection.id === node.id ? "#0b6a6e" : fill} />
                      );
                    })}
                    <rect className="process-minimap-viewport"
                          x={miniViewportRect.x} y={miniViewportRect.y}
                          width={miniViewportRect.width} height={miniViewportRect.height} />
                  </svg>
                  <span className="minimap-caption">小地图 · 点击/拖动导航</span>
                </div>
              )}
            </div>
            <div className="designer-toolbar canvas-flow-toolbar">
              {!nodes.some((n) => n.type === "startEvent") && <button className="btn secondary" type="button" onClick={() => addNode("startEvent")}>+ 开始事件</button>}
              <button className="btn secondary" type="button" onClick={() => addNode("userTask")}>+ 用户任务</button>
              <button className="btn secondary" type="button" onClick={() => addNode("exclusiveGateway")}>+ 排他网关</button>
              <button className="btn secondary" type="button" onClick={() => addNode("endEvent")}>+ 结束事件</button>
              <div className="auto-layout-group">
                <button className="btn primary" type="button" onClick={() => applyFlowLayout()}>自动布局</button>
                <select aria-label="自动布局方向" value={layoutDirection}
                        onChange={(e) => {
                          const dir = e.target.value as "LR" | "TB";
                          setLayoutDirection(dir);
                          applyFlowLayout(dir);
                        }}>
                  <option value="LR">横向（左 → 右）</option>
                  <option value="TB">纵向（上 → 下）</option>
                </select>
              </div>
            </div>
          </div>

          <div className="panel">
            <div className="section-head">
              <div><p className="eyebrow">LIST VIEW</p><h2>列表视图（与画布一致）</h2></div>
              <span className="muted">{nodes.length} 节点 · {flows.length} 连线</span>
            </div>
            <div className="process-list-columns">
              <div>
                <h3>节点（按流向顺序）</h3>
                {orderedNodes.map((node, index) => (
                  <button className="process-list-row" type="button" key={node.id}
                          onClick={() => setSelection({ kind: "node", id: node.id })}>
                    <strong>{index + 1}. {labelFor(node)}</strong><code>{node.id}</code><small>{TYPE_FULL_LABEL[node.type] ?? node.type}{node.type === "userTask" && approvalBadge(node) ? ` · ${approvalBadge(node)}` : ""}</small>
                  </button>
                ))}
              </div>
              <div>
                <h3>连线</h3>
                {orderedFlows.map((flow, index) => (
                  <button className={`process-list-row${selection?.kind === "flow" && selection.id === flow.id ? " selected" : ""}`}
                          type="button" key={flow.id}
                          onClick={() => setSelection({ kind: "flow", id: flow.id })}>
                    <strong>{index + 1}. {nodeName(flow.from)} → {nodeName(flow.to)}</strong>
                    <code>{flow.id}</code>
                    <small>{flowKindLabel(flow, nodes)}{flow.condition ? ` · ${describeCondition(flow.condition)}` : ""}</small>
                  </button>
                ))}
              </div>
            </div>
          </div>
        </div>

        <aside className="stack">
          <div className="panel designer-properties">
            <p className="eyebrow">PROPERTIES</p>
            <div className="property-panel-head">
              <h2>{selectedNode ? "节点属性" : selectedFlow ? "连线属性" : "属性"}</h2>
              {selectedNode && (
                <button className="btn tiny secondary" type="button" onClick={() => focusNodeInView(selectedNode.id)}>定位到画布</button>
              )}
            </div>
            {selectedNode && (
              <div className="designer-property-form">
                <div className="node-property-summary">
                  <span className={`node-type-dot node-dot-${selectedNode.type}`} />
                  <strong title={labelFor(selectedNode)}>{labelFor(selectedNode)}</strong>
                  <span className="pill subtle">{TYPE_FULL_LABEL[selectedNode.type] ?? selectedNode.type}</span>
                </div>
                <p className="fineprint">节点 ID 固定。拖动位置只影响画布布局，不改变 ID 与语义。</p>
                <label><span>节点 ID</span><input readOnly value={selectedNode.id} /></label>
                <label><span>类型</span><input readOnly value={`${TYPE_FULL_LABEL[selectedNode.type] ?? selectedNode.type}（${selectedNode.type}）`} /></label>
                <label><span>名称</span><input value={selectedNode.name ?? ""} placeholder={defaultNameFor(selectedNode.type)}
                                               onChange={(e) => updateNode({ name: e.target.value })} /></label>
                {(!selectedNode.name || !selectedNode.name.trim()) && (
                  <p className="fineprint property-hint-inline">未填写自定义名称，画布当前显示默认名称「{defaultNameFor(selectedNode.type)}」。</p>
                )}
                {selectedNode.type === "userTask" && (
                  <>
                    <label><span>审批人 assignment.kind</span>
                      <select value={selectedNode.assignment?.kind ?? "initiator"}
                              onChange={(e) => setAssignmentKind(e.target.value)}>
                        <option value="initiator">发起人 initiator</option>
                        <option value="role">应用角色 role</option>
                        <option value="user">指定用户 user</option>
                      </select>
                    </label>
                    {selectedNode.assignment?.kind === "role" && (
                      <label><span>角色 ID（roleId）</span><input value={selectedNode.assignment.roleId ?? ""} placeholder="例如 role.approver"
                                                      onChange={(e) => updateNode({ assignment: { ...selectedNode.assignment, kind: "role", roleId: e.target.value } })} />
                        {!selectedNode.assignment.roleId?.trim() && <small className="field-error">请选择「应用角色」后需填写 roleId</small>}
                      </label>
                    )}
                    {selectedNode.assignment?.kind === "user" && (
                      <label><span>用户 ID（userId）</span><input value={selectedNode.assignment.userId ?? ""} placeholder="用户 UUID"
                                                      onChange={(e) => updateNode({ assignment: { ...selectedNode.assignment, kind: "user", userId: e.target.value } })} />
                        {!selectedNode.assignment.userId?.trim() && <small className="field-error">请选择「指定用户」后需填写 userId</small>}
                      </label>
                    )}
                    <label><span>审批方式（approvalMode）</span>
                      <select value={approvalModeOf(selectedNode)} onChange={(e) => setApprovalMode(e.target.value as ApprovalMode)}>
                        {APPROVAL_MODE_OPTIONS.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
                      </select>
                    </label>
                    {isMultiApprovalMode(approvalModeOf(selectedNode)) && (
                      <>
                        {selectedNode.assignment?.kind !== "role" && (
                          <small className="field-error">会签 / 或签 / 比例会签仅支持「应用角色 role」审批人（按角色持有人逐人生成待办），请先切换审批人或把审批方式改回单人审批。</small>
                        )}
                        {approvalModeOf(selectedNode) === "ratio" && (
                          <label><span>通过所需人数（requiredApprovals）</span>
                            <input type="number" min={1} step={1} value={normalizeRequiredApprovals(selectedNode.requiredApprovals)}
                                   onChange={(e) => setRequiredApprovals(e.target.value)} />
                          </label>
                        )}
                        <p className="fineprint">
                          {APPROVAL_MODE_OPTIONS.find((option) => option.value === approvalModeOf(selectedNode))?.hint}
                          待办按项目内该应用角色的全部持有人逐人生成；角色无人持有时回退给发起人单人办理。
                        </p>
                      </>
                    )}
                    <label><span>绑定表单（formRef）</span>
                      <select value={selectedNode.formRef ?? ""} onChange={(e) => updateNode({ formRef: e.target.value || undefined })}>
                        <option value="">（使用实体默认表单）</option>
                        {selectedNode.formRef && !formKeys.includes(selectedNode.formRef) && (
                          <option value={selectedNode.formRef}>{selectedNode.formRef}（当前引用）</option>
                        )}
                        {formKeys.map((key) => <option key={key} value={key}>{key}</option>)}
                      </select>
                    </label>
                    <section className="designer-property-group">
                      <p className="eyebrow">SLA TIMER</p>
                      {timers.find((timer) => timer.attachedTo === selectedNode.id) ? (
                        <div className="form-row">
                          <label><span>duration (ISO 8601)</span>
                            <input value={timers.find((timer) => timer.attachedTo === selectedNode.id)?.duration ?? ""}
                                   onChange={(e) => setTimer(e.target.value)} placeholder="PT24H" /></label>
                          <button className="btn tiny" type="button" onClick={() => setTimer("")}>删除 timer</button>
                        </div>
                      ) : <button className="btn secondary" type="button" onClick={addTimerIfMissing}>添加 PT24H timer</button>}
                      <p className="fineprint">时限会生成 timer；v1 ProcessDef 没有独立通知字段，运行通知由任务待办系统承担。</p>
                    </section>
                  </>
                )}
                {selectedNode.type === "exclusiveGateway" && (
                  <label><span>默认分支（defaultFlow）</span>
                    <select value={selectedNode.defaultFlow ?? ""} onChange={(e) => { if (e.target.value) setDefaultFlowById(e.target.value); }}>
                      <option value="">（未设置）</option>
                      {orderedFlows.filter((flow) => flow.from === selectedNode.id).map((flow) => (
                        <option key={flow.id} value={flow.id}>→ {nodeName(flow.to)}</option>
                      ))}
                    </select>
                    <small className="property-hint-inline">默认分支不附带条件；切换后其余流出分支若无条件会自动补入示例条件。</small>
                  </label>
                )}
                <button className="btn secondary" type="button" onClick={() => deleteNode(selectedNode.id)}>删除节点</button>
              </div>
            )}
            {selectedFlow && (
              <div className="designer-property-form">
                <label><span>连线 ID</span><input readOnly value={selectedFlow.id} /></label>
                <div className="flow-direction-summary">
                  <strong>{nodeName(selectedFlow.from)} → {nodeName(selectedFlow.to)}</strong>
                  <span className="pill subtle">{flowKindLabel(selectedFlow, nodes)}</span>
                </div>
                <div className="flow-endpoint-grid">
                  <label><span>流向起点（from）</span>
                    <select value={selectedFlow.from} onChange={(e) => updateFlowEndpoints(selectedFlow.id, { from: e.target.value })}>
                      {nodes.map((node) => <option key={node.id} value={node.id}>{labelFor(node)}（{node.id}）</option>)}
                    </select>
                  </label>
                  <label><span>流向终点（to）</span>
                    <select value={selectedFlow.to} onChange={(e) => updateFlowEndpoints(selectedFlow.id, { to: e.target.value })}>
                      {nodes.map((node) => <option key={node.id} value={node.id}>{labelFor(node)}（{node.id}）</option>)}
                    </select>
                  </label>
                </div>
                <div className="flow-action-row">
                  <button className="btn tiny secondary" type="button" onClick={() => reverseFlow(selectedFlow)}
                          disabled={!reverseCheck?.ok} title={reverseCheck?.ok ? "交换起点与终点，反转流向" : reverseCheck?.reason}>
                    反向连线（to → from）
                  </button>
                  {selectedFlowSource?.type === "exclusiveGateway" && (
                    selectedFlowSource.defaultFlow === selectedFlow.id ? (
                      <span className="pill">当前为默认分支</span>
                    ) : (
                      <button className="btn tiny secondary" type="button" onClick={() => setDefaultFlow(selectedFlow)}>设为网关默认分支</button>
                    )
                  )}
                </div>
                {selectedFlowSource?.type === "exclusiveGateway" && selectedFlowSource.defaultFlow !== selectedFlow.id && (
                  <p className="fineprint">当前网关默认分支：{selectedFlowSource.defaultFlow
                    ? flowTargetName(selectedFlowSource.defaultFlow)
                    : "（未设置）"}</p>
                )}
                <div className="flow-endpoint-grid">
                  <label><span>画布出线端口</span>
                    <select value={routePorts[selectedFlow.id]?.fromSide ?? ""}
                            onChange={(e) => setRouteSide(selectedFlow.id, "fromSide", e.target.value as PortSide | "")}>
                      <option value="">自动选择</option>
                      {PORT_SIDES.map((side) => <option key={side} value={side}>{PORT_LABEL[side]}侧端口</option>)}
                    </select>
                  </label>
                  <label><span>画布入线端口</span>
                    <select value={routePorts[selectedFlow.id]?.toSide ?? ""}
                            onChange={(e) => setRouteSide(selectedFlow.id, "toSide", e.target.value as PortSide | "")}>
                      <option value="">自动选择</option>
                      {PORT_SIDES.map((side) => <option key={side} value={side}>{PORT_LABEL[side]}侧端口</option>)}
                    </select>
                  </label>
                </div>
                {selectedFlowSource?.type === "exclusiveGateway" && (
                  <div className="condition-builder-block">
                    <div className="flow-action-row">
                      {selectedFlowSource.defaultFlow === selectedFlow.id ? (
                        <span className="pill">默认分支（无条件流转）</span>
                      ) : (
                        <>
                          <button className="btn tiny primary" type="button" onClick={() => fillStarterCondition(selectedFlow.id)}>填入示例条件</button>
                          <button className="btn tiny secondary" type="button" onClick={() => setDefaultFlow(selectedFlow)}>设为默认分支（清除条件）</button>
                        </>
                      )}
                    </div>
                    {(() => {
                      const parsed = parseConditionDraft(selectedFlow.condition);
                      if (selectedFlowSource.defaultFlow !== selectedFlow.id && !selectedFlow.condition) {
                        return <p className="field-error">当前非默认分支缺少条件（G2 会阻断提交）。请点击「填入示例条件」后用下方下拉框修改，或设为默认分支。</p>;
                      }
                      if (parsed) {
                        const valueType = varTypeOf(parsed.varRef);
                        const noValue = parsed.op === "isNull" || parsed.op === "notNull";
                        const varChoices = conditionVarOptions.some((option) => option.ref === parsed.varRef)
                          ? conditionVarOptions
                          : [{ ref: parsed.varRef, label: `${parsed.varRef}（当前引用，不在可用列表中）` }, ...conditionVarOptions];
                        return (
                          <div className="condition-builder">
                            <label><span>条件变量（表单字段或流程变量）</span>
                              <select value={parsed.varRef} onChange={(e) => {
                                const nextType = varTypeOf(e.target.value);
                                const nextValue = nextType === "boolean" ? "true" : (nextType === "number" || nextType === "currency") ? "1" : (valueType === "boolean" || valueType === "number" || valueType === "currency" ? "" : parsed.value);
                                setFlowCondition(selectedFlow.id, buildConditionExpr({ ...parsed, varRef: e.target.value, value: nextValue }, nextType));
                              }}>
                                {varChoices.map((option) => <option key={option.ref} value={option.ref}>{option.label}</option>)}
                              </select>
                            </label>
                            <div className="flow-endpoint-grid">
                              <label><span>运算符</span>
                                <select value={parsed.op} onChange={(e) => setFlowCondition(selectedFlow.id, buildConditionExpr({ ...parsed, op: e.target.value }, valueType))}>
                                  {CONDITION_OP_OPTIONS.map((op) => <option key={op.value} value={op.value}>{op.label}</option>)}
                                </select>
                              </label>
                              {!noValue && (
                                <label><span>{parsed.op === "in" ? "比较值（逗号分隔）" : "比较值"}</span>
                                  {valueType === "boolean" && parsed.op !== "in" ? (
                                    <select value={parsed.value === "true" ? "true" : "false"} onChange={(e) => setFlowCondition(selectedFlow.id, buildConditionExpr({ ...parsed, value: e.target.value }, valueType))}>
                                      <option value="true">是（true）</option>
                                      <option value="false">否（false）</option>
                                    </select>
                                  ) : (
                                    <input type={valueType === "number" || valueType === "currency" ? "number" : "text"}
                                           step={valueType === "currency" ? "0.01" : undefined}
                                           value={parsed.value} placeholder={parsed.op === "in" ? "例如 事假, 病假" : "输入比较值"}
                                           onChange={(e) => setFlowCondition(selectedFlow.id, buildConditionExpr({ ...parsed, value: e.target.value }, valueType))} />
                                  )}
                                </label>
                              )}
                            </div>
                          </div>
                        );
                      }
                      return (
                        <p className="fineprint">当前条件为组合或多层 JSON 结构，请在下方 JSON 编辑器中调整，或点击「填入示例条件」重置为标准条件。</p>
                      );
                    })()}
                  </div>
                )}
                {describeCondition(selectedFlow.condition) && (
                  <div className="notice flow-condition-summary">条件摘要：{describeCondition(selectedFlow.condition)}</div>
                )}
                <details className="condition-json-details" open={selectedFlow.condition !== undefined && parseConditionDraft(selectedFlow.condition) === null}>
                  <summary>{selectedFlowSource?.type === "exclusiveGateway" ? "高级：直接编辑 ConditionExpr JSON" : "编辑连线 condition（ConditionExpr JSON，可留空）"}</summary>
                  <JsonArea key={`${selectedFlow.id}:${JSON.stringify(selectedFlow.condition ?? null)}`} label="condition（ConditionExpr JSON，可留空）" value={selectedFlow.condition}
                            allowEmpty onChange={(value) => edit((next) => {
                              const flow = next.spec.flows.find((item) => item.id === selectedFlow.id);
                              if (flow) { if (value === undefined) delete flow.condition; else flow.condition = value; }
                            })} />
                </details>
                <p className="fineprint">条件变量可使用项目内任意表单字段的 form.&lt;字段key&gt;（与运行时上下文一致），或 spec.variables 中已声明的 process.&lt;key&gt;；
                  条件编辑改动会立即保存到草稿并触发 G2 校验。画布端口位置仅影响视觉布局，提交内容仍为标准 flows 定义。</p>
                <button className="btn secondary" type="button" onClick={() => removeFlow(selectedFlow.id)}>删除连线（Delete）</button>
              </div>
            )}
            {!selectedNode && !selectedFlow && <div className="empty">选择画布或列表中的节点 / 连线。</div>}
          </div>

          <div className="panel" ref={findingsPanelRef}>
            <div className="section-head">
              <div><p className="eyebrow">LIVE VALIDATION</p><h2>实时校验</h2></div>
              {validationBusy ? <span className="pill subtle">校验中…</span> : validation && (
                <span className={`status ${validation.valid ? "status-passed" : "status-blocked"}`}>
                  {validation.valid ? "通过" : `${validation.findings.length} findings`}
                </span>
              )}
            </div>
            {!validation ? <p className="fineprint">等待校验结果。</p> : validation.valid ? (
              <p className="form-success">G0–G2 检查通过。</p>
            ) : validation.findings.map((finding, index) => {
              const info = explainProcessFinding(finding);
              const target = findingSelection(finding, nodes, flows);
              return (
                <div className="finding" key={`${finding.code}-${finding.path}-${index}`}>
                  <strong>{finding.gate} · {info.title}</strong>
                  <code>{finding.code} · {finding.path}</code>
                  <span>{finding.message}</span>
                  <small className="finding-hint">{info.hint}</small>
                  {target && (
                    <button className="btn tiny secondary finding-locate" type="button"
                            onClick={() => {
                              setSelection(target);
                              if (target.kind === "node") focusNodeInView(target.id);
                            }}>
                      定位到{target.kind === "node" ? `节点「${nodeName(target.id)}」` : "该连线"}
                    </button>
                  )}
                </div>
              );
            })}
            <p className="fineprint">G0 检查结构、G1 检查图连通性与网关默认分支/变量来源，G2 检查网关分支条件与变量声明。带「定位」按钮的 finding 点击后会选中对应节点或连线。</p>
          </div>

          <div className="panel">
            <p className="eyebrow">VARIABLES</p>
            <h2>流程变量</h2>
            {(doc.spec.variables ?? []).length === 0 ? <p className="fineprint">没有声明变量。</p> : (
              <div className="role-actions">{(doc.spec.variables ?? []).map((variable) => (
                <code key={variable.key}>{variable.key} : {variable.type}</code>
              ))}</div>
            )}
            <p className="fineprint">可用 form 字段为项目内所有表单字段（与运行时条件上下文一致）；不存在的变量会在实时校验中以 G2 中文提示报告。</p>
          </div>
        </aside>
      </div>
    </div>
  );
}

function JsonArea({ label, value, onChange, allowEmpty }: {
  label: string; value: unknown; onChange: (value: unknown) => void; allowEmpty?: boolean;
}) {
  const [text, setText] = useState(value === undefined ? "" : JSON.stringify(value, null, 2));
  const [localError, setLocalError] = useState<string | null>(null);
  function commit() {
    if (text.trim() === "") {
      if (!allowEmpty) { setLocalError("不能为空"); return; }
      setLocalError(null); onChange(undefined); return;
    }
    try { const parsed = JSON.parse(text) as unknown; setLocalError(null); onChange(parsed); }
    catch { setLocalError("JSON 语法错误"); }
  }
  return (
    <label className="designer-json-field">
      <span>{label}</span>
      <textarea rows={4} spellCheck={false} value={text}
                onChange={(e) => { setText(e.target.value); setLocalError(null); }} onBlur={commit} />
      {localError && <small className="field-error">{localError}</small>}
    </label>
  );
}
