"use client";

import Link from "next/link";
import { useState } from "react";

export type ReleaseDeployment = {
  id: string;
  releaseId?: string;
  environment: string;
  status: string;
  trafficPercent: number;
};

export type ReleaseApproval = {
  id: string;
  status: string;
  requestedBy: string;
  decidedBy?: string | null;
  consumedAt?: string | null;
};

export type PreflightCheck = { key: string; status: string; message: string };

export function ReleaseWorkflowPanel({
  releaseId,
  projectId,
  activeReleaseId,
  releaseApprovedBy,
  deployments,
  approvals,
  preflight,
  rollbackAvailable,
  actorId,
  canRequest,
  canApprove,
  canTest,
}: {
  releaseId: string;
  projectId: string;
  activeReleaseId?: string | null;
  releaseApprovedBy?: string | null;
  deployments: ReleaseDeployment[];
  approvals: ReleaseApproval[];
  preflight: { status: string; checks: PreflightCheck[] } | null;
  rollbackAvailable: boolean;
  actorId?: string | null;
  canRequest: boolean;
  canApprove: boolean;
  canTest: boolean;
}) {
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [note, setNote] = useState("");
  const [comment, setComment] = useState("");
  const [traffic, setTraffic] = useState(() => {
    const current = deployments.find((d) => d.environment === "prod" && d.status !== "rolled_back");
    return String(current?.trafficPercent ?? 100);
  });

  async function problem(response: Response, fallback: string): Promise<string> {
    const data = (await response.json().catch(() => null)) as { detail?: string; code?: string } | null;
    return data?.detail ?? data?.code ?? `${fallback}（HTTP ${response.status}）`;
  }

  async function post(path: string, body: unknown, key: string) {
    setBusy(key);
    setError(null);
    try {
      const response = await fetch(path, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      });
      if (!response.ok) {
        setError(await problem(response, "请求失败"));
        setBusy(null);
        return;
      }
      window.location.reload();
    } catch {
      setError("请求失败，console 或 control API 暂不可达");
      setBusy(null);
    }
  }

  async function generateTests() {
    setBusy("tests");
    setError(null);
    try {
      const generated = await fetch(`/api/projects/${projectId}/test-cases/generate`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: "{}",
      });
      if (!generated.ok) {
        setError(await problem(generated, "生成测试用例失败"));
        setBusy(null);
        return;
      }
      const checked = await fetch(`/api/releases/${releaseId}/preflight`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: "{}",
      });
      if (!checked.ok) {
        setError(await problem(checked, "重新运行发布前检查失败"));
        setBusy(null);
        return;
      }
      window.location.reload();
    } catch {
      setError("请求失败，console 或 control API 暂不可达");
      setBusy(null);
    }
  }

  const activeIn = (environment: string) =>
    deployments.some((d) => d.environment === environment && (d.status === "active" || d.status === "canary"));
  const devActive = activeIn("dev");
  const stagingActive = activeIn("staging");
  const prodDeployment = deployments.find((d) => d.environment === "prod");
  const prodActive = Boolean(activeReleaseId) && activeReleaseId === releaseId;
  const pending = approvals.find((a) => a.status === "pending");
  const approved = approvals.find((a) => a.status === "approved" && !a.consumedAt);
  const blockers = preflight?.checks?.filter((c) => c.status === "blocker") ?? [];
  const testBlocked = blockers.some((c) => c.key === "P0_TEST_RESULTS" || c.key === "G5_P0_COVERAGE");
  const preflightPassed = preflight?.status === "passed";
  const trafficValue = Number(traffic);
  const trafficValid = Number.isInteger(trafficValue) && trafficValue >= 1 && trafficValue <= 100;

  return (
    <div className="approval-panel">
      {error && <div className="notice warn" role="alert">{error}</div>}
      <div className="impact-grid">
        <span>dev：{devActive ? "已部署" : "未部署"}</span>
        <span>staging：{stagingActive ? "已部署" : "未部署"}</span>
        <span>preflight：{preflight?.status ?? "未运行"}</span>
        <span>H3：{pending ? "待审批" : approved ? "已通过（待使用）" : "未申请"}</span>
        <span>prod：{prodActive ? "当前生效" : prodDeployment ? prodDeployment.status : "未发布"}</span>
      </div>

      {blockers.length > 0 && (
        <div className="notice warn">
          <strong>发布前检查有 {blockers.length} 个阻塞项</strong>
          <ul className="approval-list">
            {blockers.map((check) => (
              <li key={check.key}>
                {check.key} · {check.message}
                {check.key === "OPEN_ATOMIC_GROUPS" && (
                  <> · <Link className="text-link" href={`/projects/${projectId}`}>处理候选变更 →</Link></>
                )}
                {check.key === "SPEC_CONFIRMED" && (
                  <> · <Link className="text-link" href={`/projects/${projectId}`}>查看需求与 AppSpec →</Link></>
                )}
                {check.key === "RELEASE_APPROVER_PRESENT" && (
                  <> · <Link className="text-link" href={`/projects/${projectId}/access`}>分配 release_approver（需平台管理员）→</Link></>
                )}
              </li>
            ))}
          </ul>
        </div>
      )}

      <div className="approval-actions">
        <button className="btn secondary" type="button" disabled={busy !== null}
                onClick={() => post(`/api/releases/${releaseId}/preflight`, {}, "preflight")}>
          {busy === "preflight" ? "检查中…" : "运行发布前检查"}
        </button>
        {testBlocked && canTest && (
          <button className="btn secondary" type="button" disabled={busy !== null} onClick={generateTests}>
            {busy === "tests" ? "生成并模拟中…" : "生成并运行测试用例"}
          </button>
        )}
        {!devActive && canRequest && (
          <button className="btn primary" type="button" disabled={busy !== null}
                  onClick={() => post(`/api/releases/${releaseId}/promote`, { environment: "dev" }, "dev")}>
            {busy === "dev" ? "部署中…" : "部署到 dev"}
          </button>
        )}
        {devActive && !stagingActive && canRequest && (
          <button className="btn primary" type="button" disabled={busy !== null}
                  onClick={() => post(`/api/releases/${releaseId}/promote`, { environment: "staging" }, "staging")}>
            {busy === "staging" ? "部署中…" : "部署到 staging"}
          </button>
        )}
      </div>

      {stagingActive && !pending && !approved && (canRequest || canApprove) && (
        <div className="approval-pending">
          <label className="task-field">
            <span>审批申请说明（可选）</span>
            <input value={note} onChange={(e) => setNote(e.target.value)} placeholder="给发布审批人的背景说明" />
          </label>
          <button className="btn primary" type="button" disabled={busy !== null}
                  onClick={() => post(`/api/releases/${releaseId}/approval-requests`, { note }, "request")}>
            {busy === "request" ? "提交中…" : "申请 H3 发布审批"}
          </button>
        </div>
      )}

      {pending && (
        <div className="approval-pending">
          <div>
            <span className="pill">待审批 {pending.id.slice(0, 8)}</span>
            <p className="fineprint">申请人 {pending.requestedBy.slice(0, 8)} · 需独立 release_approver 审批（申请人不能审批自己的发布）。</p>
          </div>
          {canApprove && pending.requestedBy !== actorId ? (
            <div>
              <label className="task-field">
                <span>审批意见（可选）</span>
                <textarea rows={2} value={comment} onChange={(e) => setComment(e.target.value)}
                          placeholder="记录给申请人的意见" />
              </label>
              <div className="approval-actions">
                <button className="btn primary" type="button" disabled={busy !== null}
                        onClick={() => post(`/api/release-approvals/${pending.id}/decide`, { decision: "approve", note: comment }, `approve-${pending.id}`)}>
                  {busy === `approve-${pending.id}` ? "提交中…" : "通过"}
                </button>
                <button className="btn secondary" type="button" disabled={busy !== null}
                        onClick={() => post(`/api/release-approvals/${pending.id}/decide`, { decision: "reject", note: comment }, `reject-${pending.id}`)}>
                  {busy === `reject-${pending.id}` ? "提交中…" : "驳回"}
                </button>
              </div>
            </div>
          ) : pending.requestedBy === actorId ? (
            <span className="fineprint">当前身份是本次申请的发起人，需切换到其他 release_approver 账号审批。</span>
          ) : (
            <span className="fineprint">当前身份没有 release.approve；请切换到已分配 release_approver 的账号审批。</span>
          )}
        </div>
      )}

      {approved && stagingActive && (
        <div className="approval-pending">
          <div>
            <span className="pill">H3 已通过 {approved.id.slice(0, 8)}</span>
            <p className="fineprint">审批人 {approved.decidedBy?.slice(0, 8) ?? "—"} · 生产发布会一次性消费该审批。</p>
            {!preflightPassed && <p className="fineprint">最新 preflight 不是 passed，需先运行并通过发布前检查。</p>}
          </div>
          {canRequest && preflightPassed && (
            <div className="inline-actions">
              <label className="task-field">
                <span>生产流量 %</span>
                <input type="number" min={1} max={100} value={traffic}
                       onChange={(e) => setTraffic(e.target.value)} style={{ width: 96 }} />
              </label>
              <button className="btn primary" type="button" disabled={busy !== null || !trafficValid || !approved.decidedBy}
                      onClick={() => post(`/api/releases/${releaseId}/promote`, {
                        environment: "prod",
                        approvalId: approved.id,
                        approvedBy: approved.decidedBy,
                        trafficPercent: trafficValue,
                        note,
                      }, "prod")}>
                {busy === "prod" ? "发布中…" : trafficValue < 100 ? `灰度发布（${trafficValue}%）` : "生产发布"}
              </button>
            </div>
          )}
        </div>
      )}

      {prodDeployment && ["active", "canary", "paused"].includes(prodDeployment.status) && canRequest && (
        <div className="approval-pending">
          <span className="pill">prod {prodDeployment.status} · 流量 {prodDeployment.trafficPercent}%</span>
          <div className="inline-actions">
            <label className="task-field">
              <span>调整流量 %</span>
              <input type="number" min={1} max={100} value={traffic}
                     onChange={(e) => setTraffic(e.target.value)} style={{ width: 96 }} />
            </label>
            <button className="btn secondary" type="button" disabled={busy !== null || !trafficValid}
                    onClick={() => post(`/api/releases/${releaseId}/traffic`, { trafficPercent: trafficValue }, "traffic")}>
              {busy === "traffic" ? "更新中…" : "更新流量"}
            </button>
          </div>
        </div>
      )}

      {rollbackAvailable && releaseApprovedBy && (canRequest || canApprove) && (
        <div className="approval-pending">
          <span className="fineprint">
            当前为生产生效版本，可回滚到上一生产版本（沿用已记录的发布审批人 {releaseApprovedBy.slice(0, 8)}）。
          </span>
          <button className="btn secondary" type="button" disabled={busy !== null}
                  onClick={() => post(`/api/releases/${releaseId}/rollback`, { approvedBy: releaseApprovedBy, note: comment }, "rollback")}>
            {busy === "rollback" ? "回滚中…" : "回滚到上一生产版本"}
          </button>
        </div>
      )}

      {!canRequest && (
        <p className="fineprint">当前身份没有 release.request，只能查看发布与审批记录。</p>
      )}
    </div>
  );
}
