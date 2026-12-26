"use client";

import { useState } from "react";

type Identity = { userId: string; roles: string[] };

const roleLabels: Record<string, string> = {
  platform_admin: "平台管理员",
  app_owner: "应用所有者",
  builder: "构建者",
  business_owner: "业务负责人",
  release_approver: "发布审批人",
  runtime_user: "运行用户",
  auditor: "审计员",
};

export function LoginForm({ identities, next }: { identities: Identity[]; next: string }) {
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function login(userId: string) {
    setBusy(userId);
    setError(null);
    try {
      const response = await fetch("/login/session", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ userId, next }),
      });
      const data = await response.json().catch(() => ({}));
      if (!response.ok) {
        setError(data.error ?? "登录失败，请重试");
        setBusy(null);
        return;
      }
      window.location.assign(data.next ?? next);
    } catch {
      setError("console 或 control API 暂不可达");
      setBusy(null);
    }
  }

  if (identities.length === 0) {
    return (
      <div className="empty">
        没有可用的演示身份。请先执行 seed，并确认 control API 的 demo session 已启用。
      </div>
    );
  }

  return (
    <>
      {error && (
        <div className="notice warn" role="alert">
          {error}
        </div>
      )}
      <div className="login-identities">
        {identities.map((identity) => (
          <button
            type="button"
            className="login-identity"
            key={identity.userId}
            disabled={busy !== null}
            onClick={() => login(identity.userId)}
            aria-busy={busy === identity.userId}
          >
            <span className="login-role-row">
              {identity.roles.map((role) => (
                <span className="pill" key={role}>{roleLabels[role] ?? role}</span>
              ))}
            </span>
            <code>{identity.userId}</code>
            <span className="login-arrow">{busy === identity.userId ? "正在进入…" : "以此身份进入 →"}</span>
          </button>
        ))}
      </div>
      <p className="fineprint">
        选择身份会向 <code>/v1/auth/demo-sessions</code> 签发短期 bearer，并写入
        HttpOnly Cookie。之后服务端数据读取和 <code>/api/*</code> 请求都会以该身份转发；
        身份不是权限，仍由统一权限拦截按角色动作和项目范围逐请求判断。
      </p>
    </>
  );
}
