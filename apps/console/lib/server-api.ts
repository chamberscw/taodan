import { cache } from "react";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { SESSION_COOKIE } from "@/lib/session";

const controlBase = process.env.LOOM_CONTROL_URL ?? "http://localhost:8080";

/**
 * One cookie-store read per server request. A page typically issues several
 * readJson calls; memoising the token avoids re-entering the dynamic cookies()
 * API for every call while staying strictly request-scoped.
 */
const sessionToken = cache(async () => (await cookies()).get(SESSION_COOKIE)?.value);

export type ReadResult<T> = {
  data: T | null;
  error: string | null;
};

export type CurrentIdentity = {
  tenantId: string;
  userId: string;
  authMode: "session" | "demo-default" | "public";
};

async function request(path: string, token?: string): Promise<Response> {
  return fetch(`${controlBase}${path}`, {
    cache: "no-store",
    headers: token ? { Authorization: `Bearer ${token}` } : undefined,
  });
}

/**
 * Server Component read. No-store is deliberate: revisions and OCC tokens are
 * per-user state and must never be reused from a shared cache. The HttpOnly
 * demo session cookie is forwarded as Bearer; a 401 sends the user to /login.
 */
export async function readJson<T>(path: string): Promise<ReadResult<T>> {
  let response: Response;
  try {
    const token = await sessionToken();
    response = await request(path, token);
  } catch {
    return { data: null, error: "CONTROL_API_UNREACHABLE" };
  }
  if (response.status === 401) redirect("/login");
  if (!response.ok) return { data: null, error: `CONTROL_API_${response.status}` };
  return { data: (await response.json()) as T, error: null };
}

/** Public read used by /login (demo identity directory), never forwards a stale cookie. */
export async function readPublicJson<T>(path: string): Promise<ReadResult<T>> {
  try {
    const response = await request(path);
    if (!response.ok) return { data: null, error: `CONTROL_API_${response.status}` };
    return { data: (await response.json()) as T, error: null };
  } catch {
    return { data: null, error: "CONTROL_API_UNREACHABLE" };
  }
}

/** Header identity indicator; unlike readJson this never redirects. */
export async function currentIdentity(): Promise<CurrentIdentity | null> {
  try {
    const token = await sessionToken();
    if (!token) return null;
    const response = await request("/v1/auth/me", token);
    if (!response.ok) return null;
    return (await response.json()) as CurrentIdentity;
  } catch {
    return null;
  }
}
