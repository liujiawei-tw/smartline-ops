import { useState, type FormEvent } from "react";
import { useLocation, useNavigate } from "react-router";
import { api, ApiError } from "../api";
import type { User } from "../types";
import { homeForRole } from "../lib/navigation";

export function LoginPage({ onLogin, error: initialError }: { onLogin: (user: User) => void; error: string }) {
  const navigate = useNavigate();
  const location = useLocation();
  const notice = typeof location.state?.notice === "string" ? location.state.notice : "";
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState(initialError);
  const [busy, setBusy] = useState(false);
  const [showPassword,setShowPassword] = useState(false);

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (busy || !username.trim() || !password) return;
    setBusy(true);
    setError("");
    try {
      const user = await api.auth.login(username.trim(), password);
      onLogin(user);
      const from = location.state?.from as { pathname?: string; search?: string; hash?: string } | undefined;
      const destination = from?.pathname && from.pathname !== "/login"
        ? `${from.pathname}${from.search || ""}${from.hash || ""}`
        : homeForRole(user.role);
      navigate(destination, { replace: true });
    } catch (cause) {
      setError(cause instanceof ApiError ? cause.message : "登入服務暫時無法使用，請稍後再試。 ");
    } finally {
      setBusy(false);
    }
  };

  return <main className="fluid-login">
    <section className="fluid-login-story"><div className="fluid-brand"><span className="fluid-brand-symbol"><svg viewBox="0 0 48 48" aria-hidden="true"><path d="M4 25h10l7-13 8 24 7-13h8" fill="none" stroke="currentColor" strokeWidth="3.4" strokeLinecap="round" strokeLinejoin="round"/></svg></span><div><strong>SmartLine</strong><small>FLUID WORKSPACE</small></div></div>
      <div className="fluid-login-copy"><p>智慧產線監控與維修</p><h1>專注設備，<br/>讓工作更簡單。</h1><p>掌握設備現況、記錄工作與核對成果。</p><svg viewBox="0 0 420 150" aria-hidden="true"><path d="M0 76H420" stroke="#45626A"/><path d="M0 76H88l27-27 40 53 31-26h38l30-54 41 107 32-53h93" stroke="#9DE3D7" strokeWidth="3" fill="none" strokeLinecap="round" strokeLinejoin="round"/><circle cx="254" cy="22" r="5" fill="#D5F3EC"/></svg></div><small>模擬產線 · 不連接實體設備</small>
    </section>
    <section className="fluid-login-entry"><form className="fluid-login-form" onSubmit={submit}><header><h2>登入 SmartLine</h2><p>使用管理員建立的帳號。</p></header>{notice && <div className="success-notice" role="status">{notice}</div>}{error && <div className="error-notice" role="alert">{error}</div>}
      <label htmlFor="username">帳號</label><input id="username" name="username" autoComplete="username" required disabled={busy} value={username} onChange={event=>setUsername(event.target.value)} placeholder="輸入帳號"/>
      <label htmlFor="password">密碼</label><div className="fluid-password-input"><input id="password" name="password" type={showPassword?"text":"password"} autoComplete="current-password" required disabled={busy} value={password} onChange={event=>setPassword(event.target.value)} placeholder="輸入密碼"/><button type="button" aria-pressed={showPassword} onClick={()=>setShowPassword(v=>!v)}>{showPassword?"隱藏":"顯示"}</button></div>
      <button className="button button-primary" disabled={busy||!username.trim()||!password}>{busy?"登入中…":"登入"}</button><p className="fluid-login-help">登入後會依照你的角色進入工作空間。</p>
    </form></section>
  </main>;
}
