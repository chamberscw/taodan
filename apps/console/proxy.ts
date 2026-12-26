import { NextRequest, NextResponse } from "next/server";
import { SESSION_COOKIE } from "@/lib/session";

/**
 * Browser components call same-origin /api/* (rewritten to control /v1/*).
 * The HttpOnly demo session cookie is converted to a Bearer header here so
 * every client fetch is evaluated as the logged-in persona, not demo-default.
 */
export function proxy(request: NextRequest) {
  if (request.nextUrl.pathname === "/api/health") return NextResponse.next();
  const token = request.cookies.get(SESSION_COOKIE)?.value;
  if (!token) return NextResponse.next();
  const headers = new Headers(request.headers);
  if (!headers.has("authorization")) headers.set("authorization", `Bearer ${token}`);
  return NextResponse.next({ request: { headers } });
}

export const config = { matcher: "/api/:path*" };
