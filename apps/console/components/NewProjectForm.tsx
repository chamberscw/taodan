"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Problem, Project } from "@/lib/types";

export function NewProjectForm() {
  const router = useRouter();
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const response = await fetch("/api/projects", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ name, description: description || null }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as Problem | null;
        throw new Error(problem?.detail ?? `创建失败（HTTP ${response.status}）`);
      }
      const created = (await response.json()) as Project;
      setName("");
      setDescription("");
      router.push(`/projects/${created.id}`);
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "创建失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={submit}>
      <label>
        <span>项目名称</span>
        <input value={name} onChange={(e) => setName(e.target.value)} required maxLength={120}
               placeholder="例如：采购付款申请" />
      </label>
      <label>
        <span>项目说明</span>
        <textarea value={description} onChange={(e) => setDescription(e.target.value)} rows={3}
                  maxLength={2000} placeholder="可选；只用于展示" />
      </label>
      {error && <p className="form-error">{error}</p>}
      <button className="btn primary" type="submit" disabled={busy}>
        {busy ? "创建中…" : "创建项目"}
      </button>
    </form>
  );
}
