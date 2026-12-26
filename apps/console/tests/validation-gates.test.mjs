import test from "node:test";
import assert from "node:assert/strict";
import {
  VALIDATION_GATES,
  gateStateLabel,
  orderedGateEntries,
  validationGateInfo,
} from "../lib/validation-gates.ts";

test("VALIDATION_GATES covers G0-G4 with Chinese labels and explanations", () => {
  assert.deepEqual(VALIDATION_GATES.map((g) => g.id), ["G0", "G1", "G2", "G3", "G4"]);
  for (const gate of VALIDATION_GATES) {
    assert.ok(gate.label.length >= 4, `${gate.id} label`);
    assert.ok(gate.description.length >= 10, `${gate.id} description`);
  }
  assert.equal(validationGateInfo("G4").label, "执行测试");
  assert.equal(validationGateInfo("GX").id, "GX");
});

test("orderedGateEntries orders canonical gates first and preserves unknown gates", () => {
  const gates = { G4: "warned", G0: "blocked", GX: "passed", G2: "skipped" };
  assert.deepEqual(orderedGateEntries(gates), [
    ["G0", "blocked"],
    ["G2", "skipped"],
    ["G4", "warned"],
    ["GX", "passed"],
  ]);
});

test("gateStateLabel translates backend gate states into Chinese", () => {
  assert.equal(gateStateLabel("passed"), "通过");
  assert.equal(gateStateLabel("warned"), "有警告");
  assert.equal(gateStateLabel("blocked"), "已阻断");
  assert.equal(gateStateLabel("skipped"), "已跳过");
  assert.equal(gateStateLabel("unknown"), "unknown");
});
