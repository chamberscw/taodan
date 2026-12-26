import type { Metadata } from "next";
import Link from "next/link";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: "LoomAI · Control Plane",
  description: "灵构 AI 低代码平台的设计态控制台（Phase 0 walking skeleton）",
};

export default function RootLayout({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <html lang="zh-CN">
      <body>
        <header className="topbar">
          <div className="topbar-inner">
            <Link className="brand" href="/">
              <span className="brand-mark">L</span>
              <span>
                灵构 LoomAI
                <small>CONTROL PLANE · PHASE 0 + LOW-CODE</small>
              </span>
            </Link>
            <nav className="topnav" aria-label="主导航">
              <Link href="/">工作台</Link>
              <Link href="/login">登录 / 身份</Link>
              <Link href="/observability">可观测性</Link>
              <a href="/api/health" target="_blank" rel="noreferrer">API health</a>
            </nav>
          </div>
        </header>
        <main className="shell">{children}</main>
        <footer className="footer">
          <span>LMA-LC-010 / LMA-LC-011 · 低代码 IR · 设计评审稿</span>
          <span>Next.js 16 App Router · Spring Boot 3.5 · MySQL 8.4</span>
        </footer>
      </body>
    </html>
  );
}
