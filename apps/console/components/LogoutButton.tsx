"use client";

import { useState } from "react";

export function LogoutButton() {
  const [busy, setBusy] = useState(false);
  async function logout() {
    setBusy(true);
    try {
      await fetch("/login/session/current", { method: "DELETE" });
      window.location.assign("/login");
    } catch {
      setBusy(false);
    }
  }
  return (
    <button type="button" className="btn secondary" onClick={logout} disabled={busy}>
      {busy ? "退出中…" : "退出登录"}
    </button>
  );
}
