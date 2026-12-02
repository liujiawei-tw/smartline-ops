import { NavLink, Outlet, useNavigate } from "react-router";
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
  return (
    <div className="app-frame">
      <a className="skip-link" href="#main-content">跳至主要內容</a>
      <aside className="sidebar" aria-label="主要導覽">
        <div className="brand"><div className="brand-mark" aria-hidden="true"><span /><span /><span /></div><div><strong>SmartLine</strong><small>OPERATIONS</small></div></div>
        <div className="environment-tag"><span className="pulse-dot" />模擬產線環境</div>
        <nav className="side-nav">
          <p className="nav-caption">工作台</p>
          {links.map((item) => <NavLink key={item.to} to={item.to} className={({ isActive }) => `nav-link${isActive ? " active" : ""}`}><span className="nav-icon"><Icon name={item.icon} /></span><span>{item.label}</span></NavLink>)}
          {user.role === "ADMIN" && <><p className="nav-caption nav-caption-spaced">管理</p><NavLink to="/simulator" className={({ isActive }) => `nav-link${isActive ? " active" : ""}`}><span className="nav-icon"><Icon name="simulator" /></span><span>模擬控制</span></NavLink></>}
        </nav>
        <div className="sidebar-footer"><div className="connection-indicator"><span className="pulse-dot" />內部平台</div><span className="muted-xs">SmartLine-Ops · MVP 5.0</span></div>
      </aside>
      <div className="main-column">
        <header className="topbar"><button className="mobile-brand" onClick={() => navigate("/monitoring")} aria-label="回到產線監控"><span className="brand-mark small"><span /><span /><span /></span><strong>SmartLine</strong></button><div className="topbar-context"><span className="context-dot" />產線監控系統</div><div className="user-menu"><div className="avatar" aria-hidden="true">{user.username.slice(0, 1).toUpperCase()}</div><div className="user-identity"><strong>{user.username}</strong><small>{roleLabel(user.role)}</small></div><button className="text-button logout-button" onClick={() => void onLogout()} aria-label="登出">登出</button></div></header>
        <div className="simulation-notice"><span className="notice-symbol" aria-hidden="true">i</span><span>模擬產線環境 · 畫面數據及設備文件為作品集模擬內容，不連接實體機台。</span></div>
        <div className="route-content" id="main-content" tabIndex={-1}><Outlet /></div>
      </div>
      <nav className={`mobile-nav${user.role === "ADMIN" ? " admin-nav" : ""}`} aria-label="手機導覽">{links.map((item) => <NavLink key={item.to} to={item.to} className={({ isActive }) => `mobile-nav-item${isActive ? " active" : ""}`}><Icon name={item.icon} size={19} /><small>{item.short}</small></NavLink>)}{user.role === "ADMIN" && <NavLink to="/simulator" className={({ isActive }) => `mobile-nav-item${isActive ? " active" : ""}`}><Icon name="simulator" size={19} /><small>模擬</small></NavLink>}</nav>
    </div>
  );
}

function roleLabel(role: User["role"]) {
  return role === "ADMIN" ? "管理者" : role === "ENGINEER" ? "維修工程師" : "產線人員";
}
