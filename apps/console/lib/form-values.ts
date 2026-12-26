export type FormValueField = { key: string; type?: string };

/**
 * Convert string-keyed form inputs into typed JSON values expected by FormRuntimeService:
 * number inputs become JSON numbers, blank/empty inputs are omitted so optional fields are not
 * stored as "" and required validation reports the real REQUIRED error.
 */
export function normalizeFormValues(
  fields: FormValueField[],
  values: Record<string, unknown>,
): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const field of fields) {
    if (!field.key) continue;
    const raw = values[field.key];
    if (raw === undefined || raw === null) continue;
    if (typeof raw === "string") {
      if (raw.trim() === "") continue;
      if (field.type === "number") {
        const parsed = Number(raw);
        out[field.key] = Number.isFinite(parsed) ? parsed : raw;
      } else {
        out[field.key] = raw;
      }
    } else {
      out[field.key] = raw;
    }
  }
  return out;
}
