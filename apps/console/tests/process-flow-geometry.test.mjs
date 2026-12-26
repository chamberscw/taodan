import test from "node:test";
import assert from "node:assert/strict";
import {
  buildOrthogonalRoute,
  canvasSizeFor,
  checkFlowConnection,
  describeCondition,
  findFreeNodePosition,
  flowKindLabel,
  layoutByFlowDirection,
  orderFlowsByFlow,
  orderNodesByFlow,
  positionsEqual,
  resolveSavedPositions,
} from "../lib/process-flow-geometry.ts";

const rect = (x, y) => ({ x, y, width: 166, height: 56 });

test("buildOrthogonalRoute draws horizontal right-to-left elbow with clear forward arrow angle", () => {
  const route = buildOrthogonalRoute(rect(20, 100), rect(300, 100));
  assert.equal(route.fromSide, "right");
  assert.equal(route.toSide, "left");
  assert.equal(route.start.x, 186);
  assert.equal(route.end.x, 300);
  assert.ok(route.points.every((p) => p.x >= 186 && p.x <= 300));
  for (let i = 0; i < route.points.length - 1; i++) {
    const a = route.points[i];
    const b = route.points[i + 1];
    assert.ok(Math.abs(a.x - b.x) < 0.01 || Math.abs(a.y - b.y) < 0.01, "every segment is orthogonal");
  }
  assert.equal(route.arrowAngle, 0);
  assert.equal(route.labelPoint.y, route.arrowPoint.y - 15);
});

test("buildOrthogonalRoute handles vertical flow and reverse-direction flow", () => {
  const down = buildOrthogonalRoute(rect(100, 20), rect(100, 300));
  assert.equal(down.fromSide, "bottom");
  assert.equal(down.toSide, "top");
  assert.equal(down.arrowAngle, 90);

  const reverse = buildOrthogonalRoute(rect(300, 100), rect(20, 100));
  assert.equal(reverse.fromSide, "left");
  assert.equal(reverse.toSide, "right");
  assert.equal(reverse.arrowAngle, 180);
  assert.ok(reverse.points.every((p) => p.x <= 300 && p.x >= 20));
});

test("checkFlowConnection blocks self, duplicate, end outgoing and start incoming, but supports editing own flow", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "task", type: "userTask" },
    { id: "end", type: "endEvent" },
  ];
  const flows = [{ id: "f1", from: "start", to: "task" }];
  assert.equal(checkFlowConnection("task", "task", nodes, flows).ok, false);
  assert.equal(checkFlowConnection("start", "task", nodes, flows).ok, false);
  assert.equal(checkFlowConnection("end", "task", nodes, flows).ok, false);
  assert.equal(checkFlowConnection("task", "start", nodes, flows).ok, false);
  assert.equal(checkFlowConnection("start", "task", nodes, flows, "f1").ok, true);
  assert.equal(checkFlowConnection("task", "end", nodes, flows).ok, true);
});

test("describeCondition formats ConditionExpr operators and flowKindLabel detects default gateway flow", () => {
  assert.equal(describeCondition({ op: "gte", left: { var: "form.amount" }, right: { lit: "50000" } }), "amount ≥ 50000");
  assert.equal(flowKindLabel({ id: "f1", from: "gw", to: "a" }, [
    { id: "gw", type: "exclusiveGateway", defaultFlow: "f1" },
  ]), "默认流向");
  assert.equal(flowKindLabel({ id: "f2", from: "gw", to: "b", condition: { op: "eq" } }, []), "条件流向");
  assert.equal(flowKindLabel({ id: "f3", from: "a", to: "b" }, []), "顺序流向");
});

test("layoutByFlowDirection places start before tasks before end and handles cycles safely", () => {
  const nodes = [
    { id: "end", type: "endEvent" },
    { id: "b", type: "userTask" },
    { id: "start", type: "startEvent" },
    { id: "a", type: "userTask" },
  ];
  const flows = [
    { id: "1", from: "start", to: "a" },
    { id: "2", from: "start", to: "b" },
    { id: "3", from: "a", to: "end" },
    { id: "4", from: "b", to: "end" },
    { id: "5", from: "a", to: "b" },
  ];
  const pos = layoutByFlowDirection(nodes, flows);
  assert.ok(pos.start.x < pos.a.x);
  assert.ok(pos.start.x < pos.b.x);
  assert.ok(pos.a.x < pos.end.x);
  assert.ok(Object.values(pos).every((p) => p.x >= 0 && p.y >= 0 && p.x <= 900 && p.y <= 540));
});

test("orderNodesByFlow ignores append-at-end array order when end node was created first", () => {
  // Real bug shape from leave.approval: end is stored before later-added task in spec.nodes.
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "manager_approval", type: "userTask" },
    { id: "end", type: "endEvent" },
    { id: "userTask_new", type: "userTask" },
  ];
  const flows = [
    { id: "f1", from: "start", to: "manager_approval" },
    { id: "f2", from: "manager_approval", to: "userTask_new" },
    { id: "f3", from: "userTask_new", to: "end" },
  ];
  assert.deepEqual(orderNodesByFlow(nodes, flows).map((n) => n.id),
    ["start", "manager_approval", "userTask_new", "end"]);
  const pos = layoutByFlowDirection(nodes, flows);
  assert.ok(pos.start.x < pos.manager_approval.x);
  assert.ok(pos.manager_approval.x < pos.userTask_new.x);
  assert.ok(pos.userTask_new.x < pos.end.x, "end sits after later-added task, never before it");
});

test("layoutByFlowDirection orders same-layer branches by flow definition order, not array order", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "branchA", type: "userTask" },
    { id: "branchB", type: "userTask" },
  ];
  const flows = [
    { id: "f1", from: "start", to: "branchB" },
    { id: "f2", from: "start", to: "branchA" },
  ];
  const pos = layoutByFlowDirection(nodes, flows);
  assert.ok(pos.branchB.y < pos.branchA.y, "first flow branch stacks above second flow branch");
});

test("findFreeNodePosition places new nodes without overlapping existing ones", () => {
  const existing = {
    start: { x: 30, y: 240 },
    task: { x: 240, y: 242 },
    end: { x: 450, y: 240 },
  };
  const spot = findFreeNodePosition(existing, 900, 540, 166, 56);
  for (const p of Object.values(existing)) {
    const overlap = spot.x < p.x + 166 && spot.x + 166 > p.x && spot.y < p.y + 56 && spot.y + 56 > p.y;
    assert.equal(overlap, false);
  }
});

test("layoutByFlowDirection TB stacks layers top-to-bottom and spreads same-layer branches horizontally", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "b", type: "userTask" },
    { id: "a", type: "userTask" },
    { id: "end", type: "endEvent" },
  ];
  const flows = [
    { id: "1", from: "start", to: "a" },
    { id: "2", from: "start", to: "b" },
    { id: "3", from: "a", to: "end" },
    { id: "4", from: "b", to: "end" },
  ];
  const pos = layoutByFlowDirection(nodes, flows, 900, 540, 166, 56, "TB");
  assert.ok(pos.start.y < pos.a.y && pos.start.y < pos.b.y);
  assert.ok(pos.a.y < pos.end.y && pos.b.y < pos.end.y);
  assert.ok(pos.a.x !== pos.b.x, "parallel branches spread horizontally in TB mode");
  assert.ok(pos.a.y === pos.b.y, "parallel branches share the same layer y in TB mode");
});

test("layoutByFlowDirection default direction stays LR and keeps bounds", () => {
  const nodes = [{ id: "s", type: "startEvent" }, { id: "e", type: "endEvent" }];
  const flows = [{ id: "f", from: "s", to: "e" }];
  const pos = layoutByFlowDirection(nodes, flows);
  assert.ok(pos.s.x < pos.e.x);
  assert.ok(Object.values(pos).every((p) => p.x >= 0 && p.y >= 0));
});

test("resolveSavedPositions uses persisted coordinates and falls back for missing or invalid nodes", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "task", type: "userTask" },
    { id: "end", type: "endEvent" },
  ];
  const flows = [{ id: "1", from: "start", to: "task" }, { id: "2", from: "task", to: "end" }];
  const saved = { start: { x: 412, y: 99 }, end: { x: 5000, y: -20 } };
  const pos = resolveSavedPositions(saved, nodes, flows);
  assert.deepEqual(pos.start, { x: 412, y: 99 });
  assert.deepEqual(pos.end, { x: 5000, y: 0 }, "wide coordinates are preserved; canvas grows instead of clipping nodes");
  assert.ok(pos.task && pos.task.x > 0, "missing node gets fallback position");
  assert.equal(positionsEqual(pos, { ...pos }), true);
  assert.equal(positionsEqual(pos, { ...pos, start: { x: 1, y: 1 } }), false);
});

test("orderFlowsByFlow follows source node flow order when new flows were appended at array end", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "task", type: "userTask" },
    { id: "end", type: "endEvent" },
  ];
  const flows = [
    { id: "late", from: "start", to: "task" },
    { id: "tail", from: "task", to: "end" },
    { id: "extra", from: "start", to: "end" },
  ];
  assert.deepEqual(orderFlowsByFlow(nodes, flows).map((f) => f.id), ["late", "extra", "tail"]);
});

test("orderFlowsByFlow keeps gateway branch array order (runtime evaluation priority) and puts orphan flows last", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    { id: "gw", type: "exclusiveGateway", defaultFlow: "b2" },
    { id: "a", type: "userTask" },
    { id: "b", type: "userTask" },
    { id: "end", type: "endEvent" },
  ];
  const flows = [
    { id: "orphan", from: "ghost", to: "end" },
    { id: "b2", from: "gw", to: "b" },
    { id: "a2", from: "a", to: "end" },
    { id: "s", from: "start", to: "gw" },
    { id: "b1", from: "gw", to: "a", condition: { op: "eq" } },
    { id: "b2end", from: "b", to: "end" },
  ];
  assert.deepEqual(orderFlowsByFlow(nodes, flows).map((f) => f.id),
    ["s", "b2", "b1", "b2end", "a2", "orphan"]);
});

test("layoutByFlowDirection keeps natural spacing for long chains and canvasSizeFor expands the canvas", () => {
  const nodes = Array.from({ length: 12 }, (_, i) => ({
    id: `n${i}`, type: i === 0 ? "startEvent" : i === 11 ? "endEvent" : "userTask",
  }));
  const flows = nodes.slice(1).map((node, i) => ({ id: `f${i}`, from: nodes[i].id, to: node.id }));
  const pos = layoutByFlowDirection(nodes, flows);
  for (let i = 1; i < nodes.length; i++) {
    assert.equal(pos[nodes[i].id].x - pos[nodes[i - 1].id].x, 210, "nodes never compress/overlap as layers grow");
  }
  const size = canvasSizeFor(pos, 166, 56);
  assert.ok(size.width >= pos.n11.x + 166 + 40, "canvas width covers the last node plus margin");
  assert.ok(size.width > 900);
  assert.equal(size.height, 540, "base canvas height is kept when content is shorter");
});

test("layoutByFlowDirection expands vertically for many parallel branches in LR", () => {
  const nodes = [
    { id: "start", type: "startEvent" },
    ...Array.from({ length: 8 }, (_, i) => ({ id: `t${i}`, type: "userTask" })),
  ];
  const flows = nodes.slice(1).map((node, i) => ({ id: `f${i}`, from: "start", to: node.id }));
  const pos = layoutByFlowDirection(nodes, flows);
  const ys = nodes.slice(1).map((n) => pos[n.id].y).sort((a, b) => a - b);
  for (let i = 1; i < ys.length; i++) assert.equal(ys[i] - ys[i - 1], 116, "branch rows keep full gap");
  const size = canvasSizeFor(pos, 166, 56);
  assert.ok(size.height > 540, "canvas height grows to fit all branches");
  assert.ok(size.height >= ys[ys.length - 1] + 56 + 40);
});

test("findFreeNodePosition places below existing content instead of overlapping when the base canvas is full", () => {
  const existing = {};
  for (let i = 0; i < 6; i++) existing[`n${i}`] = { x: 30, y: 36 + i * 96 };
  const spot = findFreeNodePosition(existing, 900, 540, 166, 56);
  assert.ok(spot.y > 540 - 56, "new node goes beyond base canvas height");
  for (const p of Object.values(existing)) {
    const overlap = spot.x < p.x + 166 && spot.x + 166 > p.x && spot.y < p.y + 56 && spot.y + 56 > p.y;
    assert.equal(overlap, false);
  }
});
