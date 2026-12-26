export const SESSION_COOKIE = "loom_session";

/** Only allow same-origin absolute paths after login. */
export function safeNextPath(value: unknown): string {
  if (typeof value !== "string" || !value.startsWith("/") || value.startsWith("//")) return "/";
  if (value.startsWith("/login")) return "/";
  return value;
}

/** Do not force Secure on local HTTP; behind TLS/proxy set x-forwarded-proto: https. */
export function isSecureRequest(request: { nextUrl: { protocol: string }; headers: Headers }): boolean {
  const forwarded = request.headers.get("x-forwarded-proto")?.split(",")[0]?.trim();
  return request.nextUrl.protocol === "https:" || forwarded === "https";
}
