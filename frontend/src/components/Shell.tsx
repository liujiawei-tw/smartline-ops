import { Link, Outlet, useLocation, useNavigate } from "react-router";
import { useState, type FormEvent } from "react";
import { api } from "../api";
import { Icon } from "./Icon";
import type { User } from "../types";

type NavigationItem = { to: string; label: string; short: string; icon: "maintenance" | "monitor" | "assistant" | "knowledge" | "user" | "simulator" };
const workbench: NavigationItem = { to: "/workspace", label: "工作台", short: "工作台", icon: "maintenance" };
const equipment: NavigationItem = { to: "/monitoring", label: "設備", short: "設備", icon: "monitor" };
const assistant: NavigationItem = { to: "/assistant", label: "AI 助手", short: "AI 助手", icon: "assistant" };
const records: NavigationItem = { to: "/maintenance", label: "維修紀錄", short: "紀錄", icon: "knowledge" };
const myRequests: NavigationItem = { to: "/maintenance?mine=1", label: "我的報修", short: "我的報修", icon: "knowledge" };
const knowledge: NavigationItem = { to: "/knowledge", label: "知識文件", short: "知識", icon: "knowledge" };
const simulator: NavigationItem = { to: "/simulator", label: "模擬控制", short: "模擬", icon: "simulator" };
const users: NavigationItem = { to: "/users", label: "使用者管理", short: "帳號", icon: "user" };

export function Shell({ user, onLogout }: { user: User; onLogout: () => Promise<void> }) {
  const navigate = useNavigate();
  const isWorkspaceTask = useLocation().pathname.startsWith("/workspace/");
  const [showMore, setShowMore] = useState(false);
  const [showPassword, setShowPassword] = useState(false);
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [passwordBusy, setPasswordBusy] = useState(false);
  const [passwordError, setPasswordError] = useState("");
  const [passwordNotice, setPasswordNotice] = useState("");
  const isOperator = user.role === "OPERATOR";
  const mainLinks = isOperator ? [equipment, myRequests, assistant] : [workbench, equipment, assistant, records];
  const secondaryLinks = isOperator ? [records, knowledge] : [knowledge, ...(user.role === "ADMIN" ? [users] : []), simulator];
  const homePath = user.role === "ENGINEER" ? "/workspace" : "/monitoring";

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
    <div className={`app-frame${isWorkspaceTask ? " app-frame-task" : ""}`}>
      <a className="skip-link" href="#main-content">跳至主要內容</a>
      <aside className="sidebar" aria-label="主要導覽">
        <div className="brand"><div className="brand-mark" aria-hidden="true"><span /><span /><span /></div><div><strong>SmartLine</strong><small>OPERATIONS</small></div></div>
        <div className="environment-tag"><span className="pulse-dot" />模擬產線環境</div>
        <nav className="side-nav">
          <p className="nav-caption">{isOperator ? "現場" : "維修作業"}</p>
          {mainLinks.map((item) => <NavigationLink item={item} key={item.to} />)}
          <p className="nav-caption nav-caption-spaced">更多功能</p>
          {secondaryLinks.map((item) => <NavigationLink item={item} key={item.to} />)}
        </nav>
        <div className="sidebar-footer"><div className="connection-indicator"><span className="pulse-dot" />內部平台</div><span className="muted-xs">SmartLine-Ops</span></div>
      </aside>
      <div className="main-column">
        <header className="topbar"><button className="mobile-brand" onClick={() => navigate(homePath)} aria-label="回到主要頁面"><span className="brand-mark small"><span /><span /><span /></span><strong>SmartLine</strong></button><div className="topbar-context"><span className="context-dot" />{isWorkspaceTask ? "維修作業" : user.role === "ADMIN" ? "營運管理" : "產線作業"}</div><div className="user-menu"><div className="avatar" aria-hidden="true">{user.username.slice(0, 1).toUpperCase()}</div><div className="user-identity"><strong>{user.username}</strong><small>{roleLabel(user.role)}</small></div><button className="text-button password-toggle" aria-expanded={showPassword} aria-controls="password-settings" onClick={() => { setShowPassword((value) => !value); setPasswordError(""); setPasswordNotice(""); }}>更改密碼</button><button className="text-button logout-button" onClick={() => void onLogout()} aria-label="登出">登出</button></div></header>
        {passwordNotice && <div className="success-notice account-notice" role="status">{passwordNotice}</div>}
        {showPassword && <section className="password-settings" id="password-settings" aria-label="更改密碼"><form className="password-form" onSubmit={(event) => void changePassword(event)}><h2>更改密碼</h2><p>新密碼為 1–4 個字元，不限字母、數字或符號。</p>{passwordError && <div className="error-notice" role="alert">{passwordError}</div>}<label className="field-label">目前密碼<input type="password" autoComplete="current-password" required value={currentPassword} onChange={(event) => setCurrentPassword(event.target.value)} /></label><label className="field-label">新密碼<input type="password" autoComplete="new-password" required value={newPassword} onChange={(event) => setNewPassword(event.target.value)} /></label><div className="action-row"><button className="button button-primary" disabled={passwordBusy}>{passwordBusy ? "更新中…" : "儲存新密碼"}</button><button type="button" className="button button-secondary" disabled={passwordBusy} onClick={() => { setShowPassword(false); setCurrentPassword(""); setNewPassword(""); }}>取消</button></div></form></section>}
        <div className="simulation-notice"><span className="notice-symbol" aria-hidden="true">i</span><span>模擬產線環境 · 畫面數據及設備文件為作品集模擬內容，不連接實體機台。</span></div>
        <div className="route-content" id="main-content" tabIndex={-1}><Outlet /></div>
      </div>
      {showMore && <nav className="mobile-more-menu" id="mobile-more-menu" aria-label="更多功能">{secondaryLinks.map((item) => <NavigationLink item={item} key={item.to} mobile onNavigate={() => setShowMore(false)} />)}</nav>}
      <nav className={`mobile-nav${isOperator ? " mobile-nav-operator" : ""}`} aria-label="手機導覽">
        {mainLinks.map((item) => <NavigationLink item={item} key={item.to} mobile />)}
        <button type="button" className={`mobile-nav-item mobile-more-trigger${showMore ? " active" : ""}`} aria-expanded={showMore} aria-controls="mobile-more-menu" onClick={() => setShowMore((value) => !value)}><small>更多</small></button>
      </nav>
    </div>
  );
}

function NavigationLink({ item, mobile = false, onNavigate }: { item: NavigationItem; mobile?: boolean; onNavigate?: () => void }) {
  const location = useLocation();
  const [path, query] = item.to.split("?");
  const mine = new URLSearchParams(location.search).get("mine") === "1";
  const active = path === "/maintenance"
    ? (location.pathname === path || location.pathname.startsWith(path + "/")) && (query ? mine : !mine)
    : location.pathname === path || location.pathname.startsWith(path + "/") || (path === "/monitoring" && location.pathname.startsWith("/equipment/"));
  return <Link to={item.to} aria-current={active ? "page" : undefined} onClick={onNavigate} className={`${mobile ? "mobile-nav-item" : "nav-link"}${active ? " active" : ""}`}>
    {mobile ? <><Icon name={item.icon} size={19} /><small>{item.short}</small></> : <><span className="nav-icon"><Icon name={item.icon} /></span><span>{item.label}</span></>}
  </Link>;
}

function roleLabel(role: User["role"]) {
  return role === "ADMIN" ? "管理者" : role === "ENGINEER" ? "維修工程師" : "產線操作員";
}
