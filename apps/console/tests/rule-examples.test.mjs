import test from "node:test";
import assert from "node:assert/strict";
import { ruleExampleValues } from "../lib/rule-examples.ts";

test("ruleExampleValues prefers eq condition values so base approval rules hit special branch", () => {
  const leaveSpec = {
    name: "基础审批规则",
    hitPolicy: "unique",
    inputs: [{ key: "leaveType", label: "请假类型", type: "text" }],
    outputs: [{ key: "requiresGm", type: "boolean" }],
    rows: [
      { id: "row.special", conditions: [{ input: "leaveType", op: "eq", value: "事假" }], outcomes: { requiresGm: true } },
      { id: "row.normal", conditions: [{ input: "leaveType", op: "ne", value: "事假" }], outcomes: { requiresGm: false } },
    ],
  };
  assert.deepEqual(ruleExampleValues(leaveSpec), { leaveType: "事假" });

  const supplierSpec = {
    ...leaveSpec,
    inputs: [{ key: "supplierCode", label: "供应商编号", type: "text" }],
    rows: [
      { id: "row.special", conditions: [{ input: "supplierCode", op: "eq", value: "VIP" }], outcomes: { requiresGm: true } },
    ],
  };
  assert.deepEqual(ruleExampleValues(supplierSpec), { supplierCode: "VIP" });
});

test("ruleExampleValues falls back by input type and supports in conditions", () => {
  const spec = {
    name: "混合规则",
    hitPolicy: "unique",
    inputs: [
      { key: "level", type: "text" },
      { key: "amount", type: "currency" },
      { key: "count", type: "number" },
      { key: "enabled", type: "boolean" },
      { key: "dueDate", type: "date" },
      { key: "remark", type: "text" },
    ],
    rows: [
      { id: "r1", conditions: [{ input: "level", op: "in", value: "高, 中" }], outcomes: {} },
    ],
  };
  assert.deepEqual(ruleExampleValues(spec), {
    level: "高",
    amount: "50000.00",
    count: "1",
    enabled: "true",
    dueDate: "2026-12-20",
    remark: "示例",
  });
});
