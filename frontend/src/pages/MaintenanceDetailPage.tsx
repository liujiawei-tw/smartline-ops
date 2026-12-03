import { useCallback, useEffect, useState } from "react";
import { Link, useLocation, useNavigate, useParams, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { ActivityTimeline } from "../components/maintenance/ActivityTimeline";
import { timeLabel } from "../lib/presentation";
import type { Incident, IncidentActivity, IncidentAlarm, MaintenanceRecord, Page, User } from "../types";
import "./maintenance-records/maintenance-records.css";

type Tab = "activity" | "reports" | "alarms";
const TAB_VALUES: Tab[] = ["activity", "reports", "alarms"];
const TAB_LABELS: Record<Tab, string> = { activity: "維修歷程", reports: "正式報告", alarms: "相關告警" };
const PAGE_SIZE = 20;

export function MaintenanceDetailPage({ user }: { user: User }) {
  const { incidentId = "" } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const requestedTab = searchParams.get("tab");
  const [tab, setTab] = useState<Tab>(TAB_VALUES.includes(requestedTab as Tab) ? requestedTab as Tab : "activity");
  const [incident, setIncident] = useState<Incident | null>(null);
  const [equipmentName, setEquipmentName] = useState("");
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [activityPage, setActivityPage] = useState(0);
  const [activityPages, setActivityPages] = useState(0);
  const [records, setRecords] = useState<MaintenanceRecord[]>([]);
  const [alarms, setAlarms] = useState<IncidentAlarm[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [error, setError] = useState("");
  const [panelError, setPanelError] = useState("");
  const canContinue = (user.role === "ENGINEER" || user.role === "ADMIN") && incident?.status !== "CLOSED";
  const isViewer = user.role === "VIEWER";
  const returnTo = typeof (location.state as { from?: unknown } | null)?.from === "string"
    ? (location.state as { from: string }).from : "/maintenance";
  const pinnedRecord = searchParams.get("record");

  const load = useCallback(async () => {
    setLoading(true); setError(""); setPanelError("");
    try {
      const loadedIncident = await api.incident(incidentId);
      setIncident(loadedIncident);
      const equipment = await api.lines().catch(() => null);
      const matchingEquipment = equipment?.lines.flatMap((line) => line.equipment).find((item) => item.code === loadedIncident.equipmentCode);
      setEquipmentName(loadedIncident.equipmentName || matchingEquipment?.name || loadedIncident.equipmentCode);
      const latest = await api.incidentActivities(incidentId, 0, PAGE_SIZE, "desc");
      const latestActivities = latest as Page<IncidentActivity>;
      setActivities([...latestActivities.items].sort(activityOrder));
      setActivityPage(0); setActivityPages(latestActivities.totalPages);
    } catch (cause) {
      setError(cause instanceof ApiError && cause.status === 404 ? "找不到這筆維修事件。" : errorText(cause));
    } finally { setLoading(false); }
  }, [incidentId]);

  const loadReportsAndAlarms = useCallback(async () => {
    if (!incident) return;
    setPanelError("");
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
      setRecords(all);
      setAlarms(loadedAlarms as IncidentAlarm[]);
    } catch (cause) { setPanelError(errorText(cause)); }
  }, [incident, incidentId]);

  useEffect(() => { setIncident(null); setActivities([]); setRecords([]); setAlarms([]); void load(); }, [incidentId, load]);
  useEffect(() => { void loadReportsAndAlarms(); }, [loadReportsAndAlarms]);
  useEffect(() => {
    if (requestedTab && TAB_VALUES.includes(requestedTab as Tab)) setTab(requestedTab as Tab);
  }, [requestedTab]);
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

  if (loading && !incident) return <main className="page maintenance-records-page"><LoadingState label="正在載入維修事件…" /></main>;
  if (!incident) return <main className="page maintenance-records-page"><ErrorNotice message={error || "找不到這筆維修事件。"} onRetry={() => void load()} /><Link className="button button-secondary" to={returnTo}>返回維修紀錄</Link></main>;

  return <main className="page maintenance-records-page maintenance-detail-page">
    <Link className="records-back-link" to={returnTo}>返回維修紀錄</Link>
    <header className="detail-heading">
      <div className="detail-heading-main"><span className="detail-incident-no">{incident.incidentNo}</span><h1>{equipmentName}</h1><p>{incident.equipmentCode} <span aria-hidden="true">·</span> {incident.modelCode || "型號未提供"}</p></div>
      <span className={`record-status status-${incident.status.toLowerCase()}`}><span className="record-status-dot" aria-hidden="true" />{incidentStatusLabel(incident.status)}</span>
    </header>
    <dl className="detail-facts">
      <div><dt>事件建立</dt><dd>{timeLabel(incident.openedAt)}</dd></div>
      <div><dt>開始維修</dt><dd>{incident.startedAt ? timeLabel(incident.startedAt) : "尚未開始"}</dd></div>
      {incident.closedAt && <div><dt>結案時間</dt><dd>{timeLabel(incident.closedAt)}</dd></div>}
      {incident.assignedUserName && <div><dt>指派人員</dt><dd>{incident.assignedUserName}</dd></div>}
    </dl>
    {(error || panelError) && <ErrorNotice message={error || panelError} onRetry={() => error ? void load() : void loadReportsAndAlarms()} />}
    <div className="detail-tablist" role="tablist" aria-label="事件詳細資料">
      {TAB_VALUES.map((value) => <button key={value} id={`maintenance-tab-${value}`} type="button" role="tab" aria-selected={tab === value} aria-controls={`maintenance-panel-${value}`} tabIndex={tab === value ? 0 : -1} className={tab === value ? "is-selected" : ""} onClick={() => setTabRoute(value)}>{TAB_LABELS[value]}{value === "reports" && <span>{records.length}</span>}{value === "alarms" && <span>{alarms.length}</span>}</button>)}
    </div>
    <section className="detail-panel" id={`maintenance-panel-${tab}`} role="tabpanel" aria-labelledby={`maintenance-tab-${tab}`}>
      {tab === "activity" && <>
        <div className="detail-panel-heading"><div><h2>維修歷程</h2><p>依時間排序，記錄每次實際更新</p></div><span>{incident.alarmOccurrenceIds.length} 組關聯警報</span></div>
        <ActivityTimeline activities={activities} hasMore={activityPage + 1 < activityPages} loadingMore={loadingOlder} onLoadMore={() => void loadOlder()} recordPath={recordPath} />
      </>}
      {tab === "reports" && <>
        <div className="detail-panel-heading"><div><h2>正式報告</h2><p>每份報告記錄一次維修嘗試</p></div><span>{records.length} 份</span></div>
        {records.length === 0 ? <EmptyState title="尚未建立正式維修報告" detail="工程師確認並儲存後，正式報告會顯示在這裡。" /> : <div className="detail-report-list">{records.map((record) => <article id={`maintenance-record-${record.id}`} className={`detail-report${pinnedRecord === record.id ? " is-pinned" : ""}`} key={record.id}>
          <details open={pinnedRecord === record.id}>
            <summary><span><strong>{record.recordNo}</strong><span className={`report-result result-${record.result.toLowerCase()}`}>{resultLabel(record.result)}</span></span><time dateTime={record.confirmedAt}>{timeLabel(record.confirmedAt)}</time></summary>
            <div className="report-detail-body">
              <dl className="report-meta"><div><dt>確認人員</dt><dd>{record.confirmedBy || "未提供"}</dd></div><div><dt>故障原因</dt><dd>{record.causeStatus === "CONFIRMED" ? record.confirmedCause || "已確認，未提供文字" : "尚未確認"}</dd></div></dl>
              <h3>實際處理</h3><p className="report-copy">{record.actionTaken}</p>
              {record.notes && <><h3>補充紀錄</h3><p className="report-copy">{record.notes}</p></>}
              {(record.startedAt || record.finishedAt || record.downtimeMinutes != null) && <dl className="report-meta"><div><dt>處理起訖</dt><dd>{record.startedAt ? timeLabel(record.startedAt) : "未提供"} – {record.finishedAt ? timeLabel(record.finishedAt) : "未提供"}</dd></div>{record.downtimeMinutes != null && <div><dt>停機時間</dt><dd>{record.downtimeMinutes} 分鐘</dd></div>}</dl>}
              {record.alarmOccurrenceIds?.length ? <div className="report-related-alarms"><h3>關聯警報</h3><div>{record.alarmOccurrenceIds.map((id) => { const alarm = alarms.find((item) => item.occurrenceId === id); return <span key={id}>{alarm ? `${alarm.code} · ${alarm.modelCode}` : `警報 ${id.slice(0, 8)}`}</span>; })}</div></div> : null}
            </div>
          </details>
        </article>)}</div>}
      </>}
      {tab === "alarms" && <>
        <div className="detail-panel-heading"><div><h2>相關告警</h2><p>顯示事件關聯的歷史發生與解除狀態</p></div><span>{alarms.length} 組</span></div>
        {alarms.length === 0 ? <EmptyState title="此事件沒有關聯警報" detail="不會依據其他設備或推測內容補入警報。" /> : <div className="detail-alarm-list">{alarms.map((alarm) => <article className="detail-alarm" key={alarm.occurrenceId}>
          <div className="detail-alarm-main"><span className={`detail-alarm-severity severity-${alarm.severity.toLowerCase()}`}>{alarm.severity === "FAULT" ? "故障" : "警告"}</span><div><h3>{alarm.code} · {alarm.title}</h3><p>{alarm.equipmentCode} <span aria-hidden="true">·</span> {alarm.modelCode}</p></div></div>
          <dl><div><dt>發生</dt><dd>{timeLabel(alarm.raisedAt)}</dd></div><div><dt>解除</dt><dd>{alarm.clearedAt ? timeLabel(alarm.clearedAt) : "尚未解除"}</dd></div><div><dt>目前狀態</dt><dd>{alarm.status === "ACTIVE" ? "作用中" : "已解除"}</dd></div></dl>
        </article>)}</div>}
      </>}
    </section>
    {canContinue && <div className="detail-continue"><Link className="button button-primary" to={`/workspace/${encodeURIComponent(incident.id)}`}>{incident.status === "RESOLVED" ? "返回工作台確認恢復" : "返回工作台繼續維修"}</Link></div>}
    {isViewer && <p className="detail-readonly-note">目前為唯讀檢視。維修紀錄僅能由授權工程師確認。</p>}
  </main>;
}

function activityOrder(a: IncidentActivity, b: IncidentActivity) { return a.occurredAt.localeCompare(b.occurredAt) || a.id.localeCompare(b.id); }
function mergeActivities(current: IncidentActivity[], incoming: IncidentActivity[]) {
  const byId = new Map(current.map((item) => [item.id, item]));
  incoming.forEach((item) => byId.set(item.id, item));
  return [...byId.values()].sort(activityOrder);
}
function incidentStatusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "診斷中", IN_REPAIR: "維修中", RESOLVED: "待結案", CLOSED: "已結案" })[status]; }
function resultLabel(result: MaintenanceRecord["result"]) { return ({ RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" })[result]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入維修資料，請重試。"; }
