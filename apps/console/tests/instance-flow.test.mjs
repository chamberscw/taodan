import test from "node:test";
import assert from "node:assert/strict";
import { instanceNodeState, reachedNodeIds } from "../lib/instance-flow.ts";

const nodes = [
  { id: "start", type: "startEvent" },
  { id: "manager", type: "userTask" },
  { id: "gw", type: "exclusiveGateway" },
  { id: "gm", type: "userTask" },
  { id: "end", type: "endEvent" },
];
const flows = [
  { id: "f1", from: "start", to: "manager" },
  { id: "f2", from: "manager", to: "gw" },
  { id: "f3", from: "gw", to: "gm", condition: { op: "gte" } },
  { id: "f4", from: "gw", to: "end" },
  { id: "f5", from: "gm", to: "end" },
];

test("reachedNodeIds hides unvisited branch tasks and gateways on completed default-branch instance", () => {
  const tasks = [
    { nodeId: "manager", status: "completed" },
    { nodeId: "gw", status: "completed" },
  ];
  const reached = reachedNodeIds(nodes, flows, tasks, { status: "completed", currentNodeId: null });
  assert.deepEqual([...reached].sort(), ["end", "gw", "manager", "start"]);
});

test("reachedNodeIds keeps taken branch and gateway when approval branch was completed", () => {
  const tasks = [
    { nodeId: "manager", status: "completed" },
    { nodeId: "gw", status: "completed" },
    { nodeId: "gm", status: "completed" },
  ];
  const reached = reachedNodeIds(nodes, flows, tasks, { status: "completed", currentNodeId: null });
  assert.deepEqual([...reached].sort(), ["end", "gm", "gw", "manager", "start"]);
});

test("reachedNodeIds hides future nodes/gateways on running instance and keeps current node", () => {
  const tasks = [{ nodeId: "manager", status: "open" }];
  const reached = reachedNodeIds(nodes, flows, tasks, { status: "running", currentNodeId: "manager" });
  assert.deepEqual([...reached].sort(), ["manager", "start"]);
});

test("reachedNodeIds shows gateway when cancelled at gateway and hides unreached end", () => {
  const tasks = [{ nodeId: "manager", status: "completed" }];
  const reached = reachedNodeIds(nodes, flows, tasks, { status: "cancelled", currentNodeId: "gw" });
  assert.deepEqual([...reached].sort(), ["gw", "manager", "start"]);
});

test("instanceNodeState labels traversed gateway as passed and keeps rejected branch state", () => {
  const tasksByNode = new Map([
    ["gm", [{ nodeId: "gm", status: "rejected" }]],
  ]);
  assert.deepEqual(instanceNodeState(nodes[2], { status: "completed", currentNodeId: null }, tasksByNode),
    { label: "已通过", tone: "done" });
  assert.deepEqual(instanceNodeState(nodes[3], { status: "completed", currentNodeId: null }, tasksByNode),
    { label: "已驳回", tone: "rejected" });
  assert.deepEqual(instanceNodeState(nodes[4], { status: "completed", currentNodeId: null }, tasksByNode),
    { label: "已完成", tone: "done" });
  assert.deepEqual(instanceNodeState(nodes[4], { status: "running", currentNodeId: "manager" }, new Map()),
    { label: "未到达", tone: "idle" });
});
