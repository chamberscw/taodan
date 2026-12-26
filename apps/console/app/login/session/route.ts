import { NextRequest, NextResponse } from "next/server";
import { SESSION_COOKIE, isSecureRequest, safeNextPath } from "@/lib/session";

const controlBase = process.env.LOOM_CONTROL_URL ?? "http://localhost:8080";

export async function POST(request: NextRequest) {
  let body: { userId?: unknown; next?: unknown };
  try { body = await request.json(); } catch { return NextResponse.json({ error: "请求格式无效" }, { status: 400 }); }
  const userId = typeof body.userId === "string" ? body.userId : "";
  if (!/^[0-9a-fA-F-]{36}$/.test(userId)) return NextResponse.json({ error: "请选择有效的演示身份" }, { status: 400 });
  let upstream: Response;
  try {
    upstream = await fetch(`${controlBase}/v1/auth/demo-sessions`, {
      method: "POST", cache: "no-store", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ userId }),
    });
  } catch {
    return NextResponse.json({ error: "control API 暂不可达" }, { status: 503 });
  }
  if (!upstream.ok) return NextResponse.json({ error: "无法以该演示身份登录" }, { status: 401 });
  const session = await upstream.json() as { token: string; userId: string; expiresAt: string; roles: string[] };
  const response = NextResponse.json({ ok: true, userId: session.userId, roles: session.roles, next: safeNextPath(body.next) }, { status: 201 });
  response.cookies.set(SESSION_COOKIE, session.token, {
    httpOnly: true, sameSite: "lax", path: "/", secure: isSecureRequest(request),
    expires: new Date(session.expiresAt),
  });
  return response;
}
