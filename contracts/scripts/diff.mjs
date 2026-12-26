import { readFileSync, writeFileSync, existsSync } from "node:fs";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import path from "node:path";
import YAML from "yaml";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "..");
const lockPath = path.join(root, "contract-lock.json");
const accept = process.argv.includes("--accept");
const ignore = new Set(["description", "title", "$comment", "examples", "example", "default", "summary"]);
function sanitize(value) {
  if (Array.isArray(value)) return value.map(sanitize);
  if (!value || typeof value !== "object") return value;
  return Object.fromEntries(Object.entries(value).filter(([k]) => !ignore.has(k)).map(([k, v]) => [k, sanitize(v)]));
}
function stable(value) {
  if (Array.isArray(value)) return `[${value.map(stable).join(",")}]`;
  if (value && typeof value === "object") return `{${Object.keys(value).sort().map((k) => `${JSON.stringify(k)}:${stable(value[k])}`).join(",")}}`;
  return JSON.stringify(value);
}
function digest(value) { return createHash("sha256").update(stable(sanitize(value))).digest("hex"); }
function shape(schema) {
  return {
    digest: digest(schema),
    required: Array.isArray(schema.required) ? [...schema.required].sort() : [],
    properties: Object.keys(schema.properties ?? {}).sort(),
  };
}
function computeState() {
  const ir = JSON.parse(readFileSync(path.join(root, "schemas/ir/v0.1/loom-ir.schema.json"), "utf8"));
  const kinds = (ir.oneOf ?? []).map((ref) => ref.$ref.split("/").pop());
  const definitions = Object.fromEntries(Object.entries(ir.$defs).map(([name, schema]) => [name, shape(schema)]));
  const openapi = YAML.parse(readFileSync(path.join(root, "openapi/loom-control.v1.yaml"), "utf8"));
  const operations = {};
  for (const [route, item] of Object.entries(openapi.paths)) {
    for (const method of ["get", "post", "put", "patch", "delete"]) {
      if (item?.[method]) operations[`${method.toUpperCase()} ${route}`] = digest(item[method]);
    }
  }
  const schemas = Object.fromEntries(Object.entries(openapi.components?.schemas ?? {}).map(([name, schema]) => [name, shape(schema)]));
  return { schemaVersion: 1, ir: { kinds, definitions }, openapi: { version: openapi.info?.version ?? "", operations, schemas } };
}

const current = computeState();
if (accept) {
  writeFileSync(lockPath, JSON.stringify(current, null, 2) + "\n");
  console.log(`[contracts] accepted contract-lock.json (${Object.keys(current.ir.definitions).length} IR defs, ${Object.keys(current.openapi.operations).length} operations)`);
  process.exit(0);
}
if (!existsSync(lockPath)) {
  console.error("[contracts] contract-lock.json is missing; run npm run accept after reviewing contract changes");
  process.exit(1);
}
const previous = JSON.parse(readFileSync(lockPath, "utf8"));
const added = [], removed = [], additive = [], breaking = [], changed = [];

function compareMap(label, before, after) {
  for (const key of Object.keys(after).sort()) if (!(key in before)) added.push(`${label}: ${key}`);
  for (const key of Object.keys(before).sort()) if (!(key in after)) removed.push(`${label}: ${key}`);
}
compareMap("operation", previous.openapi.operations, current.openapi.operations);
compareMap("openapi schema", previous.openapi.schemas, current.openapi.schemas);
compareMap("IR definition", previous.ir.definitions, current.ir.definitions);
compareMap("IR kind", Object.fromEntries(previous.ir.kinds.map((k) => [k, 1])), Object.fromEntries(current.ir.kinds.map((k) => [k, 1])));

for (const [label, before, after] of [
  ["openapi schema", previous.openapi.schemas, current.openapi.schemas],
  ["IR definition", previous.ir.definitions, current.ir.definitions],
]) {
  for (const [name, oldShape] of Object.entries(before)) {
    const newShape = after[name];
    if (!newShape || oldShape.digest === newShape.digest) continue;
    const requiredAdded = newShape.required.filter((x) => !oldShape.required.includes(x));
    const requiredRemoved = oldShape.required.filter((x) => !newShape.required.includes(x));
    const propsAdded = newShape.properties.filter((x) => !oldShape.properties.includes(x));
    const propsRemoved = oldShape.properties.filter((x) => !newShape.properties.includes(x));
    if (requiredAdded.length) breaking.push(`${label} ${name}: newly required ${requiredAdded.join(", ")}`);
    if (propsRemoved.length) breaking.push(`${label} ${name}: removed properties ${propsRemoved.join(", ")}`);
    if (propsAdded.length) additive.push(`${label} ${name}: added properties ${propsAdded.join(", ")}`);
    if (requiredRemoved.length) additive.push(`${label} ${name}: relaxed requirements ${requiredRemoved.join(", ")}`);
    if (!requiredAdded.length && !requiredRemoved.length && !propsAdded.length && !propsRemoved.length) changed.push(`${label} ${name}`);
  }
}
for (const [op, oldDigest] of Object.entries(previous.openapi.operations)) {
  if (current.openapi.operations[op] && current.openapi.operations[op] !== oldDigest) changed.push(`operation ${op}`);
}

const hasChanges = added.length + removed.length + additive.length + breaking.length + changed.length > 0;
if (!hasChanges) {
  console.log(`[contracts] contract diff OK — matches accepted baseline (${Object.keys(current.openapi.operations).length} operations, ${current.ir.kinds.length} IR kinds)`);
  process.exit(0);
}
console.log("[contracts] contract diff against contract-lock.json:");
for (const item of added) console.log(`  + ADDED     ${item}`);
for (const item of additive) console.log(`  + ADDITIVE  ${item}`);
for (const item of breaking) console.log(`  ! BREAKING  ${item}`);
for (const item of changed) console.log(`  ~ CHANGED   ${item}`);
for (const item of removed) console.log(`  - REMOVED   ${item}`);
console.log("[contracts] update intentionally with: npm run accept (then commit contract-lock.json)");
process.exit(1);
