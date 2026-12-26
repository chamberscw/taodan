"use client";

import { useRouter } from "next/navigation";
import { useRef, useState } from "react";

export function AttachmentUploader({ requirementId }: { requirementId: string }) {
  const router = useRouter();
  const input = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function upload(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const file = input.current?.files?.[0];
    if (!file) {
      setError("请选择一个 PDF、DOCX 或 TXT 文件");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const form = new FormData();
      form.append("file", file);
      const response = await fetch(`/api/requirements/${requirementId}/attachments`, {
        method: "POST",
        body: form,
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string } | null;
        throw new Error(problem?.detail ?? `上传失败（HTTP ${response.status}）`);
      }
      if (input.current) input.current.value = "";
      router.refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "上传失败");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="upload-form" onSubmit={upload}>
      <input ref={input} type="file" accept=".pdf,.docx,.txt" aria-label="需求附件" />
      <button className="btn secondary" type="submit" disabled={busy}>
        {busy ? "解析中…" : "上传并解析"}
      </button>
      {error && <p className="form-error">{error}</p>}
    </form>
  );
}
