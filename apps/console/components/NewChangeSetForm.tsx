"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { ArtifactSummary, ChangeSetDetail, Problem } from "@/lib/types";

type ValueFormat = "auto" | "text" | "json";

function parseValue(raw: string, format: ValueFormat): unknown {
  const trimmed = raw.trim();
  if (trimmed === "") throw new Error("请填写新值（JSON 或纯文本）");
  if (format === "text") return raw;
  if (format === "json") {
    try {
      return JSON.parse(trimmed);
    } catch (e) {
      throw new Error(`新值不是合法的 JSON：${e instanceof Error ? e.message : "解析失败"}`);
    }
  }
  // Auto mode: JSON objects/arrays/quoted strings are parsed strictly; anything
  // else is kept as plain text exactly as typed (no silent number/boolean coercion).
  if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"")) {
    try {
      return JSON.parse(trimmed);
    } catch (e) {
      throw new Error(
        `新值看起来是 JSON，但格式不合法：${e instanceof Error ? e.message : "解析失败"}。如需纯文本请将“新值格式”改为“纯文本”。`,
      );
    }
  }
  return raw;
}

export function NewChangeSetForm({ projectId, baseRevision, artifacts }:
  { projectId: string; baseRevision: number; artifacts: ArtifactSummary[] }) {
  const router = useRouter();
  const [intent, setIntent] = useState("调整表单标题");
  const [artifactId, setArtifactId] = useState(artifacts[0]?.id ?? "");
  const [path, setPath] = useState("/spec/title");
  const [valueFormat, setValueFormat] = useState<ValueFormat>("auto");
  const [value, setValue] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!artifactId) return;
    setBusy(true);
    setError(null);
    try {
      const parsedValue = parseValue(value, valueFormat);
      const response = await fetch(`/api/projects/${projectId}/change-sets`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          intent,
          baseRevision,
          operations: [{ artifactId, op: "replace", path, value: parsedValue }],
        }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as Problem | null;
        throw new Error(problem?.detail ?? `创建失败（HTTP ${response.status}）`);
      }
      const detail = (await response.json()) as ChangeSetDetail;
      router.push(`/change-sets/${detail.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建失败");
    } finally {
      setBusy(false);
    }
  }

  if (artifacts.length === 0) {
    return <p className="empty">先有一个已接受工件才能创建变更。</p>;
  }

  return (
    <form className="form" onSubmit={submit}>
      <label>
        <span>变更意图</span>
        <input value={intent} onChange={(e) => setIntent(e.target.value)} required maxLength={4000} />
      </label>
      <label>
        <span>目标工件</span>
        <select value={artifactId} onChange={(e) => setArtifactId(e.target.value)}>
          {artifacts.map((artifact) => (
            <option key={artifact.id} value={artifact.id}>
              {artifact.kind} · {artifact.artifactKey}
            </option>
          ))}
        </select>
      </label>
      <div className="form-row">
        <label>
          <span>JSON Pointer</span>
          <input value={path} onChange={(e) => setPath(e.target.value)} required />
        </label>
        <label>
          <span>新值格式</span>
          <select value={valueFormat} onChange={(e) => setValueFormat(e.target.value as ValueFormat)}>
            <option value="auto">自动识别（JSON 或纯文本）</option>
            <option value="text">纯文本（作为字符串）</option>
            <option value="json">JSON（对象 / 数组 / 数字 / 布尔 / null）</option>
          </select>
        </label>
      </div>
      <label>
        <span>新值（JSON 或纯文本）</span>
        <textarea value={value} onChange={(e) => setValue(e.target.value)} required rows={4}
                  placeholder={valueFormat === "json"
                    ? '例如 {"label":"新标题"} 或 ["a","b"]'
                    : "直接输入纯文本（如 供应商信息表）；以 {、[ 或引号开头的输入按 JSON 严格解析"} />
      </label>
      {error && <p className="form-error">{error}</p>}
      <button className="btn primary" type="submit" disabled={busy}>
        {busy ? "创建中…" : "创建 ChangeSet"}
      </button>
    </form>
  );
}
