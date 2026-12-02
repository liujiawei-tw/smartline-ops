import { NavLink, Outlet, useNavigate } from "react-router";
import { useState, type FormEvent } from "react";
import { api } from "../api";
import { Icon } from "./Icon";
import type { User } from "../types";

const links = [
  { to: "/monitoring", label: "產線監控", short: "監控", icon: "monitor" as const },
  { to: "/assistant", label: "AI 助手", short: "AI 助手", icon: "assistant" as const },
  { to: "/maintenance", label: "維修紀錄", short: "維修", icon: "maintenance" as const },
  { to: "/knowledge", label: "知識文件", short: "知識庫", icon: "knowledge" as const },
];

export function Shell({ user, onLogout }: { user: User; onLogout: () => Promise<void> }) {
  const navigate = useNavigate();
  const canSimulate = user.role === "ENGINEER" || user.role === "ADMIN";
  const [showPassword, setShowPassword] = useState(false);
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [passwordBusy, setPasswordBusy] = useState(false);
  const [passwordError, setPasswordError] = useState("");
  const [passwordNotice, setPasswordNotice] = useState("");
  const changePassword = async (event: FormEvent) => {
    event.preventDefault(); setPasswordError(""); setPasswordNotice("");
    if (Array.from(newPassword).length < 1 || Array.from(newPassword).length > 4) { setPasswordError("新密碼請輸入 1–4 個字元，不限字母、數字或符號。"); return; }
    setPasswordBusy(true);
    try {
      await api.auth.changePassword(currentPassword, newPassword);
      setCurrentPassword(""); setNewPassword(""); setShowPassword(false);
      await onLogout();
      navigate("/login", { replace: true, state: { notice: "密碼已更新，請使用新密碼重新登入。" } });
    }
    catch (cause) { setPasswordError(cause instanceof Error ? cause.message : "密碼未能更新，請稍後重試。"); }
    finally { setPasswordBusy(false); }
  };
  return (
    <div className="app-frame">
      <a className="skip-link" href="#main-content">跳至主要內容</a>
      <aside className="sidebar" aria-label="主要導覽">
        <div className="brand"><div className="brand-mark" aria-hidden="true"><span /><span /><span /></div><div><strong>SmartLine</strong><small>OPERATIONS</small></div></div>
        <div className="environment-tag"><span className="pulse-dot" />模擬產線環境</div>
        <nav className="side-nav">
          <p className="nav-caption">工作台</p>
          {links.map((item) => <NavLink key={item.to} to={item.to} className={({ isActive }) => `nav-link${isActive ? " active" : ""}`}><span className="nav-icon"><Icon name={item.icon} /></span><span>{item.label}</span></NavLink>)}
          {user.role === "ADMIN" && <><p className="nav-caption nav-caption-spaced">管理</p><NavLink to="/users" className={({ isActive }) => `nav-link${isActive ? " active" : ""}`} aria-label="使用者管理"><span className="nav-icon"><Icon name="user" /></span><span>使用者管理</span></NavLink></>}
          {canSimulate && <NavLink to="/simulator" className={({ isActive }) => `nav-link${isActive ? " active" : ""}`} aria-label="模擬控制"><span className="nav-icon"><Icon name="simulator" /></span><span>模擬控制</span></NavLink>}
        </nav>
        <div className="sidebar-footer"><div className="connection-indicator"><span className="pulse-dot" />內部平台</div><span className="muted-xs">SmartLine-Ops · MVP 5.0</span></div>
      </aside>
      <div className="main-column">
        <header className="topbar"><button className="mobile-brand" onClick={() => navigate("/monitoring")} aria-label="回到產線監控"><span className="brand-mark small"><span /><span /><span /></span><strong>SmartLine</strong></button><div className="topbar-context"><span className="context-dot" />產線監控系統</div><div className="user-menu"><div className="avatar" aria-hidden="true">{user.username.slice(0, 1).toUpperCase()}</div><div className="user-identity"><strong>{user.username}</strong><small>{roleLabel(user.role)}</small></div><button className="text-button password-toggle" aria-expanded={showPassword} aria-controls="password-settings" onClick={() => { setShowPassword((value) => !value); setPasswordError(""); setPasswordNotice(""); }}>更改密碼</button><button className="text-button logout-button" onClick={() => void onLogout()} aria-label="登出">登出</button></div></header>
        {passwordNotice && <div className="success-notice account-notice" role="status">{passwordNotice}</div>}{showPassword && <section className="password-settings" id="password-settings" aria-label="更改密碼"><form className="password-form" onSubmit={(event) => void changePassword(event)}><h2>更改密碼</h2><p>新密碼為 1–4 個字元，不限字母、數字或符號。</p>{passwordError && <div className="error-notice" role="alert">{passwordError}</div>}<label className="field-label">目前密碼<input type="password" autoComplete="current-password" required value={currentPassword} onChange={(event) => setCurrentPassword(event.target.value)} /></label><label className="field-label">新密碼<input type="password" autoComplete="new-password" required value={newPassword} onChange={(event) => setNewPassword(event.target.value)} /></label><div className="action-row"><button className="button button-primary" disabled={passwordBusy}>{passwordBusy ? "更新中…" : "儲存新密碼"}</button><button type="button" className="button button-secondary" disabled={passwordBusy} onClick={() => { setShowPassword(false); setCurrentPassword(""); setNewPassword(""); }}>取消</button></div></form></section>}<div className="simulation-notice"><span className="notice-symbol" aria-hidden="true">i</span><span>模擬產線環境 · 畫面數據及設備文件為作品集模擬內容，不連接實體機台。</span></div>
        <div className="route-content" id="main-content" tabIndex={-1}><Outlet /></div>
      </div>
      <nav className={`mobile-nav${canSimulate ? " admin-nav" : ""}`} aria-label="手機導覽">{links.map((item) => <NavLink key={item.to} to={item.to} className={({ isActive }) => `mobile-nav-item${isActive ? " active" : ""}`}><Icon name={item.icon} size={19} /><small>{item.short}</small></NavLink>)}{canSimulate && <NavLink to={user.role === "ADMIN" ? "/users" : "/simulator"} className={({ isActive }) => `mobile-nav-item${isActive ? " active" : ""}`}><Icon name={user.role === "ADMIN" ? "user" : "simulator"} size={19} /><small>{user.role === "ADMIN" ? "管理" : "模擬"}</small></NavLink>}</nav>
    </div>
  );
}

function roleLabel(role: User["role"]) {
  return role === "ADMIN" ? "管理者" : role === "ENGINEER" ? "維修工程師" : "產線人員";
}
