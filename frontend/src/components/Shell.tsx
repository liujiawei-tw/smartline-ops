import { Link, Outlet, useLocation, useNavigate } from "react-router";
import { useEffect, useState, type FormEvent } from "react";
import { api } from "../api";
import { Icon } from "./Icon";
import type { User } from "../types";

import { roleNavigation, type NavigationItem } from "../lib/navigation";
import { roleLabel } from "../lib/presentation";

export function Shell({ user, onLogout }: { user: User; onLogout: () => Promise<void> }) {
  const navigate = useNavigate();
  const location = useLocation();
  const isWorkspaceTask = /^\/workspace\/[^/]+$/.test(location.pathname);
  const [showMore, setShowMore] = useState(false);
  const [logoutBusy,setLogoutBusy]=useState(false);
  const [logoutError,setLogoutError]=useState("");
  const logout=async()=>{if(logoutBusy)return;setLogoutBusy(true);setLogoutError("");try{await onLogout();}catch{setLogoutError("未能確認伺服器已登出，請保持此頁並重試。");}finally{setLogoutBusy(false);}};
  const [showPassword, setShowPassword] = useState(false);
  const [currentPassword, setCurrentPassword] = useState("");
  const [newPassword, setNewPassword] = useState("");
  const [passwordBusy, setPasswordBusy] = useState(false);
  const [passwordError, setPasswordError] = useState("");
  const [passwordNotice, setPasswordNotice] = useState("");
  const isOperator = user.role === "OPERATOR";
  const navigation = roleNavigation[user.role];
  const homePath = navigation.home;
  useEffect(() => { setShowMore(false); }, [location.pathname, location.search]);
  useEffect(() => {
    if (!showMore) return;
    const close = (event: KeyboardEvent) => { if (event.key === "Escape") setShowMore(false); };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [showMore]);

  const changePassword = async (event: FormEvent) => {
    event.preventDefault(); if(passwordBusy)return;setPasswordError(""); setPasswordNotice("");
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
    <div className={`app-frame role-${user.role.toLowerCase()}${isWorkspaceTask ? " app-frame-task" : ""}`}>
      <a className="skip-link" href="#main-content">跳至主要內容</a>
      {!isWorkspaceTask && <aside className="sidebar" aria-label="主要導覽">
        <Link className="brand" to={homePath} aria-label="SmartLine 首頁"><span className="fluid-brand-symbol" aria-hidden="true"><svg viewBox="0 0 48 48"><path d="M4 25h10l7-13 8 24 7-13h8" fill="none" stroke="currentColor" strokeWidth="3.4" strokeLinecap="round" strokeLinejoin="round"/></svg></span><div><strong>SmartLine</strong><small>FLUID WORKSPACE</small></div></Link>
        <div className="environment-tag"><span className="pulse-dot" />模擬產線環境</div>
        <nav className="side-nav">
          <p className="nav-caption">{navigation.context}</p>
          {navigation.main.map((item) => <NavigationLink item={item} key={item.to} />)}
          <p className="nav-caption nav-caption-spaced">更多功能</p>
          {navigation.secondary.map((item) => <NavigationLink item={item} key={item.to} />)}
        </nav>
        <div className="sidebar-footer"><div className="connection-indicator"><span className="pulse-dot" />內部平台</div><span className="muted-xs">SmartLine-Ops</span></div>
      </aside>}
      <div className="main-column">
        <header className="topbar"><button className="mobile-brand" onClick={() => navigate(homePath)} aria-label="回到主要頁面"><span className="fluid-brand-symbol small" aria-hidden="true"><svg viewBox="0 0 48 48"><path d="M4 25h10l7-13 8 24 7-13h8" fill="none" stroke="currentColor" strokeWidth="3.4" strokeLinecap="round" strokeLinejoin="round"/></svg></span><strong>SmartLine</strong></button><div className="topbar-context">{isWorkspaceTask ? <Link className="fluid-task-back" to="/workspace">← {user.role === "ADMIN" ? "維修管理" : "我的工作"}</Link> : navigation.context}</div><div className="user-menu"><div className="avatar" aria-hidden="true">{user.username.slice(0, 1).toUpperCase()}</div><div className="user-identity"><strong>{user.username}</strong><small>{roleLabel(user.role)}</small></div><button className="text-button password-toggle" aria-expanded={showPassword} aria-controls="password-settings" onClick={() => { setShowPassword((value) => !value); setCurrentPassword("");setNewPassword("");setPasswordError(""); setPasswordNotice(""); }}>更改密碼</button><button className="text-button logout-button" onClick={() => void logout()} disabled={logoutBusy} aria-label="登出">{logoutBusy?"登出中…":"登出"}</button></div></header>
        {logoutError && <div className="error-notice account-notice" role="alert">{logoutError}<button type="button" className="button button-secondary" disabled={logoutBusy} onClick={()=>void logout()}>重試登出</button></div>}
        {passwordNotice && <div className="success-notice account-notice" role="status">{passwordNotice}</div>}
        {showPassword && <section className="password-settings" id="password-settings" aria-label="更改密碼"><form className="password-form" onSubmit={(event) => void changePassword(event)}><h2>更改密碼</h2><p>新密碼為 1–4 個字元，不限字母、數字或符號。</p>{passwordError && <div className="error-notice" role="alert">{passwordError}</div>}<label className="field-label">目前密碼<input type="password" autoComplete="current-password" required value={currentPassword} onChange={(event) => setCurrentPassword(event.target.value)} /></label><label className="field-label">新密碼<input type="password" autoComplete="new-password" required value={newPassword} onChange={(event) => setNewPassword(event.target.value)} /></label><div className="action-row"><button className="button button-primary" disabled={passwordBusy}>{passwordBusy ? "更新中…" : "儲存新密碼"}</button><button type="button" className="button button-secondary" disabled={passwordBusy} onClick={() => { setShowPassword(false); setCurrentPassword(""); setNewPassword(""); }}>取消</button></div></form></section>}
        <div className="simulation-notice"><span className="notice-symbol" aria-hidden="true">i</span><span>模擬產線環境 · 畫面數據及設備文件為作品集模擬內容，不連接實體機台。</span></div>
        <div className="route-content" id="main-content" tabIndex={-1}><Outlet /></div>
      </div>
      {showMore && !isWorkspaceTask && <nav className="mobile-more-menu" id="mobile-more-menu" aria-label="更多功能">{navigation.more.map((item) => <NavigationLink item={item} key={item.to} mobile onNavigate={() => setShowMore(false)} />)}</nav>}
      {!isWorkspaceTask && <nav className={`mobile-nav${isOperator ? " mobile-nav-operator" : ""}`} aria-label="手機導覽">
        {navigation.mobile.map((item) => <NavigationLink item={item} key={item.to} mobile />)}
        <button type="button" className={`mobile-nav-item mobile-more-trigger${showMore ? " active" : ""}`} aria-expanded={showMore} aria-controls="mobile-more-menu" onClick={() => setShowMore((value) => !value)}><span className="more-nav-symbol" aria-hidden="true">···</span><small>更多</small></button>
      </nav>}
    </div>
  );
}

function NavigationLink({ item, mobile = false, onNavigate }: { item: NavigationItem; mobile?: boolean; onNavigate?: () => void }) {
  const location = useLocation();
  const [path, query] = item.to.split("?");
  const mine = new URLSearchParams(location.search).get("mine") === "1" || (location.pathname.startsWith("/maintenance/") && typeof location.state?.from === "string" && location.state.from.includes("mine=1"));
  const active = path === "/maintenance"
    ? (location.pathname === path || location.pathname.startsWith(path + "/")) && (query ? mine : !mine)
    : location.pathname === path || location.pathname.startsWith(path + "/") || (path === "/monitoring" && location.pathname.startsWith("/equipment/"));
  return <Link to={item.to} aria-label={item.label} title={item.label} aria-current={active ? "page" : undefined} onClick={onNavigate} className={`${mobile ? "mobile-nav-item" : "nav-link"}${active ? " active" : ""}`}>
    {mobile ? <><Icon name={item.icon} size={19} /><small>{item.short}</small></> : <><span className="nav-icon"><Icon name={item.icon} /></span><span>{item.label}</span></>}
  </Link>;
}

