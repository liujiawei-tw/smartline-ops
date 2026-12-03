import { useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router";
import { api, ApiError } from "../api";
import type { User } from "../types";

export function LoginPage({ onLogin, error: initialError }: { onLogin: (user: User) => void; error: string }) {
  const navigate = useNavigate();
  const location = useLocation();
  const notice = typeof location.state?.notice === "string" ? location.state.notice : "";
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState(initialError);
  const [busy, setBusy] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    setBusy(true);
    setError("");
    try {
      const user = await api.auth.login(username.trim(), password);
      onLogin(user);
      const from = location.state?.from as { pathname?: string; search?: string; hash?: string } | undefined;
      const destination = from?.pathname && from.pathname !== "/login"
        ? `${from.pathname}${from.search || ""}${from.hash || ""}`
        : user.role !== "VIEWER" && window.matchMedia("(max-width: 1023px)").matches ? "/workspace" : "/monitoring";
      navigate(destination, { replace: true });
    } catch (cause) {
      setError(cause instanceof ApiError ? cause.message : "登入服務暫時無法使用，請稍後再試。 ");
    } finally {
      setBusy(false);
    }
  };

  return (
    <main className="login-screen">
      <div className="login-visual"><div className="brand brand-large"><div className="brand-mark"><span /><span /><span /></div><div><strong>SmartLine</strong><small>OPERATIONS</small></div></div><div className="login-copy"><p className="eyebrow">智慧產線監控與維修平台</p><h1>讓設備狀態、<br />維修經驗與知識<br /><em>在同一個地方流動。</em></h1><p>即時掌握產線脈動，並以可追溯的資料支援維修判斷。</p></div><div className="login-visual-footer">SMARTLINE-OPS <span>·</span> MVP 5.0</div><div className="visual-lines" aria-hidden="true"><i /><i /><i /><i /></div></div>
      <div className="login-form-side"><form className="login-form" onSubmit={(event) => void submit(event)}><div className="login-heading"><span className="form-kicker">歡迎使用</span><h2>登入工作台</h2><p>請使用管理員建立的帳號登入。</p></div>{notice && <div className="success-notice" role="status">{notice}</div>}{error && <div className="error-notice" role="alert">{error}</div>}<label className="field-label" htmlFor="username">帳號</label><input id="username" name="username" autoComplete="username" required value={username} onChange={(event) => setUsername(event.target.value)} placeholder="輸入帳號" /><label className="field-label" htmlFor="password">密碼</label><input id="password" name="password" type="password" autoComplete="current-password" required value={password} onChange={(event) => setPassword(event.target.value)} placeholder="輸入密碼" /><button className="button button-primary login-submit" disabled={busy}>{busy ? "登入中…" : "登入 SmartLine"}<span aria-hidden="true">→</span></button><p className="login-footnote">此系統為模擬產線作品集，不連接實體設備。</p></form></div>
    </main>
  );
}
