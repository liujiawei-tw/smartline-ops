import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { ActivityTimeline } from "../components/maintenance/ActivityTimeline";
import { timeLabel } from "../lib/presentation";
import type { EquipmentDetails, Incident, IncidentActivity, IncidentAlarm, MaintenanceRecord, Page, User, WorkflowSnapshot } from "../types";

type Tab = "activity" | "reports" | "alarms";
const TAB_VALUES: Tab[] = ["activity", "reports", "alarms"];
const TAB_LABELS: Record<Tab, string> = { activity: "維修歷程", reports: "正式報告", alarms: "相關告警" };
const PAGE_SIZE = 20;

export function MaintenanceDetailPage({ user }: { user: User }) {
  const { incidentId = "" } = useParams();
  return <MaintenanceDetail key={incidentId} user={user} incidentId={incidentId}/>;
}
function MaintenanceDetail({user,incidentId}:{user:User;incidentId:string}) {
  const location = useLocation();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const requestedTab = searchParams.get("tab");
  const [tab, setTab] = useState<Tab>(TAB_VALUES.includes(requestedTab as Tab) ? requestedTab as Tab : "reports");
  const [incident, setIncident] = useState<Incident | null>(null);
  const [workflow, setWorkflow] = useState<WorkflowSnapshot | null>(null);
  const [equipmentName, setEquipmentName] = useState("");
  const [currentEquipment, setCurrentEquipment] = useState<EquipmentDetails | null>(null);
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [activityPage, setActivityPage] = useState(0);
  const [activityPages, setActivityPages] = useState(0);
  const [records, setRecords] = useState<MaintenanceRecord[]>([]);
  const [alarms, setAlarms] = useState<IncidentAlarm[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [error, setError] = useState("");
  const [panelError, setPanelError] = useState("");
  const [panelLoading,setPanelLoading] = useState(true);
  const [origin,setOrigin] = useState<IncidentActivity|null|undefined>(undefined);
  const [originError,setOriginError] = useState(false);
  const loadSequence = useRef(0);
  const panelSequence = useRef(0);
  const canContinue = (user.role === "ENGINEER" || user.role === "ADMIN") && incident?.status !== "CLOSED";
  const isOperator = user.role === "OPERATOR";
  const canReportObservation = isOperator && workflow?.allowedActions.includes("REPORT_OBSERVATION") === true;
  const canViewHistory = !isOperator || workflow?.allowedActions.includes("VIEW_HISTORY") === true;
  const [observation, setObservation] = useState("");
  const [observationBusy, setObservationBusy] = useState(false);
  const [observationError, setObservationError] = useState("");
  const [observationNotice, setObservationNotice] = useState("");
  const observationRequestId = useRef(crypto.randomUUID());
  const returnTo = typeof (location.state as { from?: unknown } | null)?.from === "string"
    ? (location.state as { from: string }).from : user.role === "OPERATOR" ? "/maintenance?mine=1" : "/maintenance";
  const pinnedRecord = searchParams.get("record");

  const load = useCallback(async () => {
    const seq = ++loadSequence.current;
    setLoading(true); setError(""); setOrigin(undefined); setOriginError(false);
    try {
      const loadedIncident = await api.incident(incidentId);
      if(seq !== loadSequence.current)return;
      setIncident(loadedIncident);
      const [details, loadedWorkflow, reportOrigin] = await Promise.all([api.equipment(loadedIncident.equipmentCode).catch(() => null), api.workflow(incidentId).catch(() => null), api.reportOrigin(incidentId).catch(() => undefined)]);
      if(seq !== loadSequence.current)return;
      setOrigin(reportOrigin);setOriginError(reportOrigin===undefined);
      setEquipmentName(loadedIncident.equipmentName || details?.name || loadedIncident.equipmentCode);
      setCurrentEquipment(details);
      setWorkflow(loadedWorkflow);
      const latest = await api.incidentActivities(incidentId, 0, PAGE_SIZE, "desc");
      if(seq !== loadSequence.current)return;
      const latestActivities = latest as Page<IncidentActivity>;
      setActivities([...latestActivities.items].sort(activityOrder));
      setActivityPage(0); setActivityPages(latestActivities.totalPages);
    } catch (cause) {
      if(seq === loadSequence.current)setError(cause instanceof ApiError && cause.status === 404 ? "找不到這筆維修事件。" : errorText(cause));
    } finally { if(seq === loadSequence.current)setLoading(false); }
  }, [incidentId]);

  const loadReportsAndAlarms = useCallback(async () => {
    if (!incident) return;
    const seq = ++panelSequence.current;
    setPanelLoading(true);setPanelError("");
    try {
      const [firstReports, loadedAlarms] = await Promise.all([
        api.maintenanceRecordsByIncident(incidentId, 0, 100), api.incidentAlarms(incidentId),
      ]);
      const first = firstReports as Page<MaintenanceRecord>;
      const all: MaintenanceRecord[] = [...first.items];
      for (let page = 1; page < first.totalPages; page += 1) {
        const next = await api.maintenanceRecordsByIncident(incidentId, page, 100) as Page<MaintenanceRecord>;
        all.push(...next.items);
      }
      all.sort((a, b) => (b.confirmedAt || "").localeCompare(a.confirmedAt || "") || b.id.localeCompare(a.id));
      if(seq !== panelSequence.current)return;
      setRecords(all);
      setAlarms(loadedAlarms as IncidentAlarm[]);
    } catch (cause) { if(seq === panelSequence.current)setPanelError(errorText(cause)); }
    finally {if(seq === panelSequence.current)setPanelLoading(false);}
  }, [incident, incidentId]);

  useEffect(() => { setIncident(null); setWorkflow(null); setActivities([]); setRecords([]); setAlarms([]); void load(); }, [incidentId, load]);
  useEffect(() => { void loadReportsAndAlarms(); }, [loadReportsAndAlarms]);
  useEffect(() => {
    if (requestedTab && TAB_VALUES.includes(requestedTab as Tab)) setTab(requestedTab as Tab);
  }, [requestedTab]);
  useEffect(() => {
    if (workflow && isOperator && !workflow.allowedActions.includes("VIEW_HISTORY") && tab === "activity") setTab("reports");
  }, [workflow, isOperator, tab]);
  useEffect(() => {
    if (tab === "reports" && pinnedRecord) {
      const timer = window.setTimeout(() => document.getElementById(`maintenance-record-${pinnedRecord}`)?.scrollIntoView({ block: "center", behavior: "smooth" }), 0);
      return () => window.clearTimeout(timer);
    }
  }, [tab, pinnedRecord, records.length]);

  const setTabRoute = (next: Tab) => {
    setTab(next);
    const params = new URLSearchParams(searchParams);
    params.set("tab", next);
    navigate({ pathname: location.pathname, search: `?${params.toString()}` }, { replace: true, state: location.state });
  };
  const loadOlder = async () => {
    if (loadingOlder || activityPage + 1 >= activityPages) return;
    setLoadingOlder(true); setPanelError("");
    try {
      const nextPage = activityPage + 1;
      const result = await api.incidentActivities(incidentId, nextPage, PAGE_SIZE, "desc") as Page<IncidentActivity>;
      setActivities((current) => mergeActivities(current, result.items));
      setActivityPage(nextPage);
    } catch (cause) { setPanelError(errorText(cause)); }
    finally { setLoadingOlder(false); }
  };
  const recordPath = (recordId: string) => `/maintenance/${encodeURIComponent(incidentId)}?tab=reports&record=${encodeURIComponent(recordId)}`;
  const submitObservation = async () => {
    const text = observation.trim();
    if (!incident || !text || observationBusy || incident.status === "CLOSED") return;
    setObservationBusy(true); setObservationError(""); setObservationNotice("");
    try {
      await api.requestMaintenance({ equipmentCode: incident.equipmentCode, incidentId, description: text, clientRequestId: observationRequestId.current });
      setObservation(""); observationRequestId.current = crypto.randomUUID(); setObservationNotice("現場觀察已追加至維修歷程。"); await load();
    } catch (cause) {
      setObservationError(cause instanceof Error ? cause.message : "觀察尚未送出，請重試。");
    }
    finally { setObservationBusy(false); }
  };
  const addObservation = (event: FormEvent) => { event.preventDefault(); void submitObservation(); };

  if (loading && !incident) return <main className="page maintenance-records-page"><LoadingState label="正在載入維修事件…" /></main>;
  if (!incident) return <main className="page maintenance-records-page"><ErrorNotice message={error || "找不到這筆維修事件。"} onRetry={() => void load()} /><Link className="button button-secondary" to={returnTo}>返回維修紀錄</Link></main>;

  const hasReportRequest = Boolean(origin);
  const progressItems = [
    { label: hasReportRequest ? "已報修" : originError ? "報修來源暫不可用" : origin===undefined ? "正在核對報修來源" : "報修來源未提供", done: hasReportRequest, unknown: !hasReportRequest },
    { label: incident.assignedUserName ? "已接手" : incident.status === "OPEN" ? "等待接手" : "已接手（姓名未提供）", done: incident.status !== "OPEN", unknown: false },
    { label: "處理中", done: ["DIAGNOSING", "IN_REPAIR", "RESOLVED", "CLOSED"].includes(incident.status), unknown: false },
    { label: "等待交付", done: ["RESOLVED", "CLOSED"].includes(incident.status), unknown: false },
    { label: "已結案", done: incident.status === "CLOSED", unknown: false },
  ];

  return <main className={`page maintenance-records-page maintenance-detail-page fluid-record-detail ${isOperator?"fluid-progress-detail":"fluid-history-detail"}`}>
    <Link className="records-back-link" to={returnTo}>← {returnTo.includes("mine=1")?"我的報修":"維修紀錄"}</Link>
    <header className="detail-heading">
      <div className="detail-heading-main"><span className="detail-incident-no">{incident.incidentNo}</span><h1>{equipmentName}</h1><p>{incident.equipmentCode} <span aria-hidden="true">·</span> {incident.modelCode || "型號未提供"}</p></div>
      <span className={`record-status status-${incident.status.toLowerCase()}`}><span className="record-status-dot" aria-hidden="true" />{incidentStatusLabel(incident.status)}</span>
    </header>
    <section className="fluid-result-summary"><div><small>{incident.status==="CLOSED"?"歷史維修成果":"目前進度"}</small><h2>{incidentStatusLabel(incident.status)}</h2><p>{incident.assignedUserName?`維修人員：${incident.assignedUserName}`:incident.status==="OPEN"?"等待工程師接手":"維修人員未提供"}</p></div>{canContinue&&<Link className="button button-primary" to={`/workspace/${encodeURIComponent(incident.id)}${incident.status==="RESOLVED"?"?panel=complete":""}`}>{incident.status==="OPEN"?"接手處理":incident.status==="RESOLVED"?"核對交付":"繼續維修"}</Link>}</section>
    <details className="fluid-record-facts"><summary>案件與時間資訊</summary><dl className="detail-facts">
      <div><dt>事件建立</dt><dd>{timeLabel(incident.openedAt)}（台灣時間 UTC+8）</dd></div>
      <div><dt>開始維修</dt><dd>{incident.startedAt ? `${timeLabel(incident.startedAt)}（台灣時間 UTC+8）` : "尚未接手"}</dd></div>
      {incident.closedAt && <div><dt>結案時間</dt><dd>{timeLabel(incident.closedAt)}（台灣時間 UTC+8）</dd></div>}
      <div><dt>報修人員</dt><dd>{originError?"暫不可用":origin===undefined?"核對中":origin?.actor || "來源未提供"}</dd></div>
      <div><dt>維修接手者</dt><dd>{incident.assignedUserName || (incident.status === "OPEN" ? "尚未接手" : "姓名未提供")}</dd></div>
    </dl></details>
    <section className="maintenance-progress" aria-label="維修進度"><h2>維修進度</h2><ol>{progressItems.map((item) => <li key={item.label} className={`${item.done ? "is-done" : ""}${item.unknown ? " is-unknown" : ""}`}><span aria-hidden="true" />{item.label}</li>)}</ol></section>
    {incident.status === "CLOSED" && currentEquipment && !currentEquipment.stale && currentEquipment.activeAlarms.length > 0 && <section className="maintenance-new-equipment-alert" role="status"><div><strong>目前設備有新異常</strong><span>這筆歷史事件已結案，新警報不會併入原案件。</span></div><ul>{currentEquipment?.activeAlarms.map((alarm) => <li key={alarm.occurrenceId}>{alarm.code} · {alarm.title}</li>)}</ul><Link className="button button-secondary" to={`/equipment/${encodeURIComponent(incident.equipmentCode)}`}>查看目前設備</Link></section>}
    {canReportObservation && incident.status !== "CLOSED" && <form className="operator-observation-form" onSubmit={addObservation}><label htmlFor="operator-observation">追加現場觀察</label><textarea id="operator-observation" maxLength={4000} rows={3} disabled={observationBusy} value={observation} onChange={(event) => { setObservation(event.target.value); observationRequestId.current = crypto.randomUUID(); }} placeholder="補充新的現場情況，不必重複設備與告警資料…" /><div><span>{observation.length} / 4000</span><button className="button button-primary" disabled={observationBusy || !observation.trim()}>{observationBusy ? "正在送出…" : "追加觀察"}</button></div>{observationError && <p role="alert">{observationError}</p>}{observationNotice && <p role="status">{observationNotice}</p>}</form>}
    {(error || panelError) && <ErrorNotice message={error || panelError} onRetry={() => error ? void load() : void loadReportsAndAlarms()} />}
    <div className="detail-tablist" role="tablist" aria-label="事件詳細資料" onKeyDown={event=>{const visible=TAB_VALUES.filter(value=>value!=="activity"||canViewHistory);const index=visible.indexOf(tab);let next:Tab|undefined;if(event.key==="ArrowRight")next=visible[(index+1)%visible.length];if(event.key==="ArrowLeft")next=visible[(index-1+visible.length)%visible.length];if(event.key==="Home")next=visible[0];if(event.key==="End")next=visible[visible.length-1];if(next){event.preventDefault();setTabRoute(next);document.getElementById(`maintenance-tab-${next}`)?.focus();}}}>
      {TAB_VALUES.filter((value) => value !== "activity" || canViewHistory).map((value) => <button key={value} id={`maintenance-tab-${value}`} type="button" role="tab" aria-selected={tab === value} aria-controls={`maintenance-panel-${value}`} tabIndex={tab === value ? 0 : -1} className={tab === value ? "is-selected" : ""} onClick={() => setTabRoute(value)}>{TAB_LABELS[value]}{value === "reports" && <span>{panelLoading||panelError?"—":records.length}</span>}{value === "alarms" && <span>{panelLoading||panelError?"—":alarms.length}</span>}</button>)}
    </div>
    <section className="detail-panel" id={`maintenance-panel-${tab}`} role="tabpanel" aria-labelledby={`maintenance-tab-${tab}`}>
      {tab === "activity" && canViewHistory && <>
        <div className="detail-panel-heading"><div><h2>維修歷程</h2><p>依時間排序，記錄每次實際更新</p></div><span>{incident.alarmOccurrenceIds.length} 組關聯警報</span></div>
        <ActivityTimeline activities={activities} hasMore={activityPage + 1 < activityPages} loadingMore={loadingOlder} onLoadMore={() => void loadOlder()} recordPath={recordPath} />
      </>}
      {tab === "reports" && <>
        <div className="detail-panel-heading"><div><h2>正式報告</h2><p>每份報告記錄一次維修嘗試</p></div><span>{panelLoading||panelError?"—":records.length} 份</span></div>
        {panelLoading ? <LoadingState label="正在讀取正式報告…"/> : panelError ? <ErrorNotice message="正式報告暫不可用。" onRetry={()=>void loadReportsAndAlarms()}/> : records.length === 0 ? <EmptyState title="尚未建立正式維修報告" detail="工程師確認並儲存後，正式報告會顯示在這裡。" /> : <div className="detail-report-list">{records.map((record) => <article id={`maintenance-record-${record.id}`} className={`detail-report${pinnedRecord === record.id ? " is-pinned" : ""}`} key={record.id}>
          <details open={pinnedRecord ? pinnedRecord === record.id : record.id === records[0]?.id}>
            <summary><span><strong>{record.recordNo}</strong><span className={`report-result result-${record.result.toLowerCase()}`}>{resultLabel(record.result)}</span></span><time dateTime={record.confirmedAt}>{timeLabel(record.confirmedAt)}</time></summary>
            <div className="report-detail-body">
              <dl className="report-meta"><div><dt>確認人員</dt><dd>{record.confirmedBy || "未提供"}</dd></div>{record.causeStatus === "CONFIRMED" && record.confirmedCause && <div><dt>歷史原因（舊紀錄）</dt><dd>{record.confirmedCause}</dd></div>}</dl>
              <h3>實際處理</h3><p className="report-copy">{record.actionTaken}</p>
              {record.notes && <><h3>補充紀錄</h3><p className="report-copy">{record.notes}</p></>}
              {(record.startedAt || record.finishedAt || record.downtimeMinutes != null) && <dl className="report-meta"><div><dt>處理起訖</dt><dd>{record.startedAt ? timeLabel(record.startedAt) : "未提供"} – {record.finishedAt ? timeLabel(record.finishedAt) : "未提供"}</dd></div>{record.downtimeMinutes != null && <div><dt>停機時間</dt><dd>{record.downtimeMinutes} 分鐘</dd></div>}</dl>}
              {record.alarmOccurrenceIds?.length ? <div className="report-related-alarms"><h3>關聯警報</h3><div>{record.alarmOccurrenceIds.map((id) => { const alarm = alarms.find((item) => item.occurrenceId === id); return <span key={id}>{alarm ? `${alarm.code} · ${alarm.modelCode}` : "警報資料未取得"}</span>; })}</div></div> : null}
            </div>
          </details>
        </article>)}</div>}
      </>}
      {tab === "alarms" && <>
        <div className="detail-panel-heading"><div><h2>相關告警</h2><p>顯示事件關聯的歷史發生與解除狀態</p></div><span>{panelLoading||panelError?"—":alarms.length} 組</span></div>
        {panelLoading ? <LoadingState label="正在讀取相關警報…"/> : panelError ? <ErrorNotice message="相關警報暫不可用。" onRetry={()=>void loadReportsAndAlarms()}/> : alarms.length === 0 ? <EmptyState title="此事件沒有關聯警報" detail="不會依據其他設備或推測內容補入警報。" /> : <div className="detail-alarm-list">{alarms.map((alarm) => <article className="detail-alarm" key={alarm.occurrenceId}>
          <div className="detail-alarm-main"><span className={`detail-alarm-severity severity-${alarm.severity.toLowerCase()}`}>{alarm.severity === "FAULT" ? "故障" : "警告"}</span><div><h3>{alarm.code} · {alarm.title}</h3><p>{alarm.equipmentCode} <span aria-hidden="true">·</span> {alarm.modelCode}</p></div></div>
          <dl><div><dt>發生</dt><dd>{timeLabel(alarm.raisedAt)}</dd></div><div><dt>解除</dt><dd>{alarm.clearedAt ? timeLabel(alarm.clearedAt) : "尚未解除"}</dd></div><div><dt>目前狀態</dt><dd>{alarm.status === "ACTIVE" ? "作用中" : "已解除"}</dd></div></dl>
        </article>)}</div>}
      </>}
    </section>
    {isOperator && <p className="detail-readonly-note">此頁顯示維修進度與歷史報告；工程操作由維修人員處理。</p>}
  </main>;
}

function activityOrder(a: IncidentActivity, b: IncidentActivity) { return a.occurredAt.localeCompare(b.occurredAt) || a.id.localeCompare(b.id); }
function mergeActivities(current: IncidentActivity[], incoming: IncidentActivity[]) {
  const byId = new Map(current.map((item) => [item.id, item]));
  incoming.forEach((item) => byId.set(item.id, item));
  return [...byId.values()].sort(activityOrder);
}
function incidentStatusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[status]; }
function resultLabel(result: MaintenanceRecord["result"]) { return ({ RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" })[result]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入維修資料，請重試。"; }
