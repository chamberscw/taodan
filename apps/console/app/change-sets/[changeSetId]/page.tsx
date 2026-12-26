import Link from "next/link";
import { notFound } from "next/navigation";
import { ChangeSetActions } from "@/components/ChangeSetActions";
import { fmtDate, shortHash } from "@/lib/format";
import { readJson } from "@/lib/server-api";
import { gateStateLabel, orderedGateEntries, validationGateInfo } from "@/lib/validation-gates";
import type { ChangeSetDetail, SemanticDiffView } from "@/lib/types";

export const dynamic = "force-dynamic";

function valuePreview(value: unknown): string {
  if (value === null || value === undefined) return "—";
  const text = typeof value === "string" ? value : JSON.stringify(value);
  return text.length > 180 ? `${text.slice(0, 180)}…` : text;
}

export default async function ChangeSetPage({ params }:
  { params: Promise<{ changeSetId: string }> }) {
  const { changeSetId } = await params;
  // Detail and semantic diff are independent reads keyed by the same id; issue
  // them together so the page costs one round trip instead of two.
  const [result, diffResult] = await Promise.all([
    readJson<ChangeSetDetail>(`/v1/change-sets/${changeSetId}`),
    readJson<SemanticDiffView>(`/v1/change-sets/${changeSetId}/diff`),
  ]);
  if (!result.data) notFound();
  const detail = result.data;
  const semantic = diffResult.data;

  return (
    <>
      <div className="crumbs">
        <Link href="/">工作台</Link><span>/</span>
        <Link href={`/projects/${detail.projectId}`}>项目</Link><span>/</span>
        <span>ChangeSet</span>
      </div>

      <section className="project-head">
        <div>
          <p className="eyebrow">CHANGE SET · {detail.id}</p>
          <h1>{detail.intent}</h1>
          <p className="lede">
            这是 H2 审查的对象：版本基线固定、原子组决定可审、apply 在一个本地事务中切指针。
          </p>
        </div>
        <div className="stat-card">
          <span>状态</span>
          <strong className="stat-status">{detail.status}</strong>
          <small>
            base rev {detail.baseRevision}
            {detail.projectDraftRevision !== undefined && <> · 当前草稿 rev {detail.projectDraftRevision}</>}
            {" · "}{detail.reviewMode}
          </small>
          {detail.projectDraftRevision !== undefined
            && detail.baseRevision !== detail.projectDraftRevision
            && (detail.status === "open" || detail.status === "in_review") && (
              <small>已过期：草稿已推进，无法 validate / apply</small>
            )}
        </div>
      </section>

      <section className="two-column">
        <div className="stack">
          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">OPERATIONS</p>
                <h2>候选操作</h2>
              </div>
              <span className="muted">{detail.operations.length} 条</span>
            </div>
            {detail.operations.length === 0 ? (
              <div className="empty">此 ChangeSet 没有操作。</div>
            ) : (
              <div className="operation-list">
                {detail.operations.map((op) => (
                  <div className="operation" key={op.id}>
                    <div className="operation-index">#{op.seq}</div>
                    <div>
                      <div className="operation-code"><b>{op.op}</b> {op.path}</div>
                      <p>value → {valuePreview(op.value)}</p>
                      <span className="fineprint">artifact {op.artifactId} · state {op.state}</span>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">VALIDATION</p>
                <h2>校验快照</h2>
              </div>
              {detail.latestValidation && (
                <span className={`status status-${detail.latestValidation.status}`}>
                  {detail.latestValidation.status}
                </span>
              )}
            </div>
            {!detail.latestValidation ? (
              <div className="empty">
                尚未 validate。运行后将得到 G0 结构 / G1 引用 / G2 语义 /
                G3 权限安全 / G4 执行测试五层结果与 findings。
              </div>
            ) : (
              <>
                <p className="fineprint">
                  candidate digest <code>{shortHash(detail.latestValidation.candidateDigest)}</code> · {fmtDate(detail.latestValidation.createdAt)}
                </p>
                <div className="gate-grid">
                  {orderedGateEntries(detail.latestValidation.gates ?? {}).map(([gate, state]) => {
                    const info = validationGateInfo(gate);
                    return (
                      <div className={`gate gate-${state}`} key={gate}>
                        <strong>{gate} · {info.label}</strong>
                        <p className="gate-desc">{info.description}</p>
                        <span className="gate-state">{gateStateLabel(state)}（{state}）</span>
                      </div>
                    );
                  })}
                </div>
                {(detail.latestValidation.findings?.length ?? 0) === 0 ? (
                  <p className="form-success">G0–G4 无 finding（五层校验均未发现问题）。</p>
                ) : (
                  <div className="validation-findings">
                    {detail.latestValidation.findings?.map((finding) => (
                      <div className="finding" key={finding.id}>
                        <strong>{finding.gate} {validationGateInfo(finding.gate).label} · {finding.code} · {finding.severity}</strong>
                        <span>{finding.message}</span>
                        {finding.path && <code>{finding.path}</code>}
                      </div>
                    ))}
                  </div>
                )}
              </>
            )}
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">SEMANTIC DIFF</p>
                <h2>前 / 后语义变化</h2>
              </div>
              <span className="muted">{semantic ? `${semantic.artifacts.length} 个工件` : "暂不可用"}</span>
            </div>
            {!semantic || semantic.artifacts.length === 0 ? (
              <div className="empty">暂无语义 Diff。</div>
            ) : semantic.artifacts.map((artifact) => (
              <article className="semantic-artifact" key={artifact.artifactId}>
                <header>
                  <strong>{artifact.artifactKey}</strong>
                  <span className="pill subtle">{artifact.kind}</span>
                  <span className="muted">{artifact.summary}</span>
                </header>
                {artifact.changes.length === 0 ? <p className="fineprint">无结构变化。</p> : (
                  <div className="semantic-changes">
                    {artifact.changes.map((change, index) => (
                      <div className={`semantic-change ${change.changeType}`} key={`${change.path}-${index}`}>
                        <span className="semantic-badge">{change.changeType}</span>
                        <div>
                          <strong>{change.entityType} · {change.label || change.entityId}</strong>
                          <code>{change.path}</code>
                          {change.changedFields.length > 0 && <span className="fineprint">改字段：{change.changedFields.join(", ")}</span>}
                          {change.changeType === "modified" && (
                            <div className="semantic-values"><span>前：{valuePreview(change.before)}</span><span>后：{valuePreview(change.after)}</span></div>
                          )}
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </article>
            ))}
            <p className="fineprint">语义 Diff 按稳定 ID 对齐：重命名显示为 modified，不显示为删除+新增。确定性计算，不调用模型。</p>
          </div>

          <div className="panel">
            <div className="section-head">
              <div>
                <p className="eyebrow">ATOMIC GROUPS</p>
                <h2>原子组</h2>
              </div>
            </div>
            {detail.atomicGroups.map((group) => (
              <div className="group-row" key={group.id}>
                <div>
                  <strong>G-{group.groupNo}</strong>
                  <span className={`pill risk-${group.riskLevel}`}>{group.riskLevel}</span>
                </div>
                <p>{group.reason || "未填写分组理由"}</p>
                <span className="fineprint">{group.id}</span>
              </div>
            ))}
          </div>
        </div>

        <aside className="stack">
          <div className="panel form-panel">
            <p className="eyebrow">H2 GATE</p>
            <h2>审查并应用</h2>
            <ChangeSetActions detail={detail} />
            <p className="fineprint">
              后端已接入确定性 G0–G4 分层校验与 G4 测试模拟；
              OCC、单事务 apply、不可变 revision 与 outbox 仍保持不变。
              幂等键、完整权限拦截与 H3 仍未接入，不能当作生产审批面。
            </p>
          </div>

          <div className="panel">
            <p className="eyebrow">BASE REVISION</p>
            <div className="big-number">{detail.baseRevision}</div>
            <p className="fineprint">
              apply 的 If-Match 必须再取一次当前 project.draftRevision 并等于此值。
              若被其他人推进，返回 409，而不是自动合并。
            </p>
          </div>
        </aside>
      </section>
    </>
  );
}
