import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { VoiceInput } from "../components/VoiceInput";
import { ActivityTimeline } from "../components/maintenance/ActivityTimeline";
import { timeLabel } from "../lib/presentation";
import type { Incident, IncidentSummary, IncidentActivity, LinesResponse, MaintenanceRecord, MaintenanceRequestCandidate, User, WorkflowAction, WorkflowSnapshot } from "../types";
import { addPending, clearPending, listPending, type PendingWorkspaceEvent } from "../lib/workspaceOutbox";
import { WorkspaceReportPage } from "./WorkspaceReportPage";
import { AssistantPage } from "./AssistantPage";
import "./workflow-workspace.css";

const activeStatuses = new Set<Incident["status"]>(["OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED"]);
type WorkspaceProps = { user: User };
type AlarmPreviewState = { previewId: string; expiresAt: string; alarms: Array<{ occurrenceId: string; code: string; title: string; severity: "WARNING" | "FAULT" }> };

export function WorkspaceHomePage({ user }: WorkspaceProps) {
  const navigate = useNavigate();
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [incidents, setIncidents] = useState<IncidentSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [busyCode, setBusyCode] = useState("");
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
  const loadingScopes = useRef(new Set<string>());
  const load = useCallback(async (scope: "all"|"equipment"|"cases" = "all") => {
    const jobs: Promise<void>[] = [];
    const run = (key:string, task:()=>Promise<void>) => {
      if (loadingScopes.current.has(key)) return;
      loadingScopes.current.add(key);
      jobs.push(task().finally(()=>loadingScopes.current.delete(key)));
    };
    if (scope !== "cases") run("equipment",async()=>setLines(await api.lines()));
    if (scope !== "equipment") run("cases",async()=>{
      const [items,reports]=await Promise.all([api.activeIncidents(),api.pendingReports()]);
      setIncidents(items);setPendingReports(reports);
    });
    const results=await Promise.allSettled(jobs);
    const failure=results.find(item=>item.status==="rejected");
    if(failure?.status==="rejected")setError(errorText(failure.reason));
    else if(scope==="all"||scope==="cases")setError("");
    setLoading(false);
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
    return()=>{close();window.clearTimeout(timer);window.clearInterval(poll);};
  },[load]);

  const equipment = lines?.lines.flatMap((line) => line.equipment) ?? [];
  const active = incidents.filter((item) => activeStatuses.has(item.status));
  const waiting = active.filter((item) => item.status === "OPEN").sort((a, b) =>
    severityRank(equipment.find(item => item.code === a.equipmentCode)?.alarmLevel || "") -
    severityRank(equipment.find(item => item.code === b.equipmentCode)?.alarmLevel || "") || a.openedAt.localeCompare(b.openedAt));
  const processing = active.filter((item) => item.status === "DIAGNOSING" || item.status === "IN_REPAIR");
  const mine = processing.filter(item => item.assignedUserName === user.username);
  const other = processing.filter(item => item.assignedUserName !== user.username);
  const urgent = waiting.filter(item => equipment.some(eq => eq.code === item.equipmentCode && !eq.stale && (eq.operatingState === "STOPPED" || eq.alarmLevel === "FAULT")));
  const ordinary = waiting.filter(item => !urgent.some(value => value.id === item.id));
  const awaitingDelivery = active.filter((item) => item.status === "RESOLVED");
  const knownEquipmentCases = new Map<string, IncidentSummary[]>();
  active.forEach((item) => knownEquipmentCases.set(item.equipmentCode, [...(knownEquipmentCases.get(item.equipmentCode) ?? []), item]));
  const unreported = (error ? [] : equipment).filter((item) => (item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE") && !knownEquipmentCases.has(item.code))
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
    return <article className="engineer-task-row" key={incident.id}><div><div className="task-card-meta"><span className="equipment-overline">{incident.equipmentCode}</span><span className={`status-tag status-${incident.status.toLowerCase()}`}>{statusLabel(incident.status)}</span></div><strong>{equipmentName}</strong><small className="task-alarm-summary">{incident.alarmPreview.map(alarm => alarm.code + " · " + alarm.title).join("／") || "現場回報"}</small><small>{incident.assignedUserName || "尚未指派"} · {timeLabel(incident.openedAt)}</small><small className="task-reference">{incident.incidentNo}{incident.latestActivity ? ` · 更新 ${timeLabel(incident.latestActivity.occurredAt)}` : ""}</small></div><button className="button button-primary" disabled={Boolean(busyCode)} onClick={click}>{busyCode === incident.id ? "正在接手…" : label}</button></article>;
  };

  if (loading) return <main className="page"><LoadingState label="正在載入現場任務…" /></main>;
  return <main className="page workspace-home">
    <header className="workspace-heading"><div><h1>現場工作台</h1><p>優先處理待接手事件、進行中維修與設備異常</p></div><Link className="button button-secondary" to="/monitoring">查看全部設備</Link></header>
    {error && <ErrorNotice message={error} onRetry={() => void load()} />}
    {requestCandidates.length > 0 && <ul className="workspace-incident-candidates" aria-label="選擇維修事件">{requestCandidates.map((candidate) => <li key={candidate.id}><span><strong>{candidate.incidentNo}</strong> · {statusLabel(candidate.status)} · {candidate.equipmentCode}</span><button type="button" className="button button-secondary" onClick={() => navigate(`/workspace/${candidate.id}`)}>查看並處理</button></li>)}</ul>}
    <section className="workspace-summary" aria-label="維修任務摘要"><div><span>需立即處理</span><strong>{urgent.length}</strong></div><div><span>我的維修</span><strong>{mine.length}</strong></div><div><span>待交付</span><strong>{awaitingDelivery.length}</strong></div></section>
    {pendingReports.length > 0 && <section className="workspace-section queue-review"><h2>待核對現場回報</h2><div className="engineer-task-list">{pendingReports.map(item => <article className="engineer-task-row" key={item.id}><div><strong>{item.equipmentCode} · {item.actorName}</strong><small>{timeLabel(item.reportedAt)}</small><p>{item.description || "設備異常回報"}</p></div><div>{item.candidates.map(candidate => <button key={candidate.id} type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={async () => {setBusyCode(item.id); try { await api.resolvePendingReport(item.id,{incidentId:candidate.id,version:candidate.version}); await load(); } catch(cause){setError(errorText(cause));} finally{setBusyCode("");}}}>納入 {candidate.incidentNo} · {statusLabel(candidate.status)}</button>)}{!item.candidates.length && <button type="button" className="button button-secondary" disabled={Boolean(busyCode)} onClick={async()=>{setBusyCode(item.id);try{await api.resolvePendingReport(item.id,{createNew:true});await load();}catch(cause){setError(errorText(cause));}finally{setBusyCode("");}}}>建立新事件並納入回報</button>}</div></article>)}</div></section>}
    <div className="task-queue-grid">
    <section className="workspace-section queue-urgent"><div className="workspace-section-title"><h2>需要立即處理</h2><span>{urgent.length} 件</span></div>{urgent.length ? <div className="engineer-task-list">{urgent.map(taskCard)}</div> : <EmptyState title="目前沒有已知緊急待接手案件" />}</section>
    <section className="workspace-section queue-mine"><div className="workspace-section-title"><h2>我的維修</h2><span>{mine.length} 件</span></div>{mine.length ? <div className="engineer-task-list">{mine.map(taskCard)}</div> : <EmptyState title="目前沒有自己接手的維修" />}</section>
    <section className="workspace-section queue-delivery"><div className="workspace-section-title"><h2>待交付</h2><span>{awaitingDelivery.length} 件</span></div>{awaitingDelivery.length ? <div className="engineer-task-list">{awaitingDelivery.map(taskCard)}</div> : <EmptyState title="目前沒有待交付事件" />}</section>
    <section className="workspace-section"><div className="workspace-section-title"><h2>其他待接手</h2><Link to="/maintenance?status=ACTIVE">查看維修紀錄</Link></div>{ordinary.length ? <div className="engineer-task-list">{ordinary.map(taskCard)}</div> : <EmptyState title="目前沒有其他待接手案件" />}</section>
    {other.length > 0 && <details className="workspace-section"><summary>其他工程師／未指派的處理中案件（{other.length}）</summary><div className="engineer-task-list">{other.map(taskCard)}</div></details>}
    <section className="workspace-section queue-unreported"><div className="workspace-section-title"><h2>尚未報修的設備異常</h2><span>{unreported.length} 台</span></div>{unreported.length ? <div className="pending-equipment-list">{unreported.map((item) => <article className="pending-equipment-row" key={item.code}><div className="pending-copy"><div className="equipment-overline">{item.lineCode} · {item.code}</div><strong>{item.name}</strong><div className="equipment-tags"><StatePill state={item.operatingState} stale={item.stale} /><AlarmPill level={item.alarmLevel} /><span>{item.activeAlarmCount} 組作用中警報</span></div></div><div className="pending-actions"><button className="button button-primary" disabled={Boolean(busyCode)} onClick={() => void acceptEquipment(item.code)}>{busyCode === item.code ? "正在接手…" : "接手處理"}</button></div></article>)}</div> : <EmptyState title="目前沒有新的設備異常" detail="狀態逾時或新的作用中警報會出現在這裡。" />}</section>
    </div>
  </main>;
}

export function WorkspacePage({ user }: WorkspaceProps) {
  const { incidentId = "" } = useParams();
  const [search, setSearch] = useSearchParams();
  const [workflow, setWorkflow] = useState<WorkflowSnapshot | null>(null);
  const [workflowUnavailable, setWorkflowUnavailable] = useState(false);
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [pendingEvents, setPendingEvents] = useState<PendingWorkspaceEvent[]>([]);
  const [connected, setConnected] = useState(false);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [note, setNote] = useState("");
  const [noteOpen, setNoteOpen] = useState(false);
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [assistantMounted, setAssistantMounted] = useState(false);
  const assistantPanelRef = useRef<HTMLElement>(null);
  const [clearOpen, setClearOpen] = useState(false);
  const [selectedAlarmIds, setSelectedAlarmIds] = useState<string[]>([]);
  const [splitSelection, setSplitSelection] = useState<string[]>([]);
  const [splitTargets, setSplitTargets] = useState<IncidentSummary[]>([]);
  const [splitTarget, setSplitTarget] = useState("");
  const [splitOpen, setSplitOpen] = useState(false);
  const [splitResult, setSplitResult] = useState<{id:string;no:string}|null>(null);
  const [alarmPreview, setAlarmPreview] = useState<AlarmPreviewState | null>(null);
  const [offline, setOffline] = useState(!navigator.onLine);
  const canWrite = user.role === "ENGINEER" || user.role === "ADMIN";
  const loadSequence = useRef(0);
  const refreshTimer = useRef<number | undefined>(undefined);
  const noteInput = useRef<HTMLTextAreaElement>(null);
  const completionHeading = useRef<HTMLHeadingElement>(null);
  const activityHeading = useRef<HTMLHeadingElement>(null);
  const completePanelWasOpen = useRef(false);
  const mutationIds = useRef(new Map<string, string>());
  const mutationIdFor = (key: string) => {
    const existing = mutationIds.current.get(key);
    if (existing) return existing;
    const next = crypto.randomUUID();
    mutationIds.current.set(key, next);
    return next;
  };
  const completePanel = search.get("panel") === "complete";
  const updatePanel = (open: boolean) => {
    const next = new URLSearchParams(search);
    if (open) next.set("panel", "complete"); else next.delete("panel");
    setSearch(next, { replace: false });
  };

  const activitySequence = useRef(0);
  const currentEquipment = useRef("");
  currentEquipment.current = workflow?.equipment.code || "";
  const refresh = useCallback(async (includeActivities = true) => {
    const sequence = ++loadSequence.current;
    const activityRequest = includeActivities ? ++activitySequence.current : null;
    const results = await Promise.allSettled([api.workflow(incidentId), includeActivities ? api.incidentActivities(incidentId, 0, 50, "desc") : Promise.resolve(null)]);
    // 工作紀錄與監控更新分開核對請求世代，避免更晚的純監控更新丟棄最新歷程。
    if (activityRequest !== null && activityRequest === activitySequence.current) {
      if (results[1].status === "fulfilled" && results[1].value) setActivities([...results[1].value.items].reverse());
      else if (results[1].status === "rejected") setError(errorText(results[1].reason));
    }
    if (sequence !== loadSequence.current) return;
    if (results[0].status === "rejected") {
      setWorkflowUnavailable(true);
      setWorkflow((current) => current ? { ...current, equipment: { ...current.equipment, freshness: "UNAVAILABLE" },
        delivery: { ...current.delivery, monitoringValid: false, canConfirmDelivery: false },
        allowedActions: current.allowedActions.filter(action => action === "ADD_NOTE" || action === "VIEW_HISTORY" || action === "PREPARE_REPORT" || action === "COMPLETE_REPAIR") } : null);
      setError(errorText(results[0].reason)); setLoading(false); return;
    }
    setWorkflowUnavailable(false);
    setWorkflow(results[0].value);
    setLoading(false);
  }, [incidentId]);

  const updateOutbox = useCallback(async () => setPendingEvents(await listPending(user.id, incidentId)), [user.id, incidentId]);
  const replayOutbox = useCallback(async () => {
    const pending = await listPending(user.id, incidentId);
    for (const item of pending) {
      try { await api.createIncidentActivity(incidentId, item); await clearPending(item.id); }
      catch (cause) { if (cause instanceof ApiError && [401, 403, 409].includes(cause.status)) break; }
    }
    await updateOutbox();
    if (pending.length) await refresh();
  }, [incidentId, refresh, updateOutbox]);

  useEffect(() => {
    void refresh();
    let live=false, needsActivities=false, lastReconcile=Date.now();
    const close = openMonitoringStream(event => {
      if(event.equipmentCodes?.length && currentEquipment.current && !event.equipmentCodes.includes(currentEquipment.current)) return;
      if(event.type==="snapshot"||event.type==="maintenance.changed")needsActivities=true;
      if(refreshTimer.current===undefined)refreshTimer.current=window.setTimeout(()=>{
        refreshTimer.current=undefined;
        if(document.visibilityState==="visible"){const include=needsActivities;needsActivities=false;void refresh(include);}
      },400);
    }, connected=>{live=connected;setConnected(connected);});
    const polling = window.setInterval(() => { if (document.visibilityState === "visible" && (!live||Date.now()-lastReconcile>15000)) {lastReconcile=Date.now();void refresh();} }, 5000);
    const sync = () => { setOffline(!navigator.onLine); if (navigator.onLine) void replayOutbox(); };
    const focus = () => { if (document.visibilityState === "visible") void refresh(); };
    window.addEventListener("online", sync); window.addEventListener("offline", sync); document.addEventListener("visibilitychange", focus);
    return () => { close(); window.clearInterval(polling); window.clearTimeout(refreshTimer.current); refreshTimer.current=undefined; ++loadSequence.current; ++activitySequence.current; window.removeEventListener("online", sync); window.removeEventListener("offline", sync); document.removeEventListener("visibilitychange", focus); };
  }, [refresh, replayOutbox]);
  useEffect(() => { void updateOutbox(); }, [updateOutbox]);
  useEffect(() => {
    if (!assistantOpen || !window.matchMedia("(max-width: 900px)").matches) return;
    const frame = window.requestAnimationFrame(() => assistantPanelRef.current?.scrollIntoView({block:"start",behavior:window.matchMedia("(prefers-reduced-motion: reduce)").matches?"auto":"smooth"}));
    return () => window.cancelAnimationFrame(frame);
  }, [assistantOpen]);
  useEffect(() => { if (!offline) void replayOutbox(); }, [offline, replayOutbox]);
  useEffect(() => {
    if (!completePanel || loading || !workflow) return;
    const heading = completionHeading.current;
    if (!heading) return;
    const frame = window.requestAnimationFrame(() => {
      heading.focus({ preventScroll: true });
      heading.scrollIntoView({ block: "start", behavior: "smooth" });
    });
    return () => window.cancelAnimationFrame(frame);
  }, [completePanel, loading, workflow?.incident.id]);
  useEffect(() => {
    if (completePanelWasOpen.current && !completePanel && !loading) {
      const heading = activityHeading.current;
      if (heading) {
        const frame = window.requestAnimationFrame(() => {
          heading.focus({ preventScroll: true });
          heading.scrollIntoView({ block: "start", behavior: "smooth" });
        });
        completePanelWasOpen.current = false;
        return () => window.cancelAnimationFrame(frame);
      }
    }
    completePanelWasOpen.current = completePanel;
  }, [completePanel, loading]);

  const pushActivity = async (payload: Record<string, unknown>) => {
    if (!workflow || !canWrite || workflow.incident.status === "CLOSED" || !workflow.allowedActions.includes("ADD_NOTE")) return false;
    const item: PendingWorkspaceEvent = { id: crypto.randomUUID(), incidentId, kind: "NOTE", payload, clientEventId: crypto.randomUUID(), userId: user.id, createdAt: new Date().toISOString() };
    if (!navigator.onLine) {
      try { await addPending(item); setNotice("已保存在此裝置，連線後會重新同步。請在正式確認前同步完成。"); await updateOutbox().catch(() => undefined); return true; }
      catch { setError("此裝置暫存空間不足；請先複製紀錄文字，恢復連線後再送出。"); return false; }
    }
    setBusy(true); setError(""); setNotice("");
    try { await api.createIncidentActivity(incidentId, item); setNotice("紀錄已保存至維修事件。"); await refresh(); return true; }
    catch (cause) {
      if (!(cause instanceof ApiError) || cause.status >= 500) {
        try { await addPending(item); setNotice("伺服器連線中斷，紀錄已暫存在此裝置。"); await updateOutbox().catch(() => undefined); return true; }
        catch { setError("紀錄未能送達且裝置暫存空間已滿，請複製內容並重試。"); return false; }
      } else { setError(errorText(cause)); return false; }
    } finally { setBusy(false); }
  };

  const accept = async () => {
    const canReviewAssociation = Boolean(workflow && workflow.newActiveAlarms.length > 0 && workflow.allowedActions.includes("REVIEW_NEW_ALARMS"));
    if (!workflow || !canWrite || offline || busy || (!workflow.allowedActions.includes("ACCEPT_INCIDENT") && !canReviewAssociation)) return;
    setBusy(true); setError("");
    const requestKey = `accept:${workflow.incident.version}:${workflow.newActiveAlarms.map(alarm => alarm.occurrenceId).sort().join(",")}`;
    try {
      const clientRequestId = mutationIdFor(`${requestKey}:${workflow.newActiveAlarms.length ? "associate" : "plain"}`);
      const next = workflow.newActiveAlarms.length
        ? await api.reviewNewAlarms(incidentId, { version: workflow.incident.version, clientRequestId, occurrenceIds: workflow.newActiveAlarms.map(alarm => alarm.occurrenceId) })
        : await api.acceptIncident(incidentId, { version: workflow.incident.version, clientRequestId });
      mutationIds.current.delete(`${requestKey}:${workflow.newActiveAlarms.length ? "associate" : "plain"}`);
      setWorkflow(next); setNotice(workflow.newActiveAlarms.length ? "已核對所列新警報，可以繼續維修。" : "已接手，現在可直接記錄處理內容。"); if (workflow.incident.status === "RESOLVED") updatePanel(false); await refresh();
    }
    catch (cause) {
      if (cause instanceof ApiError && cause.code === "ALARM_ASSOCIATION_REQUIRED") {
        if (cause.newActiveAlarms?.length) setWorkflow((current) => current ? { ...current, newActiveAlarms: cause.newActiveAlarms! } : current);
        else await refresh();
        setNotice("警報清單已改變，請重新核對後再確認。"); await refresh();
      } else setError(errorText(cause));
    }
    finally { setBusy(false); }
  };
  const splitAlarms = async () => {
    if (!workflow || busy || offline || !workflow.allowedActions.includes("REVIEW_NEW_ALARMS") || !splitSelection.length) return;
    const baseline = workflow.newActiveAlarms.map(alarm => alarm.occurrenceId);
    const target = splitTargets.find(item => item.id === splitTarget);
    if (splitTarget && !target || !splitSelection.every(id => baseline.includes(id))) {setError("警報或案件已更新，請重新核對。");return;}
    setBusy(true); setError("");
    const key = `split:${workflow.incident.version}:${[...splitSelection].sort().join(",")}:${[...baseline].sort().join(",")}:${target?.id || ""}:${target?.version ?? ""}`;
    try {
      const result = await api.splitNewAlarms(incidentId,{version:workflow.incident.version,clientRequestId:mutationIdFor(key),occurrenceIds:splitSelection,expectedNewOccurrenceIds:baseline,targetIncidentId:target?.id,targetVersion:target?.version});
      mutationIds.current.delete(key); setSplitResult({id:result.incident.id,no:result.incident.incidentNo}); setSplitOpen(false); setSplitSelection([]); await refresh();
    } catch(cause){setError(errorText(cause));await refresh();} finally {setBusy(false);}
  };
  const resumeRepair = async () => {
    if (!workflow || !canWrite || offline || busy || !workflow.allowedActions.includes("RESUME_REPAIR")) return;
    setBusy(true); setError("");
    const requestKey = `resume:${workflow.incident.version}`;
    try { const next = await api.resumeRepair(incidentId, { version: workflow.incident.version, clientRequestId: mutationIdFor(requestKey) }); mutationIds.current.delete(requestKey); setWorkflow(next); setNotice("已返回維修，先前正式紀錄仍保留。"); updatePanel(false); await refresh(); }
    catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const previewClear = async () => {
    if (!workflow || !canWrite || offline || busy || workflow.allowedActions.includes("WAIT_FOR_CONTROL_RESULT") || workflow.blockers.some((blocker) => blocker.code === "CONTROL_PENDING") || !workflow.allowedActions.includes("PREVIEW_ALARM_CLEAR") || !selectedAlarmIds.length) return;
    setBusy(true); setError("");
    try {
      const requestKey = `alarm-preview:${[...selectedAlarmIds].sort().join(",")}`;
      const preview = await api.previewAlarmClear(incidentId, { occurrenceIds: selectedAlarmIds, clientRequestId: mutationIdFor(requestKey) });
      mutationIds.current.delete(requestKey);
      if (preview.equipmentCode !== workflow.equipment.code ||
          [...selectedAlarmIds].sort().join(",") !== preview.alarms.map(alarm => alarm.occurrenceId).sort().join(",") ||
          Date.parse(preview.expiresAt) <= Date.now()) {
        setAlarmPreview(null); setSelectedAlarmIds([]);
        setError("設備或警報範圍已改變，請重新選擇確認。"); await refresh(); return;
      }
      // 已由工程師明確確認所選範圍，伺服器仍須核對原預覽及快照。
      setAlarmPreview({ previewId: preview.previewId, expiresAt: preview.expiresAt, alarms: preview.alarms });
      const confirmKey = `alarm-confirm:${preview.previewId}`;
      const result = await api.confirmAlarmClear(incidentId, { previewId: preview.previewId, clientRequestId: mutationIdFor(confirmKey) });
      if (result.observed || (!result.accepted && !result.pending)) mutationIds.current.delete(confirmKey);
      setNotice(result.observed ? result.message : result.accepted || result.pending ? "解除命令已送出，等待設備回報。" : result.message);
      setAlarmPreview(null); setSelectedAlarmIds([]); await refresh();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const confirmClear = async () => {
    if (!alarmPreview || !canWrite || offline || busy || !workflow?.allowedActions.includes("PREVIEW_ALARM_CLEAR") || workflow.allowedActions.includes("WAIT_FOR_CONTROL_RESULT") || workflow.blockers.some((blocker) => blocker.code === "CONTROL_PENDING")) return;
    setBusy(true); setError("");
    try {
      const requestKey = `alarm-confirm:${alarmPreview.previewId}`;
      const result = await api.confirmAlarmClear(incidentId, { previewId: alarmPreview.previewId, clientRequestId: mutationIdFor(requestKey) });
      mutationIds.current.delete(requestKey);
      setNotice(result.observed ? result.message : result.accepted || result.pending ? `解除命令已送出，等待設備回報。${result.message ? ` ${result.message}` : ""}` : result.message);
      setAlarmPreview(null); setSelectedAlarmIds([]); await refresh();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const restoreOperation = async () => {
    if (!workflow || !canWrite || offline || busy || workflow.allowedActions.includes("WAIT_FOR_CONTROL_RESULT") || workflow.blockers.some((blocker) => blocker.code === "CONTROL_PENDING") || !workflow.allowedActions.includes("RESTORE_OPERATION")) return;
    setBusy(true); setError("");
    try {
      const requestKey = `restore:${workflow.incident.version}`;
      const result = await api.restoreOperation(incidentId, { clientRequestId: mutationIdFor(requestKey), confirmed: true });
      if (result.observed || (!result.accepted && !result.pending)) mutationIds.current.delete(requestKey);
      setNotice(result.observed ? result.message : result.accepted || result.pending ? "恢復運轉命令已送出，仍需等待設備回報。" : result.message);
      await refresh();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入維修工作台…" /></main>;
  if (!workflow) return <main className="page"><ErrorNotice message={error || "找不到維修事件。"} onRetry={() => void refresh()} /><Link className="button button-secondary" to="/workspace">回到工作台</Link></main>;

  const incident = workflow.incident;
  const can = (action: WorkflowAction) => workflow.allowedActions.includes(action);
  const controlPending = can("WAIT_FOR_CONTROL_RESULT") || workflow.blockers.some((blocker) => blocker.code === "CONTROL_PENDING");
  const equipmentCode = workflow.equipment.code;
  const isClosed = incident.status === "CLOSED";
  const canWriteTask = canWrite && !isClosed;
  const isFresh = workflow.equipment.freshness === "FRESH";
  const stateLabelText = workflow.equipment.operatingState ? stateLabel(workflow.equipment.operatingState) : "狀態不可用";
  const linked = workflow.linkedAlarms || [];
  const newAlarms = workflow.newActiveAlarms || [];
  const activeAlarms = workflow.activeAlarms || [];
  const linkedActive = activeAlarms.filter(alarm => linked.some(item => item.occurrenceId === alarm.occurrenceId));
  const otherActive = activeAlarms.filter(alarm => alarm.incidentId && alarm.incidentId !== incidentId && !newAlarms.some(item => item.occurrenceId === alarm.occurrenceId));
  const deliveryFreshnessLabel = !workflow.equipment.freshness || workflow.equipment.freshness === "UNAVAILABLE" ? "監控資料不可用" : !isFresh ? "最後已知狀態（資料逾時）" : "即時資料有效";
  const addTextNote = async (event: FormEvent) => { event.preventDefault(); const text = note.trim(); if (!text) return; if (await pushActivity({ text, source: "TEXT" })) { setNote(""); setNoteOpen(false); } };

  return <main className="page field-workspace workflow-workspace">
    <div className="workspace-back"><Link to="/workspace">← 工作台</Link><span className="workspace-sync-status">{workflow.incident.assignedUserName || "尚未指派"}</span></div>
    <header className="workspace-heading task-heading"><div><div className="task-heading-meta"><span className="equipment-overline">{equipmentCode}</span><span className={`workflow-status status-${workflow.displayStatus.toLowerCase()}`}>{displayStatusLabel(workflow.displayStatus)}</span></div><h1>{workflow.equipment.name || equipmentCode}</h1><p>{incident.incidentNo}</p></div><span className={`workspace-sync-status${connected ? " is-live" : ""}`} role="status">{connected ? "即時串流" : "串流未連線"}</span></header>
    {error && <ErrorNotice message={error} onRetry={() => { setError(""); void refresh(); }} />}{notice && <div className="success-notice" role="status">{notice}</div>}

    <section className="task-status-strip" aria-label="設備狀態摘要">
      <div className="workflow-equipment-state"><div><span>設備狀態</span><strong className={`task-equipment-state state-${(workflow.equipment.operatingState || "UNKNOWN").toLowerCase()}`}>{isFresh ? stateLabelText : `最後已知${stateLabelText}`}</strong></div><div><span>{isFresh ? "作用中警報" : "最後快照警報"}</span><strong className={activeAlarms.length ? "task-alarm-count has-alarms" : "task-alarm-count"}>{activeAlarms.length} <small>組</small></strong>{!isFresh && <small>不是目前即時數量</small>}</div><div><span>監控資料</span><strong className={!isFresh ? "is-stale" : ""}>{deliveryFreshnessLabel}</strong></div></div>
      <p className="workflow-observed">最後有效快照：{workflow.equipment.lastObservedAt ? `${timeLabel(workflow.equipment.lastObservedAt)}（UTC+8）` : "目前沒有有效快照"}</p>
    </section>
    <div className="task-command-bar"><div className="workflow-main-action">
      {workflow.displayStatus === "PENDING" && <button className="button button-primary" disabled={!canWriteTask || (!can("ACCEPT_INCIDENT") && !(newAlarms.length > 0 && can("REVIEW_NEW_ALARMS"))) || offline || busy} onClick={() => void accept()}>{busy ? "正在接手…" : newAlarms.length ? "確認關聯新警報並接手" : "接手處理"}</button>}
      {workflow.displayStatus === "PROCESSING" && !controlPending && <button className="button button-primary" disabled={!canWriteTask} onClick={() => updatePanel(true)}>完成維修</button>}
      {workflow.displayStatus === "AWAITING_DELIVERY" && !controlPending && <><button className="button button-primary" disabled={!canWriteTask} onClick={() => updatePanel(true)}>完成交付</button>{can("RESUME_REPAIR") && <button className="button button-secondary" disabled={!canWriteTask || offline || busy} onClick={() => void resumeRepair()}>繼續維修</button>}</>}
      {isClosed && <span className="workflow-closed-summary">維修已完成・已結案</span>}
    </div>{canWrite && !isClosed && <div className="workflow-tool-links">{can("PREPARE_REPORT") && <button type="button" className="button button-secondary" aria-expanded={assistantOpen} onClick={() => { setAssistantMounted(true); setAssistantOpen(value => !value); }}>{assistantOpen ? "收合 AI 助手" : "AI 排查（選用）"}</button>}{can("ADD_NOTE") && <button className="button button-secondary" type="button" onClick={() => { setNoteOpen((value) => !value); setTimeout(() => noteInput.current?.focus(), 0); }}>＋ 新增紀錄</button>}</div>}</div>
    <div className="task-workspace-grid">
    <section className="workflow-overview" aria-label="設備與警報">
      <div className="task-panel-heading"><h2>設備與警報</h2><span className="equipment-overline">{equipmentCode}</span></div>
      {!isClosed && !completePanel && workflow.blockers.some(blocker => ["MONITORING_UNAVAILABLE", "STALE_TELEMETRY", "CONTROL_PENDING", "NEW_ACTIVE_ALARMS"].includes(blocker.code)) && <ul className="workflow-blockers" aria-label="目前需要注意">{workflow.blockers.filter(blocker => ["MONITORING_UNAVAILABLE", "STALE_TELEMETRY", "CONTROL_PENDING", "NEW_ACTIVE_ALARMS"].includes(blocker.code)).map((blocker, index) => <li key={`${blocker.code}:${index}`}><strong>{blocker.message}</strong></li>)}</ul>}
      <div className="workflow-alarm-groups"><AlarmGroup title="本案關聯警報" alarms={linked} emptyText="此事件未關聯警報。" />{!isClosed && newAlarms.length > 0 && <AlarmGroup title="新發警報（尚未核對）" alarms={newAlarms} emptyText="" tone="new" />}</div>
      {!isClosed && otherActive.length > 0 && <div><h3>其他案件處理的設備警報</h3>{otherActive.map(alarm => <p key={alarm.occurrenceId}>{alarm.code} · {alarm.title} <Link to={`/workspace/${alarm.incidentId}`}>查看對應案件</Link></p>)}<p>所有警報解除前仍不能復機或結案。</p></div>}
      {!isClosed && canWriteTask && newAlarms.length > 0 && can("REVIEW_NEW_ALARMS") && <div className="workflow-control-panel"><button type="button" className="button button-secondary" disabled={offline||busy} onClick={() => {setSplitOpen(value => !value);setSplitSelection([]);setSplitTarget("");void api.activeIncidents(equipmentCode).then(items=>setSplitTargets(items.filter(item=>item.id!==incidentId))).catch(cause=>setError(errorText(cause)));}}>分流獨立異常</button>{splitOpen && <div><fieldset className="workflow-alarm-selection"><legend>選擇確定為獨立異常的警報</legend>{newAlarms.map(alarm=><label key={alarm.occurrenceId}><input type="checkbox" checked={splitSelection.includes(alarm.occurrenceId)} onChange={event=>setSplitSelection(current=>event.target.checked?[...current,alarm.occurrenceId]:current.filter(id=>id!==alarm.occurrenceId))}/>{alarm.code} · {alarm.title} · {timeLabel(alarm.raisedAt)}</label>)}</fieldset><label>目的案件<select value={splitTarget} onChange={event=>setSplitTarget(event.target.value)}><option value="">建立獨立待接手案件</option>{splitTargets.map(item=><option key={item.id} value={item.id}>{item.incidentNo} · {statusLabel(item.status)}</option>)}</select></label><button className="button button-primary" disabled={!splitSelection.length||busy||offline} onClick={()=>void splitAlarms()}>確認分流所選警報</button></div>}</div>}
      {splitResult && <p role="status">已分流至 <Link to={`/workspace/${splitResult.id}`}>{splitResult.no}</Link>，不代表設備已恢復。</p>}
      {!isClosed && canWriteTask && newAlarms.length > 0 && workflow.displayStatus !== "PENDING" && <button className="button button-primary" disabled={!can("REVIEW_NEW_ALARMS") || offline || busy || controlPending} onClick={() => void accept()}>{workflow.displayStatus === "AWAITING_DELIVERY" ? "確認所列新警報並繼續維修" : "確認納入所列新警報"}</button>}
      {!isClosed && canWrite && <section id="workspace-equipment-controls" className="workflow-completion-controls" aria-label="設備控制與交付核對"><div><h3>設備控制</h3><p>僅限模擬設備，送出後須等待設備回報。</p></div>
        {offline && <p className="workflow-control-blocker" role="status">目前離線，解除警報與恢復運轉已暫停。恢復連線後會重新核對最新設備狀態。</p>}
        {!offline && !connected && <p className="workflow-control-blocker" role="status">即時串流未連線；系統會每 5 秒重新讀取設備狀態。控制與結案仍會由伺服器核對最新快照。</p>}
        {!isFresh && <p className="workflow-control-blocker" role="status">{workflow.equipment.lastObservedAt ? `最後有效快照：${timeLabel(workflow.equipment.lastObservedAt)}（台灣時間 UTC+8）。` : "目前沒有有效設備快照。"} 監控資料已逾時或不可用，警報數量不是目前即時數量；解除、復機及結案已停用，收到新快照後可繼續。</p>}
        {!controlPending && activeAlarms.length > 0 && <section className="workflow-control-panel"><div><h4>{isFresh ? `目前有 ${activeAlarms.length} 組作用中警報` : `最後快照顯示 ${activeAlarms.length} 組警報`}</h4><p>只選擇已實際處理完成、且需要解除的警報。解除警報不代表設備已恢復。</p></div>
          {can("PREVIEW_ALARM_CLEAR") ? !clearOpen ? <button className="button button-secondary" disabled={!isFresh || offline || busy || controlPending} onClick={() => { setClearOpen(true); setAlarmPreview(null); }}>核對警報解除範圍</button> : <>
            {!alarmPreview && <><fieldset className="workflow-alarm-selection"><legend>選擇已實際處理的警報（一次最多 5 組）</legend>{linkedActive.map((alarm) => <label key={alarm.occurrenceId}><input type="checkbox" disabled={!isFresh || offline || busy || controlPending} checked={selectedAlarmIds.includes(alarm.occurrenceId)} onChange={(event) => setSelectedAlarmIds((current) => event.target.checked ? [...current, alarm.occurrenceId] : current.filter((id) => id !== alarm.occurrenceId))} /><span><strong>{alarm.code} · {alarm.title}</strong><small>{alarm.severity === "FAULT" ? "故障" : "警告"} · {timeLabel(alarm.raisedAt)}</small></span></label>)}</fieldset><div className="workflow-control-actions"><button className="button button-secondary" disabled={busy} onClick={() => { setClearOpen(false); setSelectedAlarmIds([]); }}>取消</button><button className="button button-primary" disabled={!isFresh || offline || busy || controlPending || !selectedAlarmIds.length || selectedAlarmIds.length > 5} onClick={() => void previewClear()}>{busy ? "正在核對…" : "確認解除所選模擬警報"}</button></div></>}
            {alarmPreview && <div className="workflow-clear-preview"><h4>解除範圍已核對</h4><p>設備 {workflow.equipment.code} · 有效至 {timeLabel(alarmPreview.expiresAt)}（台灣時間 UTC+8）</p><ul>{alarmPreview.alarms.map((alarm) => <li key={alarm.occurrenceId}>{alarm.code} · {alarm.title} · {alarm.occurrenceId.slice(0, 8)}</li>)}</ul><div className="workflow-control-actions"><button className="button button-secondary" disabled={busy} onClick={() => setAlarmPreview(null)}>返回選擇</button><button className="button button-primary" disabled={!isFresh || offline || busy || controlPending} onClick={() => void confirmClear()}>{busy ? "正在送出…" : "確認解除所列模擬警報"}</button></div></div>}
          </> : <p className="workflow-control-blocker" role="status">目前條件尚不允許解除警報。請先接手、核對新增警報或等待有效設備資料。</p>}
        </section>}
        {!controlPending && activeAlarms.length === 0 && workflow.equipment.operatingState !== "RUNNING" && (can("RESTORE_OPERATION") ? <section className="workflow-control-panel"><div><h4>設備尚未運轉</h4><p>最新資料有效且沒有作用中警報。確認現場安全條件後，才送出模擬復機命令。</p></div><button className="button button-secondary" disabled={!isFresh || offline || busy || controlPending} onClick={() => void restoreOperation()}>{busy ? "等待設備回報…" : "確認恢復模擬運轉"}</button></section> : <p className="workflow-control-blocker" role="status">設備仍未運轉；目前條件或角色不允許恢復，請依上方阻擋說明處理。</p>)}
        {!controlPending && activeAlarms.length === 0 && workflow.equipment.operatingState === "RUNNING" && <p className="workflow-control-ready" role="status">設備目前運轉中且沒有作用中警報；不需要再次送出恢復命令。</p>}
      </section>}
    </section>
    <div className="task-work-column">
    {canWrite && !isClosed && (noteOpen || offline) && <section className="workflow-tools" aria-label="現場紀錄">

      {noteOpen && <form className="workspace-note-form workflow-note-form" onSubmit={(event) => void addTextNote(event)}><label htmlFor="workspace-note">現場觀察或處理紀錄</label><textarea ref={noteInput} id="workspace-note" maxLength={4000} rows={3} value={note} onChange={(event) => setNote(event.target.value)} placeholder="輸入已實際觀察或完成的內容…" disabled={!canWriteTask} /><div className="note-actions"><span>{note.length} / 4000</span><VoiceInput remaining={4000 - note.length - (note ? 1 : 0)} disabled={!canWriteTask} onText={(text) => setNote((value) => value ? `${value}\n${text}` : text)} /><button className="button button-primary" disabled={!canWriteTask || busy || !note.trim()}>{busy ? "正在保存…" : "保存紀錄"}</button><button type="button" className="button button-secondary" onClick={() => setNoteOpen(false)}>取消</button></div></form>}
      {offline && <p className="workflow-control-blocker" role="status">目前裝置離線；工作紀錄可暫存，設備控制及正式確認會在連線恢復後重新核對。</p>}
    </section>}

    {completePanel && <section className="workflow-completion-panel" aria-labelledby="workspace-completion-heading"><div className="workflow-completion-heading"><div><h2 ref={completionHeading} id="workspace-completion-heading" tabIndex={-1}>{workflow.displayStatus === "AWAITING_DELIVERY" ? "完成交付" : "完成本次維修"}</h2><p>處理內容、結果和設備交付狀態都在這裡核對。</p></div><button type="button" className="button button-secondary" onClick={() => updatePanel(false)}>返回工作內容</button></div><div className="workflow-delivery-summary"><strong>設備交付狀態：{deliveryFreshnessLabel}</strong><span>{isFresh ? stateLabelText : `最後已知${stateLabelText}`} · {isFresh ? `${activeAlarms.length} 組作用中警報` : `最後快照顯示 ${activeAlarms.length} 組警報（非目前數量）`}</span>{workflow.blockers.map((blocker, index) => <p key={`${blocker.code}:${index}`}>{blocker.message}</p>)}{isFresh && activeAlarms.length === 0 && workflow.equipment.operatingState === "RUNNING" && <p>監控符合交付條件。送出最終確認會同時核對本次報告與現場恢復結果。</p>}</div>
      {!isClosed && <a className="text-link" href="#workspace-equipment-controls">查看設備與警報操作</a>}
      {pendingEvents.length > 0 && <div className="workflow-pending-events" role="status"><strong>此裝置有 {pendingEvents.length} 筆紀錄待同步</strong><span>請先恢復連線並完成同步，再正式確認維修結果。</span><button type="button" className="button button-secondary" disabled={offline || busy} onClick={() => void replayOutbox()}>同步紀錄</button></div>}
      {controlPending ? <div className="workflow-control-blocker" role="status"><p>控制命令仍在等待設備回覆。此期間不能再送控制命令或正式確認維修；仍可編輯草稿與新增紀錄。收到有效回報後會自動重新核對。</p>{can("ADD_NOTE") && <button type="button" className="button button-secondary" onClick={() => { setNoteOpen(true); setTimeout(() => { noteInput.current?.focus(); noteInput.current?.scrollIntoView({ block: "center", behavior: "smooth" }); }, 0); }}>新增工作紀錄</button>}</div> : null}<WorkspaceReportPage key={incidentId} user={user} embedded workflow={workflow} workflowUnavailable={workflowUnavailable} onWorkflowRefresh={() => void refresh()} /></section>}
    {assistantMounted && !isClosed && <section ref={assistantPanelRef} hidden={!assistantOpen} className="task-ai-panel" aria-label="本次維修 AI 助手"><AssistantPage key={incidentId} user={user} embeddedContext={{ incidentId, equipmentCode }} onSaveWorkNote={async text => pushActivity({ text, source: "TEXT" })} /></section>}
    <section className="workflow-activity-section"><div className="workflow-section-heading"><div><h2 ref={activityHeading} tabIndex={-1}>工作紀錄</h2><p>已保存的現場觀察、狀態更新、控制結果與正式報告</p></div><span>{activities.length + pendingEvents.length} 筆</span></div>{pendingEvents.length > 0 && <div className="workflow-pending-events" role="status"><strong>此裝置有 {pendingEvents.length} 筆紀錄待同步</strong><span>正式確認前請先恢復連線並同步。</span><button type="button" className="button button-secondary" disabled={offline || busy} onClick={() => void replayOutbox()}>同步紀錄</button></div>}<ActivityTimeline activities={activities} hasMore={false} loadingMore={false} onLoadMore={() => undefined} recordPath={(recordId) => `/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(recordId)}`} />{activities.length === 0 && pendingEvents.length === 0 && <EmptyState title="目前尚無工作紀錄" detail="接手後可直接新增紀錄，也可以完成時一次補充。" />}</section>
    {workflow.latestRecord && <section className="workflow-latest-record"><div><h2>最近正式紀錄</h2><p>{workflow.latestRecord.recordNo} · {resultLabel(workflow.latestRecord.result)} · {timeLabel(workflow.latestRecord.confirmedAt)}</p><p>{workflow.latestRecord.actionTaken}</p></div><Link className="button button-secondary" to={`/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(workflow.latestRecord.id)}`}>查看正式紀錄</Link></section>}
    </div>
    </div>
  </main>;
}

function AlarmGroup({ title, alarms, emptyText, tone }: { title: string; alarms: WorkflowSnapshot["linkedAlarms"]; emptyText: string; tone?: "new" }) {
  return <section className={`workflow-alarm-group${tone === "new" ? " is-new" : ""}`}><h3>{title}</h3>{alarms.length ? <ul>{alarms.map((alarm) => <li key={alarm.occurrenceId}><span><strong>{alarm.code || "歷史警報資料缺失"}</strong>{alarm.title && <span>{alarm.title}</span>}{tone === "new" && <small>{alarm.severity === "FAULT" ? "故障" : "警告"} · 發生於 {timeLabel(alarm.raisedAt)}（台灣時間 UTC+8）</small>}</span><span className={`workflow-alarm-status ${alarm.status === "ACTIVE" ? "is-active" : ""}`}>{alarm.status === "ACTIVE" ? "作用中" : "已解除"}</span></li>)}</ul> : <p>{emptyText}</p>}</section>;
}

function severityRank(value: string) { return value === "FAULT" ? 0 : value === "WARNING" ? 1 : 2; }
function statusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[status]; }
function displayStatusLabel(status: WorkflowSnapshot["displayStatus"]) { return ({ PENDING: "待處理", PROCESSING: "處理中", AWAITING_DELIVERY: "維修完成・待交付", CLOSED: "已結案" })[status]; }
function stateLabel(state: NonNullable<WorkflowSnapshot["equipment"]["operatingState"]>) { return ({ RUNNING: "運轉中", IDLE: "待機", STOPPED: "停止", MAINTENANCE: "維護中", OFFLINE: "離線" })[state]; }
function resultLabel(result: MaintenanceRecord["result"]) { return ({ RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" })[result]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法完成操作，請重試。"; }
