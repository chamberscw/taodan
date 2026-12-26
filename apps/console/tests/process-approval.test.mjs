import test from "node:test";
import assert from "node:assert/strict";
import {
  APPROVAL_MODE_OPTIONS,
  approvalBadge,
  approvalModeOf,
  groupProgressLabel,
  isMultiApprovalMode,
  normalizeRequiredApprovals,
  requiresRoleAssignment,
} from "../lib/process-approval.ts";
import { explainProcessFinding } from "../lib/process-findings.ts";

test("approvalModeOf defaults to single for missing or unknown modes", () => {
  assert.equal(approvalModeOf(null), "single");
  assert.equal(approvalModeOf({}), "single");
  assert.equal(approvalModeOf({ approvalMode: "legacy" }), "single");
  assert.equal(approvalModeOf({ approvalMode: "all" }), "all");
  assert.equal(approvalModeOf({ approvalMode: "any" }), "any");
  assert.equal(approvalModeOf({ approvalMode: "ratio" }), "ratio");
});

test("multi approval modes are all / any / ratio and require role assignment", () => {
  assert.equal(isMultiApprovalMode("single"), false);
  assert.equal(isMultiApprovalMode(undefined), false);
  assert.equal(isMultiApprovalMode("all"), true);
  assert.equal(isMultiApprovalMode("any"), true);
  assert.equal(isMultiApprovalMode("ratio"), true);
  assert.equal(requiresRoleAssignment("single"), false);
  assert.equal(requiresRoleAssignment("all"), true);
  assert.equal(requiresRoleAssignment("ratio"), true);
});

test("approvalBadge describes countersign modes and hides single", () => {
  assert.equal(approvalBadge({ approvalMode: "single" }), null);
  assert.equal(approvalBadge({}), null);
  assert.equal(approvalBadge({ approvalMode: "all" }), "会签");
  assert.equal(approvalBadge({ approvalMode: "any" }), "或签");
  assert.equal(approvalBadge({ approvalMode: "ratio", requiredApprovals: 2 }), "比例会签 · 需 2 人");
  assert.equal(approvalBadge({ approvalMode: "ratio" }), "比例会签 · 需 1 人");
});

test("normalizeRequiredApprovals floors and clamps to at least one", () => {
  assert.equal(normalizeRequiredApprovals(2), 2);
  assert.equal(normalizeRequiredApprovals("3"), 3);
  assert.equal(normalizeRequiredApprovals(0), 1);
  assert.equal(normalizeRequiredApprovals(-5), 1);
  assert.equal(normalizeRequiredApprovals("abc"), 1);
  assert.equal(normalizeRequiredApprovals(2.9), 2);
});

test("groupProgressLabel renders progress only for grouped tasks", () => {
  assert.equal(groupProgressLabel(null, null, null), null);
  assert.equal(groupProgressLabel("single", 0, 1), null);
  assert.equal(groupProgressLabel("all", 1, 3), "会签 · 已通过 1/3");
  assert.equal(groupProgressLabel("any", 0, 2), "或签 · 已通过 0/2");
  assert.equal(groupProgressLabel("ratio", 2, 3), "比例会签 · 已通过 2/3");
  assert.equal(groupProgressLabel("all", null, 3), "会签 · 已通过 0/3");
});

test("approval mode options cover single / all / any / ratio with hints", () => {
  assert.deepEqual(APPROVAL_MODE_OPTIONS.map((option) => option.value), ["single", "all", "any", "ratio"]);
  for (const option of APPROVAL_MODE_OPTIONS) {
    assert.ok(option.label.length >= 4, `${option.value} label`);
    assert.ok(option.hint.length >= 8, `${option.value} hint`);
  }
});

test("new approval findings have Chinese titles and repair hints", () => {
  for (const code of ["TASK_APPROVAL_MODE_INVALID", "TASK_APPROVAL_MODE_UNSUPPORTED_ASSIGNEE", "TASK_APPROVAL_RATIO_INVALID"]) {
    const guide = explainProcessFinding({ gate: "G0", code, path: "/spec/nodes/1", message: "x" });
    assert.notEqual(guide.title, code, `${code} title`);
    assert.ok(guide.hint.length >= 10, `${code} hint`);
  }
});
