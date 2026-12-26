import Link from "next/link";
import { LoginForm } from "@/components/LoginForm";
import { LogoutButton } from "@/components/LogoutButton";
import { currentIdentity, readPublicJson } from "@/lib/server-api";
import { safeNextPath } from "@/lib/session";

export const dynamic = "force-dynamic";

type DemoIdentity = { userId: string; roles: string[] };

export default async function LoginPage({
  searchParams,
}: {
  searchParams: Promise<{ next?: string }>;
}) {
  const params = await searchParams;
  const next = safeNextPath(params.next);
  const [identities, me] = await Promise.all([
    readPublicJson<DemoIdentity[]>("/v1/auth/demo-identities"),
    currentIdentity(),
  ]);
  const items = identities.data ?? [];

  return (
    <>
      <section className="hero login-hero">
        <p className="eyebrow">IDENTITY · FR-07-01</p>
        <h1>先确认，你是谁。</h1>
        <p className="lede">
          这是开发身份适配器，不是生产 OIDC。选择一个演示身份，服务器签发短期会话，
          然后所有页面读取和客户端 API 请求都以该身份的权限范围执行。
        </p>
        <div className="hero-meta">
          <span className="pill">Bearer session</span>
          <span className="pill">HttpOnly cookie</span>
          <span className="pill">default deny</span>
        </div>
      </section>

      {identities.error && (
        <div className="notice warn">
          <strong>无法读取演示身份。</strong> {identities.error}。请确认 control API 已启动、seed 已执行，且
          <code> LOOM_IDENTITY_DEMO_SESSION_ENABLED </code>未关闭。
        </div>
      )}

      <section className="two-column login-layout">
        <div className="panel login-panel">
          <div className="section-head">
            <div>
              <p className="eyebrow">SELECT A DEMO PERSONA</p>
              <h2>选择演示身份</h2>
            </div>
            <span className="muted">{items.length} 个可用</span>
          </div>
          <LoginForm identities={items} next={next} />
        </div>

        <aside className="stack">
          <div className="panel">
            <p className="eyebrow">CURRENT SESSION</p>
            {me ? (
              <>
                <h2>已登录</h2>
                <p className="muted"><code>{me.userId}</code></p>
                <p className="fineprint">tenant：<code>{me.tenantId}</code><br />认证方式：<code>{me.authMode}</code></p>
                <LogoutButton />
              </>
            ) : (
              <>
                <h2>尚未登录</h2>
                <p className="muted">
                  如果服务端启用了 <code>LOOM_IDENTITY_REQUIRE_AUTH=true</code>，未登录访问工作台会被送回这里。
                </p>
              </>
            )}
          </div>
          <div className="panel">
            <p className="eyebrow">HOW IT WORKS</p>
            <ol className="login-steps">
              <li>当 <code>/login/session</code> 向控制面申请 demo session。</li>
              <li>控制面只保存 token 的 SHA-256 哈希，并返回短期 bearer。</li>
              <li>浏览器只保存 HttpOnly Cookie；Next server 读取与 <code>/api/*</code> 代理都会附带 Bearer。</li>
              <li>控制面统一权限拦截按角色和项目决定允许、拒绝并写审计。</li>
            </ol>
            <div className="divider" />
            <Link className="btn secondary" href="/">返回工作台 →</Link>
          </div>
        </aside>
      </section>
    </>
  );
}
