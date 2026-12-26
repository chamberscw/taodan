#!/usr/bin/env node
/**
 * LoomAI one-command verification.
 *
 * Runs the Gradle clean build (unit tests + bootJar), npm ci/test/typecheck/build
 * for the console, and the contracts gate (JSON Schema fixtures, generated client
 * types, accepted contract diff). If Docker Compose is installed it also
 * validates the Compose file without starting containers.
 *
 * The backend, console and contracts pipelines are independent, so they run
 * concurrently with prefixed output; total wall time is the slowest pipeline
 * instead of the sum of all three. Docker Compose config runs last.
 *
 * Usage: node scripts/verify.mjs   (or: make verify)
 * Optional: SKIP_INSTALL=1 to reuse existing node_modules; SKIP_DOCKER=1 to
 * skip `docker compose config`; GRADLE_CMD to point at a local Gradle 8.14.3.
 */
import { spawn, spawnSync } from "node:child_process";
import { existsSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const controlDir = path.join(root, "services/control");
const consoleDir = path.join(root, "apps/console");
const contractsDir = path.join(root, "contracts");
const npm = process.platform === "win32" ? "npm.cmd" : "npm";
const wrapper = process.platform === "win32" ? "gradlew.bat" : "./gradlew";
const gradle = process.env.GRADLE_CMD
  ? process.env.GRADLE_CMD.split(/\s+/).filter(Boolean)
  : [wrapper];

if (Number(process.versions.node.split(".")[0]) < 22) {
  console.error(`\n[verify] FAILED: Node.js 22+ is required (current ${process.versions.node})`);
  process.exit(1);
}
if (process.env.GRADLE_CMD === undefined && !existsSync(path.join(controlDir, wrapper))) {
  console.error(`\n[verify] FAILED: Gradle wrapper not found at ${path.join(controlDir, wrapper)}`);
  process.exit(1);
}

/** Spawn one command, streaming its output prefixed with [tag]. Never rejects. */
function runStep(label, tag, cmd, args, cwd) {
  return new Promise((resolve) => {
    const started = Date.now();
    console.log(`\n[verify] ${label}\n  $ ${cmd} ${args.join(" ")}`);
    const child = spawn(cmd, args, { cwd, env: process.env, shell: process.platform === "win32" });
    const pipe = (stream, out) => {
      let buffered = "";
      stream.setEncoding("utf8");
      stream.on("data", (chunk) => {
        buffered += chunk;
        let newline;
        while ((newline = buffered.indexOf("\n")) >= 0) {
          out.write(`[${tag}] ${buffered.slice(0, newline)}\n`);
          buffered = buffered.slice(newline + 1);
        }
      });
      stream.on("end", () => { if (buffered) out.write(`[${tag}] ${buffered}\n`); });
    };
    pipe(child.stdout, process.stdout);
    pipe(child.stderr, process.stderr);
    child.on("error", (error) => resolve({ label, ok: false, detail: `could not start ${cmd}: ${error.message}`, seconds: (Date.now() - started) / 1000 }));
    child.on("close", (code) => resolve({ label, ok: code === 0, detail: `exited with code ${code ?? "unknown"}`, seconds: (Date.now() - started) / 1000 }));
  });
}

/** Run steps sequentially for one pipeline; stop at the first failure. */
async function runPipeline(name, tag, steps) {
  const started = Date.now();
  const failures = [];
  for (const [label, cmd, args, cwd] of steps) {
    const result = await runStep(label, tag, cmd, args, cwd);
    if (!result.ok) {
      failures.push(`${label} ${result.detail}`);
      break;
    }
  }
  return { name, ok: failures.length === 0, failures, seconds: (Date.now() - started) / 1000 };
}

const started = Date.now();
console.log(`[verify] LoomAI engineering baseline · Node ${process.versions.node}`);
console.log("[verify] backend + console + contracts run concurrently; output is prefixed per pipeline");

const pipelines = [];
pipelines.push(runPipeline("backend", "gradle", [
  ["backend: Gradle clean build (tests + bootJar)", gradle[0], [...gradle.slice(1), "--no-daemon", "clean", "build"], controlDir],
]));

const consoleSteps = [];
if (process.env.SKIP_INSTALL === "1") {
  console.log("[verify] SKIP_INSTALL=1 — reusing apps/console/node_modules");
} else {
  consoleSteps.push(["console: npm ci", npm, ["ci"], consoleDir]);
}
consoleSteps.push(["console: flow geometry tests", npm, ["test"], consoleDir]);
consoleSteps.push(["console: TypeScript", npm, ["run", "typecheck"], consoleDir]);
consoleSteps.push(["console: production build", npm, ["run", "build"], consoleDir]);
pipelines.push(runPipeline("console", "console", consoleSteps));

const contractsSteps = [];
if (process.env.SKIP_INSTALL === "1") {
  console.log("[verify] SKIP_INSTALL=1 — reusing contracts/node_modules");
} else {
  contractsSteps.push(["contracts: npm ci", npm, ["ci"], contractsDir]);
}
contractsSteps.push(["contracts: IR schema · OpenAPI fixtures · generated types · diff", npm, ["run", "verify"], contractsDir]);
pipelines.push(runPipeline("contracts", "contracts", contractsSteps));

const results = await Promise.all(pipelines);

console.log("\n[verify] docker compose config");
let dockerFailure = null;
if (process.env.SKIP_DOCKER === "1") {
  console.log("[verify] SKIP_DOCKER=1 — skipped");
} else {
  const docker = spawnSync("docker", ["compose", "version"], {
    cwd: root, stdio: "ignore", shell: process.platform === "win32",
  });
  if (docker.status === 0) {
    const compose = await runStep("docker compose config", "compose", "docker", ["compose", "config", "--quiet"], root);
    if (!compose.ok) dockerFailure = `docker compose config ${compose.detail}`;
  } else {
    console.log("[verify] docker compose not available — skipped config validation");
  }
}

const failures = results.flatMap((r) => r.failures);
if (dockerFailure) failures.push(dockerFailure);

console.log("\n[verify] summary");
for (const r of results) console.log(`  ${r.ok ? "ok  " : "FAIL"} ${r.name} (${r.seconds.toFixed(1)}s)`);
console.log(`  ${dockerFailure ? "FAIL" : "ok  "} docker compose config`);
const seconds = ((Date.now() - started) / 1000).toFixed(1);
if (failures.length > 0) {
  for (const failure of failures) console.error(`[verify] FAILED: ${failure}`);
  console.error(`\n[verify] FAILED in ${seconds}s`);
  process.exit(1);
}
console.log(`\n[verify] PASSED in ${seconds}s`);
console.log("[verify] Next: make demo   (Compose + seed), or make help for usual commands");
