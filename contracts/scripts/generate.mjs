import { readFileSync, writeFileSync, mkdtempSync, rmSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import path from "node:path";
import os from "node:os";
import { compile } from "json-schema-to-typescript";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "..");
const outDir = path.resolve(root, "..", "apps", "console", "lib");
const irSchemaPath = path.join(root, "schemas/ir/v0.1/loom-ir.schema.json");
const irOut = path.join(outDir, "contracts-ir.generated.ts");
const apiOut = path.join(outDir, "contracts-openapi.generated.ts");
const openapiCli = path.join(root, "node_modules/openapi-typescript/bin/cli.js");
const check = process.argv.includes("--check");

async function irTypes() {
  const schema = JSON.parse(readFileSync(irSchemaPath, "utf8"));
  return compile(schema, "LoomIRDocument", {
    bannerComment: "/* Generated from contracts/schemas/ir/v0.1/loom-ir.schema.json — do not edit. Run `npm run generate` in contracts/. */",
    unreachableDefinitions: true,
  });
}

function openApiTypes() {
  const tempDir = mkdtempSync(path.join(os.tmpdir(), "loom-openapi-"));
  const tempOut = path.join(tempDir, "openapi.ts");
  try {
    execFileSync(process.execPath, [openapiCli, path.join(root, "openapi/loom-control.v1.yaml"), "-o", tempOut], {
      cwd: root, stdio: "pipe",
    });
    return readFileSync(tempOut, "utf8");
  } finally {
    rmSync(tempDir, { recursive: true, force: true });
  }
}

function compareOrWrite(file, content) {
  let current = "";
  try { current = readFileSync(file, "utf8"); } catch { /* first generation */ }
  if (check) {
    if (current !== content) {
      throw new Error(`${path.relative(path.resolve(root, ".."), file)} is stale. Run \`npm run generate\` in contracts/.`);
    }
  } else {
    writeFileSync(file, content);
  }
}

const [ir, api] = await Promise.all([irTypes(), Promise.resolve(openApiTypes())]);
compareOrWrite(irOut, ir);
compareOrWrite(apiOut, api);
console.log(`[contracts] ${check ? "verified" : "generated"} ${path.relative(path.resolve(root, ".."), irOut)} (${ir.length} chars)`);
console.log(`[contracts] ${check ? "verified" : "generated"} ${path.relative(path.resolve(root, ".."), apiOut)} (${api.length} chars)`);
