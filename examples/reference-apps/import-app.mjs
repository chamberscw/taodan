#!/usr/bin/env node
// Import a hand-written reference app as origin=manual IR artifacts. No model is called.
// Usage: node import-app.mjs <expense-reimbursement|leave-request> <projectId> [apiBase]
import { readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const [appDir, projectId, apiBase = process.env.LOOM_API_BASE || "http://localhost:8080"] = process.argv.slice(2);
if (!appDir || !projectId) {
  console.error("usage: node import-app.mjs <expense-reimbursement|leave-request> <projectId> [apiBase]");
  process.exit(1);
}
const root = path.join(here, appDir);
const manifest = JSON.parse(readFileSync(path.join(root, "manifest.json"), "utf8"));
const documents = manifest.documents.map((item) => ({
  kind: item.kind,
  artifactKey: item.artifactKey,
  content: JSON.parse(readFileSync(path.join(root, item.file), "utf8")),
}));
const response = await fetch(`${apiBase}/v1/projects/${projectId}/reference-apps/import`, {
  method: "POST", headers: { "Content-Type": "application/json", "X-Trace-Id": "manual-reference-import" },
  body: JSON.stringify({ appName: manifest.name, documents }),
});
const body = await response.text();
console.log(`${response.status} ${body}`);
if (!response.ok) process.exit(1);
