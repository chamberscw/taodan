import test from "node:test";
import assert from "node:assert/strict";
import {
  buildConditionExpr,
  defaultConditionFor,
  normalizeGatewayBranches,
  parseConditionDraft,
} from "../lib/process-conditions.ts";
import { describeCondition } from "../lib/process-flow-geometry.ts";
import { explainProcessFinding, findingSelection } from "../lib/process-findings.ts";

test("buildConditionExpr and parseConditionDraft round-trip typed conditions", () => {
  const num = buildConditionExpr({ varRef: "form.amount", op: "gte", value: "50000" }, "currency");
  assert.deepEqual(num, { op: "gte", left: { var: "form.amount" }, right: { lit: 50000 } });
  assert.deepEqual(parseConditionDraft(num), { varRef: "form.amount", op: "gte", value: "50000" });

  const bool = buildConditionExpr({ varRef: "process.requiresGm", op: "eq", value: "true" }, "boolean");
  assert.deepEqual(bool, { op: "eq", left: { var: "process.requiresGm" }, right: { lit: true } });

  const isNull = buildConditionExpr({ varRef: "form.reason", op: "isNull", value: "" });
  assert.deepEqual(isNull, { op: "isNull", value: { var: "form.reason" } });
  assert.equal(describeCondition(isNull), "reason 为空");
  assert.deepEqual(parseConditionDraft(isNull), { varRef: "form.reason", op: "isNull", value: "" });

  const inExpr = buildConditionExpr({ varRef: "form.leaveType", op: "in", value: "事假, 病假" }, "text");
  assert.deepEqual(inExpr, { op: "in", left: { var: "form.leaveType" }, values: ["事假", "病假"] });
  assert.deepEqual(parseConditionDraft(inExpr), { varRef: "form.leaveType", op: "in", value: "事假, 病假" });
  assert.equal(parseConditionDraft({ op: "and", args: [] }), null);
});

test("normalizeGatewayBranches keeps defaultFlow unconditional and gives branches starter conditions", () => {
  const options = [
    { ref: "form.amount", label: "金额", type: "currency" },
    { ref: "process.requiresGm", label: "需总经理", type: "boolean" },
  ];
  const nodes = [{ id: "gw", type: "exclusiveGateway", defaultFlow: "" }];
  const flows = [
    { id: "f1", from: "gw", to: "a", condition: { op: "eq", left: { var: "form.amount" }, right: { lit: 1 } } },
    { id: "f2", from: "gw", to: "b" },
  ];
  normalizeGatewayBranches(nodes, flows, "gw", undefined, options);
  assert.equal(nodes[0].defaultFlow, "f1");
  assert.equal(flows[0].condition, undefined);
  assert.ok(flows[1].condition, "second branch gets a starter condition");

  normalizeGatewayBranches(nodes, flows, "gw", "f2", options);
  assert.equal(nodes[0].defaultFlow, "f2");
  assert.equal(flows[1].condition, undefined, "new default flow condition cleared");
  assert.ok(flows[0].condition, "old default flow receives a starter condition when it becomes non-default");

  // Removing default flow leaves gw without dangling defaultFlow, then promotes remaining outgoing.
  const remaining = [flows[1]];
  nodes[0].defaultFlow = "f1";
  normalizeGatewayBranches(nodes, remaining, "gw", undefined, options);
  assert.equal(nodes[0].defaultFlow, "f2");
  assert.equal(remaining[0].condition, undefined);

  assert.ok(defaultConditionFor(options));
  assert.equal(defaultConditionFor([]), undefined);
});

test("explainProcessFinding and findingSelection localize and locate findings", () => {
  const nodes = [{ id: "gw", type: "exclusiveGateway" }];
  const flows = [{ id: "f1", from: "gw", to: "x" }];
  const info = explainProcessFinding({ gate: "G2", code: "GATEWAY_BRANCH_CONDITION_MISSING", path: "/spec/flows/0", message: "x" });
  assert.ok(info.title.includes("非默认分支"));
  assert.deepEqual(findingSelection({ gate: "G2", code: "GATEWAY_BRANCH_CONDITION_MISSING", path: "/spec/flows/0", message: "" }, nodes, flows),
    { kind: "flow", id: "f1" });
  assert.deepEqual(findingSelection({ gate: "G1", code: "GATEWAY_DEFAULT_MISSING", path: "/spec/nodes", message: "exclusiveGateway gw needs defaultFlow" }, nodes, flows),
    { kind: "node", id: "gw" });
});
