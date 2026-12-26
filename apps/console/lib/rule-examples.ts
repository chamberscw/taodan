import type { RuleSpec } from "./types";

function asExampleString(value: unknown): string | null {
  if (value === null || value === undefined) return null;
  if (typeof value === "string") return value.trim() ? value : null;
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  return null;
}

function exampleFromConditions(
  key: string,
  rows: NonNullable<RuleSpec["rows"]>,
): string | null {
  for (const row of rows) {
    for (const condition of row.conditions ?? []) {
      if (condition.input !== key) continue;
      if (condition.op === "eq") {
        const candidate = asExampleString(condition.value);
        if (candidate !== null) return candidate;
      }
      if (condition.op === "in") {
        if (Array.isArray(condition.value)) {
          for (const item of condition.value) {
            const candidate = asExampleString(item);
            if (candidate !== null) return candidate;
          }
        } else if (typeof condition.value === "string") {
          const first = condition.value.split(",")[0]?.trim();
          if (first) return first;
        }
      }
    }
  }
  return null;
}

export function ruleExampleValues(spec: RuleSpec): Record<string, string> {
  const rows = spec.rows ?? [];
  const next: Record<string, string> = {};
  for (const input of spec.inputs ?? []) {
    const fromRule = exampleFromConditions(input.key, rows);
    if (fromRule !== null) {
      next[input.key] = fromRule;
    } else if (input.type === "currency") {
      next[input.key] = "50000.00";
    } else if (input.type === "number") {
      next[input.key] = "1";
    } else if (input.type === "boolean") {
      next[input.key] = "true";
    } else if (input.type === "date") {
      next[input.key] = "2026-12-20";
    } else {
      next[input.key] = "示例";
    }
  }
  return next;
}
