"use client";

import { useState } from "react";
import type { ProcessSpec, ProcessValidationResult } from "@/lib/types";

export function ProcessTrial({ artifactId, spec }: { artifactId: string; spec: ProcessSpec }) {
  const [result, setResult] = useState<ProcessValidationResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function validate() {
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/lowcode/processes/${artifactId}/validate`, { method: "POST" });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `流程校验失败（HTTP ${response.status}）`);
      }
      setResult((await response.json()) as ProcessValidationResult);
    } catch (e) {
      setError(e instanceof Error ? e.message : "流程校验失败");
      setResult(null);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <div className="trial-tools">
        <span className="muted">{spec.nodes.length} 节点 · {spec.flows.length} 连线 · {spec.timers?.length ?? 0} 个 timer</span>
        <button className="btn secondary" type="button" onClick={validate} disabled={busy}>
          {busy ? "校验中…" : "校验流程图"}
        </button>
      </div>
      <div className="process-nodes">
        {spec.nodes.map((node) => (
          <span className={`process-node node-${String(node.type)}`} key={String(node.id)}>
            {String(node.id)} <small>{String(node.type)}</small>
          </span>
        ))}
      </div>
      {error && <p className="form-error">{error}</p>}
      {result && (
        <div className="trial-output">
          <p className={`status ${result.valid ? "status-passed" : "status-blocked"}`}>
            {result.valid ? "图校验通过" : `${result.findings.length} 个 finding`}
          </p>
          {result.findings.map((finding) => (
            <div className="finding" key={`${finding.code}-${finding.path}`}>
              <strong>{finding.gate} · {finding.code}</strong>
              <span>{finding.message}</span>
              <code>{finding.path}</code>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
