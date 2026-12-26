"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { LocalSuggestionPanel } from "./LocalSuggestionPanel";
import { useDesignerHistory } from "@/lib/use-designer-history";
import { DesignerHistoryControls } from "./DesignerHistoryControls";
import { LockPanel } from "./LockPanel";
import type { DesignerDocument, DesignerField, DesignerFinding, DesignerSection } from "@/lib/types";

type Props = { artifactId: string; projectId: string; baseRevision: number; revisionNo: number; initialContent: DesignerDocument };

function clone<T>(value: T): T { return JSON.parse(JSON.stringify(value)) as T; }

function normalized(input: DesignerDocument): DesignerDocument {
  const doc = clone(input);
  if (!doc.spec.layout) doc.spec.layout = { sections: [] };
  if (!Array.isArray(doc.spec.layout.sections)) doc.spec.layout.sections = [];
  if (doc.spec.layout.sections.length === 0) {
    doc.spec.layout.sections = [{ id: "sec.main", title: "基本信息", fieldIds: doc.spec.fields.map((f) => f.id) }];
  }
  return doc;
}

export function FormDesigner({ artifactId, projectId, baseRevision, revisionNo, initialContent }: Props) {
  const router = useRouter();
  const [doc, setDoc] = useState<DesignerDocument>(() => normalized(initialContent));
  const history = useDesignerHistory(doc, setDoc, `loom-designer:form:${artifactId}:${revisionNo}`);
  const [selectedId, setSelectedId] = useState<string | null>(initialContent.spec.fields[0]?.id ?? null);
  const [previewValues, setPreviewValues] = useState<Record<string, string>>({});
  const [findings, setFindings] = useState<DesignerFinding[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const fields = doc.spec.fields;
  const sections = doc.spec.layout.sections;
  const selected = fields.find((field) => field.id === selectedId) ?? null;
  const fieldById = new Map(fields.map((field) => [field.id, field]));
  const selectedFieldIndex = fields.findIndex((field) => field.id === selectedId);
  const suggestionPath = selectedFieldIndex >= 0 ? `/spec/fields/${selectedFieldIndex}` : "/spec";

  function edit(mutate: (next: DesignerDocument) => void) {
    history.record(doc);
    setDoc((previous) => {
      const next = clone(previous);
      mutate(next);
      return next;
    });
    setFindings([]);
  }

  function addField(sectionId: string) {
    const suffix = Math.random().toString(36).slice(2, 8);
    const field: DesignerField = {
      id: `field.new_${suffix}`, key: `newField_${suffix}`, label: "新字段", type: "text", required: false,
    };
    edit((next) => {
      next.spec.fields.push(field);
      let target = next.spec.layout.sections.find((section) => section.id === sectionId);
      if (!target) target = next.spec.layout.sections[0];
      target.fieldIds.push(field.id);
    });
    setSelectedId(field.id);
  }

  function duplicateField(field: DesignerField) {
    const suffix = Math.random().toString(36).slice(2, 8);
    const copy: DesignerField = {
      ...clone(field), id: `field.copy_${suffix}`, key: `${field.key}_copy_${suffix}`, label: `${field.label}（副本）`,
    };
    edit((next) => {
      const at = next.spec.fields.findIndex((item) => item.id === field.id);
      next.spec.fields.splice(at + 1, 0, copy);
      for (const section of next.spec.layout.sections) {
        const index = section.fieldIds.indexOf(field.id);
        if (index >= 0) { section.fieldIds.splice(index + 1, 0, copy.id); break; }
      }
    });
    setSelectedId(copy.id);
  }

  function deleteField(field: DesignerField) {
    edit((next) => {
      next.spec.fields = next.spec.fields.filter((item) => item.id !== field.id);
      next.spec.layout.sections.forEach((section) => {
        section.fieldIds = section.fieldIds.filter((id) => id !== field.id);
      });
    });
    if (selectedId === field.id) setSelectedId(fields.find((item) => item.id !== field.id)?.id ?? null);
  }

  function moveField(field: DesignerField, direction: -1 | 1) {
    edit((next) => {
      for (const section of next.spec.layout.sections) {
        const index = section.fieldIds.indexOf(field.id);
        if (index < 0) continue;
        const target = index + direction;
        if (target < 0 || target >= section.fieldIds.length) return;
        [section.fieldIds[index], section.fieldIds[target]] = [section.fieldIds[target], section.fieldIds[index]];
        return;
      }
    });
  }

  function addSection() {
    const section: DesignerSection = { id: `sec.${Math.random().toString(36).slice(2, 8)}`, title: "新章节", fieldIds: [] };
    edit((next) => { next.spec.layout.sections.push(section); });
  }

  function removeSection(section: DesignerSection) {
    if (sections.length <= 1) return;
    edit((next) => {
      const rest = next.spec.layout.sections.filter((item) => item.id !== section.id);
      rest[0].fieldIds.push(...section.fieldIds);
      next.spec.layout.sections = rest;
    });
  }

  function moveFieldToSection(field: DesignerField, sectionId: string) {
    edit((next) => {
      next.spec.layout.sections.forEach((section) => {
        section.fieldIds = section.fieldIds.filter((id) => id !== field.id);
      });
      next.spec.layout.sections.find((section) => section.id === sectionId)?.fieldIds.push(field.id);
    });
  }

  function updateSelected(patch: Partial<DesignerField>) {
    if (!selectedId) return;
    edit((next) => {
      const target = next.spec.fields.find((field) => field.id === selectedId);
      if (target) Object.assign(target, patch);
    });
  }

  function updateFieldValue(key: string, raw: string) {
    setPreviewValues((previous) => ({ ...previous, [key]: raw }));
  }

  async function submitCandidate() {
    setBusy(true); setError(null); setFindings([]);
    try {
      const validationResponse = await fetch("/api/lowcode/forms/validate", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(doc),
      });
      if (!validationResponse.ok) throw new Error(`表单校验失败（HTTP ${validationResponse.status}）`);
      const validation = (await validationResponse.json()) as { valid: boolean; findings: DesignerFinding[] };
      setFindings(validation.findings ?? []);
      if (!validation.valid) throw new Error("表单定义未通过 G0/G1 校验，请先修复下面的 finding。");

      const response = await fetch(`/api/projects/${projectId}/change-sets`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          intent: `表单设计器：${doc.spec.title || "未命名表单"}`,
          baseRevision,
          operations: [{ artifactId, op: "replace", path: "/spec", value: doc.spec }],
        }),
      });
      if (!response.ok) {
        const problem = (await response.json().catch(() => null)) as { detail?: string; code?: string } | null;
        throw new Error(problem?.detail ?? `提交候选失败（HTTP ${response.status}）`);
      }
      const changeSet = (await response.json()) as { id: string };
      const validationRun = await fetch(`/api/change-sets/${changeSet.id}/validate`, { method: "POST" });
      if (!validationRun.ok) throw new Error("候选已创建，但 validate 失败；请在候选页重试");
      router.push(`/change-sets/${changeSet.id}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "提交失败");
    } finally { setBusy(false); }
  }

  return (
    <div>
      <section className="designer-toolbar panel">
        <label>
          <span>表单标题</span>
          <input className="designer-title-input" value={doc.spec.title}
                 onChange={(e) => edit((next) => { next.spec.title = e.target.value; })} />
        </label>
        <span className="pill subtle">base rev {baseRevision}</span>
        <span className="pill subtle">artifact rev {revisionNo}</span>
        <span className="muted">dataEntity · {doc.spec.dataEntity}</span>
        <a className="btn secondary" href={`/history/${artifactId}`}>版本历史 →</a>
        <button className="btn primary" type="button" onClick={submitCandidate} disabled={busy}>
          {busy ? "校验并提交中…" : "提交候选变更（H2 审核）"}
        </button>
      </section>
      <LockPanel projectId={projectId} artifactId={artifactId} defaultPath={suggestionPath} />
      <DesignerHistoryControls history={history} />
      <LocalSuggestionPanel artifactId={artifactId} defaultSelectionPath={suggestionPath} />
      {error && <div className="notice warn">{error}</div>}
      {findings.length > 0 && (
        <div className="designer-findings">
          {findings.map((finding, index) => (
            <div className="finding" key={`${finding.code}-${finding.path}-${index}`}>
              <strong>{finding.gate} · {finding.code}</strong>
              <span>{finding.message}</span>
              <code>{finding.path}</code>
            </div>
          ))}
        </div>
      )}

      <div className="designer-grid">
        <div className="designer-canvas">
          {sections.map((section) => (
            <section className="designer-section" key={section.id}>
              <header>
                <input value={section.title} aria-label="章节标题"
                       onChange={(e) => edit((next) => {
                         const target = next.spec.layout.sections.find((item) => item.id === section.id);
                         if (target) target.title = e.target.value;
                       })} />
                {sections.length > 1 && (
                  <button className="btn tiny" type="button" onClick={() => removeSection(section)}>删除章节</button>
                )}
              </header>
              <div className="designer-fields">
                {section.fieldIds.map((id, index) => {
                  const field = fieldById.get(id);
                  if (!field) return null;
                  return (
                    <div className={`designer-field-card ${selectedId === field.id ? "selected" : ""}`} key={field.id}>
                      <button className="designer-field-select" type="button" onClick={() => setSelectedId(field.id)}>
                        <span className="drag-handle">⋮⋮</span>
                        <span>
                          <strong>{field.label || "（未命名）"}</strong>
                          <small>{field.type} · {field.key}</small>
                        </span>
                        {field.required && <i className="required-dot">*</i>}
                      </button>
                      <div className="designer-field-actions">
                        <button type="button" disabled={index === 0} onClick={() => moveField(field, -1)}>↑</button>
                        <button type="button" disabled={index === section.fieldIds.length - 1} onClick={() => moveField(field, 1)}>↓</button>
                        <button type="button" onClick={() => duplicateField(field)}>复制</button>
                        <button type="button" onClick={() => deleteField(field)}>删除</button>
                      </div>
                    </div>
                  );
                })}
              </div>
              <button className="btn secondary" type="button" onClick={() => addField(section.id)}>+ 添加字段</button>
            </section>
          ))}
          <button className="btn secondary" type="button" onClick={addSection}>+ 添加章节</button>
        </div>

        <aside className="designer-properties panel">
          <p className="eyebrow">PROPERTIES</p>
          <h2>字段属性</h2>
          {!selected ? <div className="empty">从左侧画布选择一个字段。</div> : (
            <div className="designer-property-form">
              <label><span>字段 ID（稳定，不可改）</span><input value={selected.id} readOnly /></label>
              <label><span>字段 key</span><input value={selected.key} onChange={(e) => updateSelected({ key: e.target.value })} /></label>
              <label><span>标签</span><input value={selected.label} onChange={(e) => updateSelected({ label: e.target.value })} /></label>
              <label><span>类型</span>
                <select value={selected.type} onChange={(e) => updateSelected({ type: e.target.value })}>
                  {["text", "textarea", "number", "currency", "date", "select", "user", "department", "attachment"].map((type) => (
                    <option value={type} key={type}>{type}</option>
                  ))}
                </select>
              </label>
              <div className="designer-checks">
                <label><input type="checkbox" checked={selected.required ?? false}
                              onChange={(e) => updateSelected({ required: e.target.checked })} /> 必填</label>
                <label><input type="checkbox" checked={selected.multiple ?? false}
                              onChange={(e) => updateSelected({ multiple: e.target.checked })} /> 多值</label>
              </div>
              <label><span>占位提示</span><input value={selected.placeholder ?? ""}
                                                onChange={(e) => updateSelected({ placeholder: e.target.value || undefined })} /></label>
              <label><span>帮助文本</span><textarea rows={2} value={selected.helpText ?? ""}
                                                 onChange={(e) => updateSelected({ helpText: e.target.value || undefined })} /></label>
              {["number", "currency", "date"].includes(selected.type) && (
                <div className="form-row">
                  <label><span>最小</span><input value={selected.min ?? ""}
                                               onChange={(e) => updateSelected({ min: e.target.value || undefined })} /></label>
                  <label><span>最大</span><input value={selected.max ?? ""}
                                               onChange={(e) => updateSelected({ max: e.target.value || undefined })} /></label>
                </div>
              )}
              {["text", "textarea"].includes(selected.type) && (
                <>
                  <div className="form-row">
                    <label><span>最小长度</span><input type="number" value={selected.minLength ?? ""}
                                                     onChange={(e) => updateSelected({ minLength: e.target.value ? Number(e.target.value) : undefined })} /></label>
                    <label><span>最大长度</span><input type="number" value={selected.maxLength ?? ""}
                                                     onChange={(e) => updateSelected({ maxLength: e.target.value ? Number(e.target.value) : undefined })} /></label>
                  </div>
                  <label><span>正则 pattern</span><input value={selected.pattern ?? ""}
                                                       onChange={(e) => updateSelected({ pattern: e.target.value || undefined })} /></label>
                </>
              )}
              <section className="designer-property-group">
                <p className="eyebrow">LAYOUT</p>
                <label><span>所属章节</span>
                  <select value={sections.find((s) => s.fieldIds.includes(selected.id))?.id ?? ""}
                          onChange={(e) => moveFieldToSection(selected, e.target.value)}>
                    {sections.map((section) => <option key={section.id} value={section.id}>{section.title || section.id}</option>)}
                  </select>
                </label>
              </section>
              {selected.type === "select" && (
                <JsonField label="选项 options（JSON）" value={selected.options ?? []}
                           onChange={(value) => updateSelected({ options: value as DesignerField["options"] })} />
              )}
              <JsonField label="校验器 validators（JSON 数组）" value={selected.validators ?? []}
                         arrayOnly onChange={(value) => updateSelected({ validators: value as unknown[] })} />
              <JsonField label="显示条件 visibleWhen（JSON）" value={selected.visibleWhen} allowEmpty
                         onChange={(value) => updateSelected({ visibleWhen: value })} />
              <JsonField label="只读条件 readOnlyWhen（JSON）" value={selected.readOnlyWhen} allowEmpty
                         onChange={(value) => updateSelected({ readOnlyWhen: value })} />
              <JsonField label="必填条件 requiredWhen（JSON）" value={selected.requiredWhen} allowEmpty
                         onChange={(value) => updateSelected({ requiredWhen: value })} />
            </div>
          )}
        </aside>

        <aside className="designer-preview panel">
          <p className="eyebrow">LIVE PREVIEW</p>
          <h2>{doc.spec.title || "未命名表单"}</h2>
          <p className="fineprint">按当前条件表达式实时判断可见 / 必填 / 只读；预览值只用于演示。</p>
          {sections.map((section) => (
            <section key={`preview-${section.id}`} className="preview-section">
              <h3>{section.title}</h3>
              {section.fieldIds.map((id) => {
                const field = fieldById.get(id);
                if (!field) return null;
                const context = { form: previewValues };
                const visible = field.visibleWhen ? evaluate(field.visibleWhen, context) : true;
                if (!visible) return null;
                const readOnly = field.readOnlyWhen ? evaluate(field.readOnlyWhen, context) : false;
                const required = Boolean(field.required) || Boolean(field.requiredWhen && evaluate(field.requiredWhen, context));
                return (
                  <label className="trial-field" key={`preview-field-${field.id}`}>
                    <span>{field.label || field.key}{required && <i className="required-dot">*</i>}</span>
                    {field.type === "select" ? (
                      <select disabled={readOnly} value={previewValues[field.key] ?? ""}
                              onChange={(e) => updateFieldValue(field.key, e.target.value)}>
                        <option value="">请选择</option>
                        {(field.options ?? []).map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
                      </select>
                    ) : field.type === "textarea" ? (
                      <textarea rows={2} disabled={readOnly} value={previewValues[field.key] ?? ""}
                                placeholder={field.placeholder ?? ""}
                                onChange={(e) => updateFieldValue(field.key, e.target.value)} />
                    ) : (
                      <input disabled={readOnly} value={previewValues[field.key] ?? ""}
                             placeholder={field.placeholder ?? ""}
                             onChange={(e) => updateFieldValue(field.key, e.target.value)} />
                    )}
                    {field.helpText && <small>{field.helpText}</small>}
                  </label>
                );
              })}
            </section>
          ))}
        </aside>
      </div>
    </div>
  );
}

function JsonField({ label, value, onChange, allowEmpty, arrayOnly }: {
  label: string; value: unknown; onChange: (value: unknown) => void; allowEmpty?: boolean; arrayOnly?: boolean;
}) {
  const [text, setText] = useState(value === undefined ? "" : JSON.stringify(value, null, 2));
  const [localError, setLocalError] = useState<string | null>(null);
  function commit() {
    if (text.trim() === "") {
      if (!allowEmpty) { setLocalError("不能为空"); return; }
      setLocalError(null); onChange(undefined); return;
    }
    try {
      const parsed = JSON.parse(text) as unknown;
      if (arrayOnly && !Array.isArray(parsed)) { setLocalError("必须是 JSON 数组"); return; }
      setLocalError(null); onChange(parsed);
    } catch { setLocalError("JSON 语法错误"); }
  }
  return (
    <label className="designer-json-field">
      <span>{label}</span>
      <textarea rows={4} spellCheck={false} value={text}
                onChange={(e) => { setText(e.target.value); setLocalError(null); }} onBlur={commit} />
      {localError && <small className="field-error">{localError}</small>}
    </label>
  );
}

/** The preview evaluator mirrors the read-only ConditionExpr subset; the server remains authoritative. */
function evaluate(expression: unknown, context: Record<string, unknown>): boolean {
  if (!expression || typeof expression !== "object") return true;
  const expr = expression as Record<string, unknown>;
  const op = String(expr.op ?? "");
  const resolve = (v: unknown): unknown => {
    if (v && typeof v === "object") {
      const node = v as Record<string, unknown>;
      if (typeof node.var === "string") {
        let current: unknown = context;
        for (const part of node.var.split(".")) current = current && typeof current === "object" ? (current as Record<string, unknown>)[part] : undefined;
        return current;
      }
      if ("lit" in node) return node.lit;
    }
    return undefined;
  };
  const num = (v: unknown): number | null => {
    if (v === null || v === undefined || v === "") return null;
    const n = Number(v);
    return Number.isNaN(n) ? null : n;
  };
  const compare = (a: unknown, b: unknown): number => {
    const na = num(a), nb = num(b);
    if (na !== null && nb !== null) return na - nb;
    return String(a ?? "").localeCompare(String(b ?? ""));
  };
  const eq = (a: unknown, b: unknown) => {
    const na = num(a), nb = num(b);
    if (na !== null && nb !== null) return na === nb;
    return a === b;
  };
  try {
    switch (op) {
      case "eq": return eq(resolve(expr.left), resolve(expr.right));
      case "ne": return !eq(resolve(expr.left), resolve(expr.right));
      case "gt": return compare(resolve(expr.left), resolve(expr.right)) > 0;
      case "gte": return compare(resolve(expr.left), resolve(expr.right)) >= 0;
      case "lt": return compare(resolve(expr.left), resolve(expr.right)) < 0;
      case "lte": return compare(resolve(expr.left), resolve(expr.right)) <= 0;
      case "in": return Array.isArray(expr.values) && expr.values.some((v) => eq(resolve(expr.left), v));
      case "isNull": { const v = resolve(expr.value); return v === null || v === undefined || v === ""; }
      case "notNull": { const v = resolve(expr.value); return !(v === null || v === undefined || v === ""); }
      case "not": return !evaluate(expr.arg, context);
      case "and": return Array.isArray(expr.args) && expr.args.every((arg) => evaluate(arg, context));
      case "or": return Array.isArray(expr.args) && expr.args.some((arg) => evaluate(arg, context));
      default: return false;
    }
  } catch { return false; }
}
