import { lazy, Suspense, useEffect, useState } from "react";
import { Link, Navigate, Outlet, Route, Routes, useLocation, useParams } from "react-router";
import { api, ApiError, AUTH_EXPIRED_EVENT } from "./api";
import { Shell } from "./components/Shell";
import { LoadingState } from "./components/LoadingState";
import type { User } from "./types";
import { homeForRole } from "./lib/navigation";

const AssistantPage = lazy(() => import("./pages/AssistantPage").then((page) => ({ default: page.AssistantPage })));
const EquipmentPage = lazy(() => import("./pages/EquipmentPage").then((page) => ({ default: page.EquipmentPage })));
const KnowledgePage = lazy(() => import("./pages/KnowledgePage").then((page) => ({ default: page.KnowledgePage })));
const LoginPage = lazy(() => import("./pages/LoginPage").then((page) => ({ default: page.LoginPage })));
const MaintenancePage = lazy(() => import("./pages/MaintenancePage").then((page) => ({ default: page.MaintenancePage })));
const MaintenanceDetailPage = lazy(() => import("./pages/MaintenanceDetailPage").then((page) => ({ default: page.MaintenanceDetailPage })));
const MonitoringPage = lazy(() => import("./pages/MonitoringPage").then((page) => ({ default: page.MonitoringPage })));
const SimulatorPage = lazy(() => import("./pages/SimulatorPage").then((page) => ({ default: page.SimulatorPage })));
const UsersPage = lazy(() => import("./pages/UsersPage").then((page) => ({ default: page.UsersPage })));
const WorkspacePage = lazy(() => import("./pages/WorkspacePage").then((page) => ({ default: page.WorkspacePage })));
const WorkspaceHomePage = lazy(() => import("./pages/WorkspaceHomePage").then((page) => ({ default: page.WorkspaceHomePage })));

export function useCurrentUser() {
  const [user, setUser] = useState<User | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const refresh = async () => {
    try {
      setUser(await api.auth.me());
      setError("");
    } catch (cause) {
      setUser(null);
      if (!(cause instanceof ApiError && cause.status === 401)) setError(cause instanceof Error ? cause.message : "無法確認登入狀態");
    } finally {
      setLoading(false);
    }
  };
  useEffect(() => { void refresh(); }, []);
  useEffect(() => {
    const expired = () => { setUser(null); setError("登入已失效，請重新登入。若帳號權限或密碼已變更，請使用最新設定。"); };
    window.addEventListener(AUTH_EXPIRED_EVENT, expired);
    return () => window.removeEventListener(AUTH_EXPIRED_EVENT, expired);
  }, []);
  return { user, setUser, loading, error, refresh };
}

export default function App() {
  const location = useLocation();
  const auth = useCurrentUser();
  const from = (location.state as { from?: { pathname?: string; search?: string; hash?: string } } | null)?.from;
  const resume = from?.pathname && from.pathname.startsWith("/") && !from.pathname.startsWith("//") && from.pathname !== "/login"
    ? from.pathname + (from.search || "") + (from.hash || "") : defaultRoute(auth.user);
  if (auth.loading) return <main className="startup-state"><div className="spinner" /><span>正在確認登入狀態…</span></main>;

  return (
    <Suspense fallback={<main className="page"><LoadingState /></main>}>
    <Routes>
      <Route path="/login" element={auth.user ? <Navigate to={resume} replace /> : <LoginPage onLogin={auth.setUser} error={auth.error} />} />
      <Route element={auth.user ? <Shell user={auth.user} onLogout={async () => { try { await api.auth.logout(); } catch(cause) { if (!(cause instanceof ApiError && cause.status === 401)) throw cause; } auth.setUser(null); }} /> : <Navigate to="/login" replace state={{ from: location }} />}>
        <Route index element={<Navigate to={defaultRoute(auth.user)} replace />} />
        <Route path="/workspace" element={isEngineer(auth.user) ? <WorkspaceHomePage user={auth.user!} /> : <Navigate to={auth.user?.role === "OPERATOR" ? "/maintenance?mine=1" : "/monitoring"} replace />} />
        <Route path="/workspace/:incidentId" element={isEngineer(auth.user) ? <WorkspacePage user={auth.user!} /> : <OperatorIncidentRedirect />} />
        <Route path="/workspace/:incidentId/report" element={isEngineer(auth.user) ? <ReportRedirect /> : <OperatorIncidentRedirect />} />
        <Route path="/overview" element={auth.user?.role === "ADMIN" ? <MonitoringPage user={auth.user} management /> : <Navigate to={defaultRoute(auth.user)} replace />} />
        <Route path="/monitoring" element={<MonitoringPage user={auth.user!} />} />
        <Route path="/equipment/:code" element={<EquipmentPage user={auth.user!} />} />
        <Route path="/assistant" element={<AssistantPage user={auth.user!} />} />
        <Route path="/maintenance" element={<MaintenancePage user={auth.user!} />} />
        <Route path="/maintenance/:incidentId" element={<MaintenanceDetailPage user={auth.user!} />} />
        <Route path="/knowledge" element={<KnowledgePage user={auth.user!} />} />
        <Route path="/simulator" element={auth.user?.role === "ADMIN" || auth.user?.role === "ENGINEER" ? <SimulatorPage /> : <ForbiddenPage />} />
        <Route path="/users" element={auth.user?.role === "ADMIN" ? <UsersPage user={auth.user} /> : <ForbiddenPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
    </Suspense>
  );
}

function defaultRoute(user: User | null) {
  if (!user) return "/login";
  return homeForRole(user.role);
}

function isEngineer(user: User | null): boolean { return user?.role === "ENGINEER" || user?.role === "ADMIN"; }

function OperatorIncidentRedirect() {
  const { incidentId = "" } = useParams();
  return <Navigate to={`/maintenance/${encodeURIComponent(incidentId)}`} replace />;
}

function ReportRedirect() {
  const { incidentId = "" } = useParams();
  const location=useLocation();
  const params=new URLSearchParams(location.search);
  params.set("panel","complete");
  return <Navigate to={`/workspace/${encodeURIComponent(incidentId)}?${params}`} replace />;
}

function ForbiddenPage() {
  return <main className="page"><div className="empty-state"><span className="empty-icon">!</span><h1>沒有此頁面的存取權限</h1><p>請返回你的工作空間。</p><Link className="button button-primary" to="/">返回首頁</Link></div></main>;
}

function NotFoundPage() {
  const location = useLocation();
  return <main className="page"><div className="empty-state"><h1>找不到這個頁面</h1><p>{location.pathname}</p><Link className="button button-primary" to="/">返回首頁</Link></div></main>;
}

export function PageOutlet() { return <Outlet />; }
