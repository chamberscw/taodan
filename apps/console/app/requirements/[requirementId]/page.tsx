import Link from "next/link";
import { notFound } from "next/navigation";
import { AppSpecEditor } from "@/components/AppSpecEditor";
import { AttachmentUploader } from "@/components/AttachmentUploader";
import { ClarificationInbox } from "@/components/ClarificationInbox";
import { GenerationLauncher } from "@/components/GenerationLauncher";
import { fmtDate, shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import type {
  AppSpecRecord,
  EffectiveAccess,
  Project,
  Requirement,
  RequirementAnalysis,
  RequirementAttachment,
} from "@/lib/types";

export const dynamic = "force-dynamic";

type Spec = {
  outcome?: { goal?: string };
  scope?: { in?: string[]; out?: string[] };
  actors?: Array<{ id?: string; name?: string }>;
  data?: { entities?: Array<{ name?: string; fields?: Array<{ label?: string }> }> };
  process?: Array<{ name?: string; summary?: string }>;
  rules?: Array<{ text?: string }>;
  acceptance?: Array<{ id?: string; statement?: string }>;
  assumptions?: Array<{ id?: string; text?: string }>;
  openIssues?: Array<{ question?: string }>;
  clarifications?: Array<{
    id?: string;
    code?: string;
    question?: string;
    status?: string;
    answer?: string | null;
    assumption?: string | null;
    impactScore?: number;
    blocking?: boolean;
  }>;
};

const CLARIFICATION_STATUS: Record<string, string> = {
  open: "待回答", answered: "已回答", accepted: "按假设接受", rejected: "标记不阻断",
};

function strings(value: unknown): string[] {
  return Array.isArray(value) ? value.map(String) : [];
}

function sizeLabel(bytes: number): string {
  return bytes > 1024 * 1024 ? `${(bytes / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

export default async function RequirementPage({ params }:
  { params: Promise<{ requirementId: string }> }) {
  const { requirementId } = await params;
  // First wave: everything keyed only by requirementId. Second wave: reads that
  // need requirement.projectId. Two round trips either way, but the slow reads
  // no longer queue behind the requirement fetch.
  const [requirementResult, analysisResult, attachmentResult, appSpecResult] = await Promise.all([
    readJson<Requirement>(`/v1/requirements/${requirementId}`),
    readJson<RequirementAnalysis>(`/v1/requirements/${requirementId}/analysis`),
    readJson<RequirementAttachment[]>(`/v1/requirements/${requirementId}/attachments`),
    readJson<AppSpecRecord[]>(`/v1/requirements/${requirementId}/app-specs`),
  ]);
  if (!requirementResult.data) notFound();
  const requirement = requirementResult.data;
  const [projectResult, accessResult] = await Promise.all([
    readJson<Project>(`/v1/projects/${requirement.projectId}`),
    readJson<EffectiveAccess>(`/v1/access/me?projectId=${requirement.projectId}`),
  ]);
  const analysis = analysisResult.data;
  const attachments = attachmentResult.data ?? [];
  const appSpecs = appSpecResult.data ?? [];
  const latestSpec = appSpecs[0] ?? null;
  const latestConfirmed = appSpecs.find((item) => item.status === "confirmed") ?? null;
  const spec = (latestSpec?.content?.spec ?? undefined) as Spec | undefined;
  // New AppSpec drafts carry the full clarification trail; older drafts fall back to
  // the live analysis so the specification panel always lists the questions.
  type SpecClarification = NonNullable<Spec["clarifications"]>[number];
  const specClarifications: SpecClarification[] = spec?.clarifications?.length
    ? spec.clarifications
    : (analysis?.clarifications ?? []);
  const openCount = analysis?.clarifications.filter((clarification) => clarification.status === "open").length ?? 0;
  const can = (action: string) => accessResult.data?.actions.includes(action) ?? false;
  const canEdit = can("spec.edit");
  const canConfirm = can("spec.confirm");
  const roleSummary = accessResult.data?.roles?.join(" / ") || "no active role";

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${requirement.projectId}`}>{projectResult.data?.name ?? "项目"}</Link><span>/</span>
        <span>需求与 AppSpec</span>
      </div>
      <section className="project-head">
        <div>
          <p className="eyebrow">REQUIREMENT · {requirement.id}</p>
          <h1>先澄清，再确认。</h1>
          <p className="lede">
            原始需求不可变；识别摘要、澄清答案和 AppSpec 都回链到它。确认后的 AppSpec 是下游生成的唯一入口。
          </p>
        </div>
        <div className="stat-card">
          <span>需求状态</span>
          <strong className="stat-status">{requirement.status}</strong>
          <small>{analysis?.clarifications.length ?? 0} 个问题 · {openCount} 个待回答</small>
        </div>
      </section>

      <div className="kind-strip">
        <div className="kind-count"><strong>{analysis?.roles.length ?? 0}</strong><span>识别角色</span></div>
        <div className="kind-count"><strong>{analysis?.clarifications.length ?? 0}</strong><span>澄清问题</span></div>
        <div className="kind-count"><strong>{attachments.length}</strong><span>附件</span></div>
        <div className="kind-count"><strong>{appSpecs.length}</strong><span>AppSpec 版本</span></div>
        <div className="kind-count"><strong>{latestSpec?.versionNo ?? 0}</strong><span>最新版本</span></div>
        <div className="kind-count"><strong>{openCount}</strong><span>阻断项</span></div>
      </div>

      {latestSpec?.status === "draft" && !canConfirm && (
        <div className="notice warn" role="status">
          <strong>当前身份不能执行 H1 确认。</strong> 确认 AppSpec 需要 <code>spec.confirm</code>（业务负责人、构建者或应用所有者）。当前角色：{roleSummary}。
          请项目管理员在 {(can("project.member.read") || can("role.assign"))
            ? <Link className="text-link" href={`/projects/${requirement.projectId}/access`}>平台角色与权限</Link>
            : "平台角色与权限"}
          为业务负责人分配 <code>business_owner</code>，或为构建者分配 <code>builder</code>，然后到 <Link className="text-link" href="/login">登录 / 身份</Link> 切换为该用户确认。
          <span> 编辑与生成草稿仍需要 <code>spec.edit</code>。</span>
        </div>
      )}

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">RECOGNITION SUMMARY</p>
                <h2>识别摘要</h2>
              </div>
              <span className="pill subtle">启发式 · 非模型生成</span>
            </div>
            {analysis ? (
              <>
                <p className="analysis-goal">{analysis.goal}</p>
                <div className="summary-grid">
                  <SummaryItems title="角色" items={analysis.roles} />
                  <SummaryItems title="表单" items={analysis.forms} />
                  <SummaryItems title="流程" items={analysis.processes} />
                  <SummaryItems title="规则" items={analysis.rules} />
                </div>
              </>
            ) : <div className="empty">无识别摘要。请重新分析需求。</div>}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">CLARIFICATIONS · MAX 3 PER ROUND</p>
                <h2>澄清问题</h2>
              </div>
              <span className="muted">按上线影响排序</span>
            </div>
            {canEdit ? (
              <ClarificationInbox clarifications={analysis?.clarifications ?? []} />
            ) : (
              <>
                <ul className="approval-list">
                  {(analysis?.clarifications ?? []).length === 0
                    ? <li>暂无澄清问题。</li>
                    : (analysis?.clarifications ?? []).map((item) => <li key={item.id}>{item.question} · {item.status}</li>)}
                </ul>
                <p className="fineprint">当前身份只读；回答澄清需要 <code>spec.edit</code>。</p>
              </>
            )}
            <p className="fineprint">
              选择“不确定，按假设处理”会生成带接受人 / 时间的假设条目，并进入 AppSpec 的 assumptions。
              未回答的阻断项会让“确认 AppSpec”返回 409 OPEN_CLARIFICATIONS。
            </p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">APPSPEC · H1 GATE</p>
                <h2>需求规格书</h2>
              </div>
              {latestSpec && <span className={`status status-${latestSpec.status}`}>{latestSpec.status}</span>}
            </div>

            {latestSpec && spec ? (
              <>
                <p className="fineprint">
                  v{latestSpec.versionNo} · {latestSpec.status} · digest {shortHash(latestSpec.digest)}
                  {latestSpec.confirmedAt ? ` · 确认于 ${fmtDate(latestSpec.confirmedAt)}` : ""}
                </p>
                <h3 className="spec-goal">{spec.outcome?.goal ?? "（未填写目标）"}</h3>
                <div className="scope-grid">
                  <div><span>包含</span><ul>{(spec.scope?.in ?? []).map((item) => <li key={item}>{item}</li>)}</ul></div>
                  <div><span>不包含</span><ul>{(spec.scope?.out ?? []).map((item) => <li key={item}>{item}</li>)}</ul></div>
                </div>
                <div className="summary-grid">
                  <SummaryItems title="应用角色" items={strings(spec.actors?.map((actor) => actor.name))} />
                  <SummaryItems title="验收标准" items={strings(spec.acceptance?.map((item) => `${item.id}: ${item.statement}`))} />
                  <SummaryItems title="未决问题" items={strings(spec.openIssues?.map((item) => item.question))} />
                  <SummaryItems title="假设" items={strings(spec.assumptions?.map((item) => item.text))} />
                </div>
                <div className="spec-clarifications">
                  <div className="section-head">
                    <div>
                      <p className="eyebrow">CLARIFICATIONS IN SPEC</p>
                      <h3>澄清问答（{specClarifications.length}）</h3>
                    </div>
                  </div>
                  {specClarifications.length === 0 ? (
                    <p className="fineprint">该需求没有澄清问题。</p>
                  ) : (
                    <ol className="spec-clarification-list">
                      {specClarifications.map((item, index) => {
                        const status = item.status ?? "open";
                        return (
                          <li key={item.id ?? index}>
                            <span className={`status status-${status}`}>{CLARIFICATION_STATUS[status] ?? status}</span>
                            <div>
                              <strong>{item.question}</strong>
                              <p className="fineprint">
                                {status === "open"
                                  ? "待回答：已列入 openIssues，回答后重新生成 AppSpec 草稿。"
                                  : `回答：${item.assumption || item.answer || "（无文本）"}`}
                              </p>
                            </div>
                          </li>
                        );
                      })}
                    </ol>
                  )}
                </div>
              </>
            ) : (
              <div className="empty">还没有 AppSpec 草稿。先生成一份，再编辑并确认。</div>
            )}
            <AppSpecEditor key={latestSpec?.id ?? "none"} requirementId={requirementId} latest={latestSpec}
                           canEdit={canEdit} canConfirm={canConfirm} />
            <div className="generation-entry">
              <p className="eyebrow">FR-02 · DEPENDENCY-ORDERED GENERATION</p>
              {latestConfirmed && canEdit ? (
                <GenerationLauncher appSpecId={latestConfirmed.id} />
              ) : latestConfirmed ? (
                <p className="fineprint">AppSpec 已确认；运行生成计划需要 <code>spec.edit</code>。</p>
              ) : (
                <p className="fineprint">确认 AppSpec 后才能生成依赖排序的表单、流程、规则、视图与权限。</p>
              )}
            </div>
            {appSpecs.length > 0 && (
              <details className="version-history">
                <summary>版本历史 ({appSpecs.length})</summary>
                <ul>
                  {appSpecs.map((item) => (
                    <li key={item.id}>
                      <strong>v{item.versionNo}</strong> · {item.status} · {fmtDate(item.createdAt)}
                      {item.supersededByVersionNo ? ` · 被 v${item.supersededByVersionNo} 替代` : ""}
                    </li>
                  ))}
                </ul>
              </details>
            )}
          </div>
        </div>

        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">SOURCE TEXT · IMMUTABLE</p>
            <h2>原始需求</h2>
            <p className="source-text">{requirement.sourceText}</p>
            <p className="fineprint">created {fmtDate(requirement.createdAt)} · id {requirement.id}</p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ATTACHMENTS</p>
                <h2>附件与证据</h2>
              </div>
              <span className="muted">{attachments.length}</span>
            </div>
            {canEdit ? <AttachmentUploader requirementId={requirementId} /> : (
              <p className="fineprint">当前身份只读，上传附件需要 <code>spec.edit</code>。</p>
            )}
            {attachments.length === 0 ? (
              <p className="fineprint">支持 PDF、DOCX、TXT；单文件 ≤20 MB。解析失败仍保留原文件，可点击“重新解析”。</p>
            ) : (
              <div className="attachment-cards">
                {attachments.map((attachment) => (
                  <article className="attachment-card" key={attachment.id}>
                    <div>
                      <strong>{attachment.fileName}</strong>
                      <span>{sizeLabel(attachment.sizeBytes)} · {attachment.parseStatus}</span>
                    </div>
                    <a href={`/api/attachments/${attachment.id}/content`} target="_blank" rel="noreferrer">
                      下载原件
                    </a>
                    {attachment.parseError && <p className="form-error">{attachment.parseError}</p>}
                    {attachment.segments.length > 0 && (
                      <details>
                        <summary>{attachment.segments.length} 个定位片段</summary>
                        {attachment.segments.slice(0, 12).map((segment) => (
                          <p className="citation" key={`${attachment.id}-${segment.locator}`}>
                            <a href={`/api/attachments/${attachment.id}/content#${segment.locator.startsWith("page:") ? "page=" + segment.locator.slice(5) : segment.locator}`}
                               target="_blank" rel="noreferrer">{segment.locator}</a>
                            <span>{segment.text}</span>
                          </p>
                        ))}
                      </details>
                    )}
                  </article>
                ))}
              </div>
            )}
          </div>
        </aside>
      </section>
    </>
  );
}

function SummaryItems({ title, items }: { title: string; items: string[] }) {
  return (
    <div className="summary-items">
      <span>{title}</span>
      {items.length === 0 ? <p className="fineprint">暂无</p> : (
        <div className="role-tags">
          {items.map((item) => <span className="pill subtle" key={item}>{item}</span>)}
        </div>
      )}
    </div>
  );
}
