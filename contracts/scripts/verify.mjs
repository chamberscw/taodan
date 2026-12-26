import { readFileSync, readdirSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import path from "node:path";
import Ajv2020 from "ajv/dist/2020.js";
import addFormats from "ajv-formats";
import YAML from "yaml";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "..");
const schemaDir = path.join(root, "schemas/ir/v0.1");
const fixtureDir = path.join(root, "fixtures/v0.1");
const readJson = (file) => JSON.parse(readFileSync(file, "utf8"));

const ajv = new Ajv2020({ allErrors: true, strict: false });
addFormats(ajv);
const irSchema = readJson(path.join(schemaDir, "loom-ir.schema.json"));
ajv.addSchema(irSchema);
const wrapperIds = new Map();
for (const name of ["appspec", "formdef", "processdef", "ruleset", "viewdef", "permissionpolicy", "testcase"]) {
  const wrapper = readJson(path.join(schemaDir, `${name}.schema.json`));
  ajv.addSchema(wrapper);
  wrapperIds.set(name, wrapper.$id);
}
for (const [name, id] of wrapperIds) {
  if (!ajv.getSchema(id)) throw new Error(`cannot compile ${name} schema wrapper`);
}

let checked = 0;
for (const file of readdirSync(fixtureDir).filter((name) => name.endsWith(".json")).sort()) {
  const fixture = readJson(path.join(fixtureDir, file));
  const name = fixture.kind === "PermissionPolicy" ? "permissionpolicy" : fixture.kind.toLowerCase();
  const validate = ajv.getSchema(wrapperIds.get(name));
  if (!validate) throw new Error(`no wrapper for fixture ${file} kind ${fixture.kind}`);
  if (!validate(fixture)) {
    throw new Error(`invalid fixture ${file}: ${ajv.errorsText(validate.errors, { separator: "; " })}`);
  }
  checked++;
}
const invalid = readJson(path.join(root, "fixtures/invalid-formdef.json"));
if (ajv.getSchema(wrapperIds.get("formdef"))(invalid)) {
  throw new Error("negative fixture invalid-formdef.json unexpectedly passed");
}

const exampleRoot = path.resolve(root, "..", "examples", "reference-apps");
let exampleDocuments = 0;
for (const appDir of readdirSync(exampleRoot, { withFileTypes: true }).filter((d) => d.isDirectory())) {
  for (const file of readdirSync(path.join(exampleRoot, appDir.name)).filter((f) => f.endsWith(".json") && f !== "manifest.json")) {
    const doc = readJson(path.join(exampleRoot, appDir.name, file));
    const key = doc.kind === "PermissionPolicy" ? "permissionpolicy" : String(doc.kind).toLowerCase();
    const validate = ajv.getSchema(wrapperIds.get(key));
    if (!validate) throw new Error(`no wrapper for reference app document ${appDir.name}/${file} kind ${doc.kind}`);
    if (!validate(doc)) throw new Error(`invalid reference app document ${appDir.name}/${file}: ${ajv.errorsText(validate.errors, { separator: "; " })}`);
    exampleDocuments++;
  }
}
if (exampleDocuments !== 14) throw new Error(`expected 14 reference app IR documents, got ${exampleDocuments}`);

const openapiText = readFileSync(path.join(root, "openapi/loom-control.v1.yaml"), "utf8");
const openapi = YAML.parse(openapiText);
if (!openapi.openapi || !openapi.info?.title || !openapi.paths) throw new Error("OpenAPI header/path missing");
function pointerExists(doc, pointer) {
  let cur = doc;
  for (const raw of pointer.replace(/^#\//, "").split("/").map((x) => x.replace(/~1/g, "/").replace(/~0/g, "~"))) {
    if (cur == null || !(raw in cur)) return false;
    cur = cur[raw];
  }
  return true;
}
function walk(node) {
  if (!node || typeof node !== "object") return;
  if (typeof node.$ref === "string" && node.$ref.startsWith("#/") && !pointerExists(openapi, node.$ref)) {
    throw new Error(`unresolved OpenAPI $ref ${node.$ref}`);
  }
  for (const value of Object.values(node)) walk(value);
}
walk(openapi);
const operations = Object.entries(openapi.paths).flatMap(([p, item]) =>
  ["get", "post", "put", "patch", "delete"].filter((m) => item && item[m]).map((m) => `${m.toUpperCase()} ${p}`));
console.log(`[contracts] ${checked} valid fixtures, 1 rejected negative fixture, ${exampleDocuments} reference-app IR docs, ${operations.length} OpenAPI operations, ${Object.keys(openapi.components.schemas).length} OpenAPI schemas`);
console.log("[contracts] JSON Schema wrappers + OpenAPI local $refs OK");
execFileSync(process.execPath, [path.join(here, "generate.mjs"), "--check"], { stdio: "inherit" });
execFileSync(process.execPath, [path.join(here, "diff.mjs")], { stdio: "inherit" });
