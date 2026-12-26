import type { DesignerProcessFlow, DesignerProcessNode } from "./types";

export type ConditionVarOption = { ref: string; label: string; type?: string };
export type ConditionDraft = { varRef: string; op: string; value: string };

export const CONDITION_OP_OPTIONS: Array<{ value: string; label: string }> = [
  { value: "eq", label: "等于（=）" },
  { value: "ne", label: "不等于（≠）" },
  { value: "gt", label: "大于（>）" },
  { value: "gte", label: "大于等于（≥）" },
  { value: "lt", label: "小于（<）" },
  { value: "lte", label: "小于等于（≤）" },
  { value: "in", label: "属于（in）" },
  { value: "isNull", label: "为空" },
  { value: "notNull", label: "不为空" },
];

function coerceLiteral(raw: string, type?: string): unknown {
  if (type === "boolean") return raw === "true";
  if (type === "number" || type === "currency") {
    const num = Number(raw);
    return Number.isFinite(num) && raw.trim() !== "" ? num : raw;
  }
  return raw;
}

export function buildConditionExpr(draft: ConditionDraft, varType?: string): Record<string, unknown> {
  if (draft.op === "isNull" || draft.op === "notNull") {
    return { op: draft.op, value: { var: draft.varRef } };
  }
  if (draft.op === "in") {
    const values = draft.value.split(/[,，]/).map((item) => item.trim()).filter(Boolean)
      .map((item) => coerceLiteral(item, varType));
    return { op: "in", left: { var: draft.varRef }, values };
  }
  return { op: draft.op, left: { var: draft.varRef }, right: { lit: coerceLiteral(draft.value, varType) } };
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return value && typeof value === "object" && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}

export function parseConditionDraft(condition: unknown): ConditionDraft | null {
  const obj = asRecord(condition);
  if (!obj || typeof obj.op !== "string") return null;
  if (obj.op === "isNull" || obj.op === "notNull") {
    const operand = asRecord(obj.value) ?? asRecord(obj.left);
    if (!operand || typeof operand.var !== "string") return null;
    return { varRef: operand.var, op: obj.op, value: "" };
  }
  const left = asRecord(obj.left);
  if (!left || typeof left.var !== "string") return null;
  if (obj.op === "in") {
    if (!Array.isArray(obj.values)) return null;
    return { varRef: left.var, op: obj.op, value: obj.values.map((v) => String(v ?? "")).join(", ") };
  }
  const right = asRecord(obj.right);
  if (!right || !("lit" in right)) return null;
  const lit = right.lit;
  const value = typeof lit === "string" ? lit : lit === null || lit === undefined ? "" : JSON.stringify(lit);
  return { varRef: left.var, op: obj.op, value };
}

export function defaultConditionFor(options: ConditionVarOption[]): Record<string, unknown> | undefined {
  if (options.length === 0) return undefined;
  const chosen = options.find((o) => o.type === "currency" || o.type === "number")
    ?? options.find((o) => o.type === "boolean")
    ?? options[0];
  if (chosen.type === "boolean") {
    return buildConditionExpr({ varRef: chosen.ref, op: "eq", value: "true" }, chosen.type);
  }
  if (chosen.type === "number" || chosen.type === "currency") {
    return buildConditionExpr({ varRef: chosen.ref, op: "gte", value: "1" }, chosen.type);
  }
  return buildConditionExpr({ varRef: chosen.ref, op: "eq", value: "示例" }, chosen.type);
}

/**
 * Keeps an exclusiveGateway's defaultFlow pointing at one of its own outgoing flows (unconditional)
 * and gives non-default branches a valid starter condition when missing. Mutates the given draft arrays.
 */
export function normalizeGatewayBranches(
  nodes: DesignerProcessNode[],
  flows: DesignerProcessFlow[],
  gatewayId: string,
  preferredDefaultFlowId: string | undefined,
  varOptions: ConditionVarOption[],
): void {
  const gateway = nodes.find((node) => node.id === gatewayId && node.type === "exclusiveGateway");
  if (!gateway) return;
  const outgoing = flows.filter((flow) => flow.from === gatewayId);
  if (outgoing.length === 0) {
    delete gateway.defaultFlow;
    return;
  }
  const defaultId = outgoing.find((flow) => flow.id === preferredDefaultFlowId)?.id
    ?? outgoing.find((flow) => flow.id === gateway.defaultFlow)?.id
    ?? outgoing[0].id;
  gateway.defaultFlow = defaultId;
  for (const flow of outgoing) {
    if (flow.id === defaultId) {
      delete flow.condition;
    } else if (flow.condition === undefined || flow.condition === null) {
      const starter = defaultConditionFor(varOptions);
      if (starter) flow.condition = starter;
    }
  }
}
