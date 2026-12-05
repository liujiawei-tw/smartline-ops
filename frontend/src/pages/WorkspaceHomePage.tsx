import { useCallback, useEffect, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { Incident, IncidentSummary, LinesResponse, MaintenanceRequestCandidate, User } from "../types";

const activeStatuses = new Set<Incident["status"]>(["OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED"]);
type WorkspaceProps = { user: User };

export function WorkspaceHomePage({ user }: WorkspaceProps) {
  const navigate = useNavigate();
  const [search, setSearch] = useSearchParams();
  const isAdmin = user.role === "ADMIN";
  const queue = search.get("queue") || "all";
  const setQueue = (value: string) => { const next = new URLSearchParams(search); if (value === "all") next.delete("queue"); else next.set("queue", value); setSearch(next); };
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [incidents, setIncidents] = useState<IncidentSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [equipmentError,setEquipmentError]=useState("");
  const [caseError,setCaseError]=useState("");
  const [busyCode, setBusyCode] = useState("");
  const [managementQuery,setManagementQuery] = useState("");
  const [pendingReports, setPendingReports] = useState<import("../types").PendingEquipmentReport[]>([]);
  const [requestCandidates, setRequestCandidates] = useState<MaintenanceRequestCandidate[]>([]);
  const requestIds = useRef(new Map<string, string>());
  const requestIdFor = (key: string) => {
    const existing = requestIds.current.get(key);
    if (existing) return existing;
    const next = crypto.randomUUID();
    requestIds.current.set(key, next);
    return next;
  };
  const loadingScopes = useRef(new Map<string, Promise<void>>());
  const load = useCallback(async (scope: "all"|"equipment"|"cases" = "all") => {
    const jobs: Promise<void>[] = [];
    const run = (key:string, task:()=>Promise<void>) => {
      const existing = loadingScopes.current.get(key);
      if (existing) { jobs.push(existing); return; }
      const pending = task().finally(() => loadingScopes.current.delete(key));
      loadingScopes.current.set(key, pending);
      jobs.push(pending);
    };
    if (scope !== "cases") run("equipment",async()=>{try{setLines(await api.lines());setEquipmentError("");}catch(cause){setEquipmentError(errorText(cause));}});
    if (scope !== "equipment") run("cases",async()=>{
      try {const [items,reports]=await Promise.all([api.activeIncidents(),api.pendingReports()]);setIncidents(items);setPendingReports(reports);setCaseError("");}catch(cause){setCaseError(errorText(cause));}
    });
    const results=await Promise.allSettled(jobs);
    const failure=results.find(item=>item.status==="rejected");
    if(failure?.status==="rejected")setError(errorText(failure.reason));

    if (scope === "all") setLoading(false);
  }, []);
  useEffect(() => {
    void load();
    let timer: number | undefined;
    let casesDirty=false, equipmentDirty=false, live=false, lastReconcile=Date.now();
    const close = openMonitoringStream(event => {
      if(event.type==="snapshot"||event.type==="maintenance.changed") casesDirty=true;
      if(event.type!=="maintenance.changed") equipmentDirty=true;
      if(timer===undefined)timer=window.setTimeout(()=>{
        timer=undefined;
        if(document.visibilityState!=="visible")return;
        const scope=casesDirty&&equipmentDirty?"all":casesDirty?"cases":"equipment";
        casesDirty=false;equipmentDirty=false;void load(scope);
      },500);
    },connected=>{live=connected;});
    const poll=window.setInterval(()=>{if(document.visibilityState==="visible"&&(!live||Date.now()-lastReconcile>15000)){lastReconcile=Date.now();void load();}},5000);
    const focus=()=>{if(document.visibilityState==="visible")void load();};
    document.addEventListener("visibilitychange",focus);
    return()=>{close();window.clearTimeout(timer);window.clearInterval(poll);document.removeEventListener("visibilitychange",focus);};
  },[load]);

  const equipment = lines?.lines.flatMap((line) => line.equipment) ?? [];
  const active = incidents.filter((item) => activeStatuses.has(item.status));
  const waiting = active.filter((item) => item.status === "OPEN").sort((a, b) =>
    severityRank(equipment.find(item => item.code === a.equipmentCode)?.alarmLevel || "") -
    severityRank(equipment.find(item => item.code === b.equipmentCode)?.alarmLevel || "") || a.openedAt.localeCompare(b.openedAt));
  const processing = active.filter((item) => item.status === "DIAGNOSING" || item.status === "IN_REPAIR");
  const mine = processing.filter(item => item.assignedUserName === user.username);
  const other = processing.filter(item => item.assignedUserName !== user.username);
  const urgent = waiting.filter(item => !equipmentError && equipment.some(eq => eq.code === item.equipmentCode && !eq.stale && eq.alarmLevel === "FAULT"));
  const ordinary = waiting.filter(item => !urgent.some(value => value.id === item.id));
  const awaitingDelivery = active.filter((item) => item.status === "RESOLVED");
  const myDelivery = awaitingDelivery.filter(item => item.assignedUserName === user.username);
  const otherDelivery = awaitingDelivery.filter(item => item.assignedUserName !== user.username);
  const knownEquipmentCases = new Map<string, IncidentSummary[]>();
  active.forEach((item) => knownEquipmentCases.set(item.equipmentCode, [...(knownEquipmentCases.get(item.equipmentCode) ?? []), item]));
  const unreported = (equipmentError || caseError ? [] : equipment).filter((item) => (item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE") && !knownEquipmentCases.has(item.code))
    .sort((a, b) => severityRank(a.alarmLevel) - severityRank(b.alarmLevel) || a.code.localeCompare(b.code));
  const openIncident = (incident: IncidentSummary) => incident.status === "RESOLVED"
    ? navigate(`/workspace/${incident.id}?panel=complete`)
    : navigate(`/workspace/${incident.id}`);
  const acceptExisting = async (incident: IncidentSummary) => {
    if (busyCode) return;
    setBusyCode(incident.id); setError("");
    try {
      const current = await api.workflow(incident.id);
      if (current.incident.status !== "OPEN" || current.newActiveAlarms.length > 0) {
        navigate(`/workspace/${incident.id}`);
        return;
      }
      const requestKey = `accept:${incident.id}:${current.incident.version}`;
      const workflow = await api.acceptIncident(incident.id, { version: current.incident.version, clientRequestId: requestIdFor(requestKey) });
      requestIds.current.delete(requestKey);
      navigate(`/workspace/${workflow.incident.id}`);
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === "ALARM_ASSOCIATION_REQUIRED") {
        navigate(`/workspace/${incident.id}`);
      } else setError(errorText(cause));
    }
    finally { setBusyCode(""); }
  };
  const acceptEquipment = async (code: string) => {
    if (busyCode) return;
    const candidates = knownEquipmentCases.get(code) ?? [];
    if (candidates.length === 1) { await acceptExisting(candidates[0]); return; }
    if (candidates.length > 1) {
      setRequestCandidates(candidates.map((item) => ({ id: item.id, incidentNo: item.incidentNo, status: item.status, version: item.version, equipmentCode: item.equipmentCode })));
      setError("此設備有多筆未結案事件，請選擇要處理的事件。");
      return;
    }
    setBusyCode(code); setError("");
    try {
      const requestKey = `accept-equipment:${code}`;
      const workflow = await api.acceptMaintenanceRequest({ equipmentCode: code, clientRequestId: requestIdFor(requestKey) });
      requestIds.current.delete(requestKey);
      navigate(`/workspace/${workflow.incident.id}`);
      setRequestCandidates([]);
    } catch (cause) {
      if (cause instanceof ApiError && cause.candidateIncidents?.length) {
        setRequestCandidates(cause.candidateIncidents);
        setError("此設備有多筆未結案事件，請選擇要處理的事件。");
      } else if (cause instanceof ApiError && cause.code === "ALARM_ASSOCIATION_REQUIRED" && cause.candidateIncidents?.length === 1) {
        navigate(`/workspace/${cause.candidateIncidents[0].id}`);
      } else setError(errorText(cause));
    }
    finally { setBusyCode(""); }
  };
  const taskCard = (incident: IncidentSummary) => {
    const equipmentName = equipment.find((item) => item.code === incident.equipmentCode)?.name || incident.equipmentCode;
    const label = incident.status === "OPEN" ? "接手處理" : incident.status === "RESOLVED" ? "完成交付" : "繼續維修";
    const click = incident.status === "OPEN" ? () => void acceptExisting(incident) : () => openIncident(incident);
    return <article className="engineer-task-row fluid-job" key={incident.id}><div><div className="task-card-meta"><span className="equipment-overline">{incident.equipmentCode}</span><span className={`status-tag status-${incident.status.toLowerCase()}`}>{statusLabel(incident.status)}</span></div><strong>{equipmentName}</strong><small className="task-alarm-summary">{incident.alarmPreview.map(alarm => alarm.code + " · " + alarm.title).join("／") || "現場回報"}</small><small>{incident.assignedUserName || "尚未指派"} · {timeLabel(incident.openedAt)}</small><small className="task-reference">{incident.incidentNo}{incident.latestActivity ? ` · 更新 ${timeLabel(incident.latestActivity.occurredAt)}` : ""}</small></div><button className="button button-primary" disabled={Boolean(busyCode)} onClick={click}>{busyCode === incident.id ? "正在接手…" : label}</button></article>;
  };

  const managementUnfiltered = queue === "pending" ? waiting : queue === "processing" ? processing : queue === "delivery" ? awaitingDelivery : [...urgent, ...mine, ...awaitingDelivery, ...ordinary, ...other];
  const managementRows = managementUnfiltered.filter(item=>[item.equipmentCode,item.equipmentName||"",item.incidentNo,item.assignedUserName||""].some(value=>value.toLowerCase().includes(managementQuery.trim().toLowerCase())));
  if (loading) return <main className="page"><LoadingState label="正在載入現場任務…" /></main>;
  return <main className={`page workspace-home${isAdmin ? " management-workspace" : ""}`}>
    <header className="workspace-heading"><div><h1>{isAdmin ? "維修管理" : "我的工作"}</h1><p>{isAdmin ? "追蹤全廠案件、負責人與待交付項目" : "從需要立即處理的設備開始，或繼續你的工作。"}</p></div><Link className="button button-secondary" to="/monitoring">查看全部設備</Link></header>
    {(error||equipmentError||caseError) && <ErrorNotice message={error||equipmentError||caseError} onRetry={() => {setError("");void load();}} />}
    {requestCandidates.length > 0 && <ul className="workspace-incident-candidates" aria-label="選擇維修事件">{requestCandidates.map((candidate) => <li key={candidate.id}><span><strong>{candidate.incidentNo}</strong> · {statusLabel(candidate.status)} · {candidate.equipmentCode}</span><button type="button" className="button button-secondary" onClick={() => navigate(`/workspace/${candidate.id}`)}>查看並處理</button></li>)}</ul>}
    <section className="workspace-summary" aria-label="維修任務摘要"><div><span>{isAdmin ? "待接手" : "緊急待處理"}</span><strong>{caseError || (!isAdmin&&equipmentError) ? "—" : isAdmin ? waiting.length : urgent.length}</strong></div><div><span>{isAdmin ? "處理中" : "我的維修"}</span><strong>{caseError ? "—" : isAdmin ? processing.length : mine.length}</strong></div><div><span>待交付</span><strong>{caseError ? "—" : awaitingDelivery.length}</strong></div></section>
    {pendingReports.length > 0 && <section className="workspace-section queue-review"><h2>待核對現場回報</h2><div className="engineer-task-list">{pendingReports.map(item => <article className="engineer-task-row" key={item.id}><div><strong>{item.equipmentCode} · {item.actorName}</strong><small>{timeLabel(item.reportedAt)}</small><p>{item.description || "設備異常回報"}</p></div><div>{item.candidates.map(candidate => <button key={candidate.id} type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={async () => {setBusyCode(item.id); try { await api.resolvePendingReport(item.id,{incidentId:candidate.id,version:candidate.version}); await load(); } catch(cause){setError(errorText(cause));} finally{setBusyCode("");}}}>納入 {candidate.incidentNo} · {statusLabel(candidate.status)}</button>)}{!item.candidates.length && <button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={async()=>{setBusyCode(item.id);try{await api.resolvePendingReport(item.id,{createNew:true});await load();}catch(cause){setError(errorText(cause));}finally{setBusyCode("");}}}>建立新事件並納入回報</button>}</div></article>)}</div></section>}
    {isAdmin ? <section className="workspace-section management-case-directory"><div className="workspace-section-title"><h2>維修案件</h2><Link className="text-link" to="/maintenance">歷史紀錄</Link></div><label className="fluid-management-search">搜尋案件<input type="search" value={managementQuery} onChange={event=>setManagementQuery(event.target.value)} placeholder="設備、案件、負責人"/></label><div className="case-filter-bar" role="group" aria-label="案件狀態">{[{id:"all",label:"全部未結案"},{id:"pending",label:"待接手"},{id:"processing",label:"處理中"},{id:"delivery",label:"待交付"}].map(item => <button key={item.id} type="button" className={`button button-secondary${queue === item.id ? " is-selected" : ""}`} aria-pressed={queue === item.id} onClick={() => setQueue(item.id)}>{item.label}</button>)}</div>{managementRows.length ? <div className="case-directory-table"><table className="records-table"><thead><tr><th>設備／案件</th><th>狀態</th><th>負責人</th><th>更新時間</th><th>操作</th></tr></thead><tbody>{managementRows.map(item => <tr key={item.id}><td><strong>{equipment.find(eq => eq.code === item.equipmentCode)?.name || item.equipmentCode}</strong><small>{item.equipmentCode} · {item.incidentNo}</small></td><td><span className={`status-tag status-${item.status.toLowerCase()}`}>{statusLabel(item.status)}</span></td><td>{item.assignedUserName || "尚未指派"}</td><td>{timeLabel(item.updatedAt)}</td><td><Link className="button button-secondary" to={`/workspace/${item.id}${item.status === "RESOLVED" ? "?panel=complete" : ""}`}>查看案件</Link></td></tr>)}</tbody></table><div className="management-mobile-cases">{managementRows.map(item => <article className="record-card" key={item.id}><div className="record-card-top"><strong>{equipment.find(eq => eq.code === item.equipmentCode)?.name || item.equipmentCode}</strong><span className={`status-tag status-${item.status.toLowerCase()}`}>{statusLabel(item.status)}</span></div><p>{item.equipmentCode} · {item.incidentNo}</p><p>負責人：{item.assignedUserName || "尚未指派"} · {timeLabel(item.updatedAt)}</p><Link className="button button-secondary" to={`/workspace/${item.id}${item.status === "RESOLVED" ? "?panel=complete" : ""}`}>查看案件</Link></article>)}</div></div> : <EmptyState title={caseError ? "案件資料暫時無法取得" : "目前沒有符合條件的案件"} />}</section> : <div className="task-queue-grid">
    <section className="workspace-section queue-urgent fluid-urgent"><div className="workspace-section-title"><h2>需要立即處理</h2><span>{caseError||equipmentError?"—":urgent.length} 件</span></div>{urgent.length ? <div className="engineer-task-list">{urgent.map(taskCard)}</div> : <p className="queue-empty">{caseError||equipmentError?"目前無法判定緊急案件":"目前沒有已知緊急案件"}</p>}</section>
    <section className="workspace-section queue-mine"><div className="workspace-section-title"><h2>繼續我的維修</h2><span>{caseError?"—":mine.length} 件</span></div>{mine.length ? <div className="engineer-task-list">{mine.map(taskCard)}</div> : <p className="queue-empty">{caseError?"案件資料暫時不可用":"目前沒有自己的維修案件"}</p>}</section>
    <section className="workspace-section queue-delivery"><div className="workspace-section-title"><h2>我的待交付</h2><span>{caseError?"—":myDelivery.length} 件</span></div>{myDelivery.length ? <div className="engineer-task-list">{myDelivery.map(taskCard)}</div> : <p className="queue-empty">{caseError?"案件資料暫時不可用":"目前沒有待交付事件"}</p>}</section>
    {otherDelivery.length > 0 && <details className="workspace-section"><summary>其他待交付案件（{otherDelivery.length}）</summary><div className="engineer-task-list">{otherDelivery.map(taskCard)}</div></details>}
    <details className="workspace-section fluid-other-work"><summary>其他待接手（{ordinary.length}）</summary>{ordinary.length ? <div className="engineer-task-list">{ordinary.map(taskCard)}</div> : <p className="queue-empty">{caseError?"案件資料暫不可用":"目前沒有其他待接手案件"}</p>}</details>
    {other.length > 0 && <details className="workspace-section"><summary>其他工程師／未指派的處理中案件（{other.length}）</summary><div className="engineer-task-list">{other.map(taskCard)}</div></details>}
    </div>}
    <section className="workspace-section queue-unreported"><div className="workspace-section-title"><h2>尚未報修的設備異常</h2><span>{equipmentError||caseError?"—":unreported.length} 台</span></div>{unreported.length ? <div className="pending-equipment-list">{unreported.map((item) => <article className="pending-equipment-row" key={item.code}><div className="pending-copy"><div className="equipment-overline">{item.lineCode} · {item.code}</div><strong>{item.name}</strong><div className="equipment-tags"><StatePill state={item.operatingState} stale={item.stale} /><AlarmPill level={item.alarmLevel} stale={item.stale} /><span>{item.activeAlarmCount} 組作用中警報</span></div></div><div className="pending-actions"><button className="button button-primary" disabled={Boolean(busyCode)} onClick={() => void acceptEquipment(item.code)}>{busyCode === item.code ? "正在接手…" : "接手處理"}</button></div></article>)}</div> : <EmptyState title={equipmentError||caseError?"設備或案件資料暫不可用":"目前沒有新的設備異常"} detail="狀態逾時或新的作用中警報會出現在這裡。" />}</section>
  </main>;
}


function severityRank(value: string) { return value === "FAULT" ? 0 : value === "WARNING" ? 1 : 2; }
function statusLabel(status: Incident["status"]) { return ({ OPEN: "待接手", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[status]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法完成操作，請重試。"; }
