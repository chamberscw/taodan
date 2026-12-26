import { NextRequest, NextResponse } from "next/server";
import { SESSION_COOKIE, isSecureRequest } from "@/lib/session";

const controlBase = process.env.LOOM_CONTROL_URL ?? "http://localhost:8080";

export async function DELETE(request: NextRequest) {
  const token = request.cookies.get(SESSION_COOKIE)?.value;
  if (token) {
    try {
      await fetch(`${controlBase}/v1/auth/demo-sessions/current`, {
        method: "DELETE", cache: "no-store", headers: { Authorization: `Bearer ${token}` },
      });
    } catch { /* local cookie still gets cleared */ }
  }
  const response = NextResponse.json({ ok: true });
  response.cookies.set(SESSION_COOKIE, "", { httpOnly: true, sameSite: "lax", path: "/", secure: isSecureRequest(request), maxAge: 0 });
  return response;
}
