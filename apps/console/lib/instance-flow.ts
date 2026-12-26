export type InstanceFlowNode = { id: string; type: string; name?: string };
export type InstanceFlowEdge = { id: string; from: string; to: string; condition?: unknown };
export type InstanceFlowTask = { nodeId: string; status: string };
export type InstanceFlowInstance = { status: string; currentNodeId?: string | null };

/**
 * Nodes actually reached by the instance: start event, nodes with runtime tasks, the current node,
 * end event of a completed instance, plus exclusive gateways that the token has already passed
 * (inferred backwards from any reached downstream node). Unreached nodes/gateways stay hidden.
 */
export function reachedNodeIds(
  nodes: InstanceFlowNode[],
  flows: InstanceFlowEdge[],
  tasks: InstanceFlowTask[],
  instance: InstanceFlowInstance,
): Set<string> {
  const reached = new Set<string>();
  const taskNodes = new Set(tasks.map((task) => task.nodeId));
  for (const node of nodes) {
    if (node.type === "startEvent") reached.add(node.id);
    else if (taskNodes.has(node.id)) reached.add(node.id);
    else if (node.id === instance.currentNodeId) reached.add(node.id);
    else if (node.type === "endEvent" && instance.status === "completed") reached.add(node.id);
  }
  const gatewayIds = new Set(nodes.filter((node) => node.type === "exclusiveGateway").map((node) => node.id));
  let changed = true;
  while (changed) {
    changed = false;
    for (const flow of flows) {
      if (reached.has(flow.to) && gatewayIds.has(flow.from) && !reached.has(flow.from)) {
        reached.add(flow.from);
        changed = true;
      }
    }
  }
  return reached;
}

export function instanceNodeState(
  node: InstanceFlowNode,
  instance: InstanceFlowInstance,
  tasksByNode: Map<string, InstanceFlowTask[]>,
): { label: string; tone: string } {
  if (node.type === "startEvent") return { label: "已开始", tone: "done" };
  if (node.type === "endEvent") {
    return instance.status === "completed" ? { label: "已完成", tone: "done" } : { label: "未到达", tone: "idle" };
  }
  const tasks = tasksByNode.get(node.id) ?? [];
  if (tasks.some((task) => task.status === "open")) return { label: "进行中", tone: "current" };
  if (tasks.some((task) => task.status === "rejected")) return { label: "已驳回", tone: "rejected" };
  if (tasks.some((task) => task.status === "completed")) return { label: "已完成", tone: "done" };
  if (tasks.some((task) => task.status === "cancelled")) return { label: "已取消", tone: "cancelled" };
  if (node.id === instance.currentNodeId) {
    return instance.status === "running" ? { label: "当前节点", tone: "current" } : { label: "已终止", tone: "cancelled" };
  }
  if (node.type === "exclusiveGateway") return { label: "已通过", tone: "done" };
  return { label: "未到达", tone: "idle" };
}
