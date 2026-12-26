"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import type { Problem } from "@/lib/types";

export function NewRequirementForm({ projectId }: { projectId: string }) {
  const router = useRouter();
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const response = await fetch(`/api/projects/${projectId}/requirements`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ sourceText: text }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as Problem | null;
        if (response.status === 403 || response.status === 404 || problem?.code === "RESOURCE_NOT_FOUND") {
          throw new Error("当前身份没有提交需求的权限（需要 spec.edit）。请在「登录 / 身份」切换到应用所有者或构建者，或请项目管理员分配可编辑角色。");
        }
        throw new Error(problem?.detail ?? `提交失败（HTTP ${response.status}）`);
      }
      const created = (await response.json()) as { id: string };
      setText("");
      router.push(`/requirements/${created.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "提交失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={submit}>
      <label>
        <span>需求原文</span>
        <textarea value={text} onChange={(e) => setText(e.target.value)} rows={7} required
                  maxLength={20000} placeholder="描述要解决的问题、范围与验收想法……" />
      </label>
      {error && <p className="form-error">{error}</p>}
      <button className="btn primary" type="submit" disabled={busy}>
        {busy ? "提交中…" : "提交需求"}
      </button>
    </form>
  );
}
