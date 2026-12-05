import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { Icon } from "../components/Icon";
import { timeLabel } from "../lib/presentation";
import type { Incident, IncidentStatusGroup, IncidentSummary, IncidentSummaryCounts, Page, User } from "../types";

type StatusGroup = IncidentStatusGroup;

const PAGE_SIZE = 20;
const STATUS_OPTIONS: Array<{ value: StatusGroup; label: string }> = [
  { value: "ALL", label: "全部" }, { value: "ACTIVE", label: "處理中" },
  { value: "PENDING_CLOSE", label: "待交付" }, { value: "CLOSED", label: "已結案" },
];

export function MaintenancePage({ user }: { user: User }) {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const [query, setQuery] = useState(searchParams.get("q") || "");
  const [debouncedQuery, setDebouncedQuery] = useState(searchParams.get("q") || "");
  const [status, setStatus] = useState<StatusGroup>(() => validStatus(searchParams.get("status")));
  const [equipmentCode, setEquipmentCode] = useState(searchParams.get("equipmentCode") || "");
  const [page, setPage] = useState(() => validPage(searchParams.get("page")));
  const [items, setItems] = useState<IncidentSummary[]>([]);
  const [pendingReports, setPendingReports] = useState<import("../types").PendingEquipmentReport[]>([]);
  const [pendingError,setPendingError] = useState(false);
  const [counts, setCounts] = useState<IncidentSummaryCounts>({ active: 0, pendingClose: 0, closed: 0 });
  const [equipment, setEquipment] = useState<Array<{ code: string; name: string }>>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [loading, setLoading] = useState(true);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState("");
  const [updatedAt, setUpdatedAt] = useState<string | null>(null);
  const [resolving, setResolving] = useState(false);
  const resolvingRef = useRef(false);
  const loadSequence = useRef(0);
  const [resolveAttempt, setResolveAttempt] = useState(0);
  const mine = searchParams.get("mine") === "1" || searchParams.get("mine") === "true";
  const maxPage = Math.max(0, totalPages - 1);
  const scopeKey = mine ? "mine" : "all";
  const previousScope = useRef(scopeKey);
  useEffect(()=>{if(previousScope.current!==scopeKey){previousScope.current=scopeKey;setQuery(searchParams.get("q")||"");setDebouncedQuery(searchParams.get("q")||"");setEquipmentCode(searchParams.get("equipmentCode")||"");setStatus(validStatus(searchParams.get("status")));setPage(validPage(searchParams.get("page")));setItems([]);setUpdatedAt(null);}},[scopeKey,searchParams]);
  const returnToList = useMemo(() => {
    const params = new URLSearchParams({ page: String(page), status, sort: "updatedDesc" });
    if (mine) params.set("mine", "1");
    if (equipmentCode) params.set("equipmentCode", equipmentCode);
    if (debouncedQuery) params.set("q", debouncedQuery);
    return `/maintenance?${params.toString()}`;
  }, [page, status, equipmentCode, debouncedQuery, mine]);

  useEffect(() => {
    const timer = window.setTimeout(() => {
      setDebouncedQuery(query.trim().slice(0, 120));
      if (query !== debouncedQuery) setPage(0);
    }, 300);
    return () => window.clearTimeout(timer);
  }, [query, debouncedQuery]);

  const load = useCallback(async (background = false) => {
    const sequence = ++loadSequence.current;
    if (background) setRefreshing(true); else setLoading(true);
    try {
      const [pageResult, countResult] = await Promise.all([
        api.searchIncidents({ page, size: PAGE_SIZE, equipmentCode: equipmentCode || undefined, statusGroup: status, q: debouncedQuery || undefined, sort: "updatedDesc", mine }),
        api.incidentSummaryCounts(mine),
      ]);
      const result = pageResult as Page<IncidentSummary>;
      if (sequence !== loadSequence.current) return;
      setItems(result.items);
      setTotalElements(result.totalElements);
      setTotalPages(result.totalPages);
      setCounts(countResult);
      setUpdatedAt(new Date().toISOString());
      setError("");
      if (result.totalPages > 0 && page >= result.totalPages) setPage(result.totalPages - 1);
    } catch (cause) {
      if (sequence === loadSequence.current) setError(cause instanceof Error ? cause.message : "無法載入維修事件。");
    } finally {
      if (sequence === loadSequence.current) { setLoading(false); setRefreshing(false); }
    }
  }, [page, equipmentCode, status, debouncedQuery, mine]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => {
    if (user.role !== "OPERATOR" || !mine) return;
    let alive = true;
    const refresh = () => { void api.pendingReports().then(rows => { if (alive) {setPendingReports(rows);setPendingError(false);} }).catch(() => {if(alive)setPendingError(true);}); };
    refresh(); const timer = window.setInterval(refresh, 15000);
    return () => { alive = false; window.clearInterval(timer); };
  }, [user.role, mine]);
  useEffect(() => {
    let active = true;
    api.lines().then((lines) => {
      if (active) setEquipment(lines.lines.flatMap((line) => line.equipment.map((item) => ({ code: item.code, name: item.name }))));
    }).catch(() => undefined);
    return () => { active = false; };
  }, []);
  useEffect(() => {
    const timer = window.setInterval(() => { if (document.visibilityState === "visible") void load(true); }, 5000);
    return () => window.clearInterval(timer);
  }, [load]);

  useEffect(() => {
    const incident = searchParams.get("incident");
    const record = searchParams.get("record");
    if ((!incident && !record) || resolvingRef.current) return;
    let active = true;
    resolvingRef.current = true;
    setResolving(true);
    api.resolveMaintenance(record ? { record } : { incident: incident || undefined })
      .then((target) => {
        if (!active) return;
        const queryString = target.recordId ? `?tab=reports&record=${encodeURIComponent(target.recordId)}` : "";
        navigate(`/maintenance/${encodeURIComponent(target.incidentId)}${queryString}`, { replace: true, state: { from: "/maintenance" } });
      })
      .catch((cause) => { if (active) setError(cause instanceof ApiError && cause.status === 404 ? "找不到指定的事件或正式紀錄。" : errorText(cause)); })
      .finally(() => { resolvingRef.current = false; if (active) setResolving(false); });
    return () => { active = false; resolvingRef.current = false; };
  }, [searchParams, navigate, resolveAttempt]);

  const activeFilterLabel = useMemo(() => STATUS_OPTIONS.find((option) => option.value === status)?.label || "全部", [status]);
  const chooseStatus = (value: StatusGroup) => { setStatus(value); setPage(0); };

  if (loading && items.length === 0) return <main className={`page maintenance-records-page ${mine ? "my-requests-view" : "records-directory-view"}`}><LoadingState label="正在載入維修事件…" /></main>;
  return <main className={`page maintenance-records-page fluid-records ${mine?"fluid-my-requests":"fluid-record-directory"}`}>
    <header className="records-heading">
      <div><h1>{mine ? "我的報修" : "維修紀錄"}</h1><p>{mine ? "查看你提出或追加現場觀察的維修事件進度。" : "查閱可讀維修事件、歷程與正式報告。"}</p></div>
      <button type="button" className="button button-secondary records-refresh" onClick={() => void load(true)} disabled={refreshing} aria-label="更新維修事件">
        <Icon name="refresh" size={17} className={refreshing ? "records-refresh-icon is-refreshing" : "records-refresh-icon"} />{refreshing ? "更新中…" : "更新"}
      </button>
    </header>
    {user.role==="OPERATOR"&&<div className="records-scope-toggle"><Link className={mine?"is-selected":""} to="/maintenance?mine=1">我的報修</Link><Link className={!mine?"is-selected":""} to="/maintenance">歷史查詢</Link></div>}
    {mine&&pendingError&&<ErrorNotice message="待核對回報資料暫時不可用。"/>}

    {user.role === "OPERATOR" && mine && pendingReports.length > 0 && <section className="section-block card-section"><h2>等待工程師核對的回報</h2>{pendingReports.map(item => <article className="engineer-task-row" key={item.id}><div><strong>{item.equipmentCode}</strong><p>{item.description || "設備異常回報"}</p><small>{timeLabel(item.reportedAt)}</small></div>{item.resolvedIncidentId ? <Link to={`/maintenance/${item.resolvedIncidentId}`}>已歸屬 · 查看進度</Link> : <span>已保存，待工程師核對</span>}</article>)}</section>}
    <section className="records-counts" aria-label="事件狀態統計">
      <button type="button" className={`records-count${status === "ACTIVE" ? " is-active" : ""}`} aria-pressed={status === "ACTIVE"} onClick={() => chooseStatus("ACTIVE")}><span>進行中</span><strong>{error||!updatedAt?"—":counts.active}</strong></button>
      <button type="button" className={`records-count${status === "PENDING_CLOSE" ? " is-active" : ""}`} aria-pressed={status === "PENDING_CLOSE"} onClick={() => chooseStatus("PENDING_CLOSE")}><span>待交付</span><strong>{error||!updatedAt?"—":counts.pendingClose}</strong></button>
      <button type="button" className={`records-count${status === "CLOSED" ? " is-active" : ""}`} aria-pressed={status === "CLOSED"} onClick={() => chooseStatus("CLOSED")}><span>已結案</span><strong>{error||!updatedAt?"—":counts.closed}</strong></button>
    </section>

    <section className="records-filters" aria-label="搜尋與篩選">
      <label className="records-search"><span className="records-search-icon" aria-hidden="true" /><span className="visually-hidden">搜尋事件、設備、紀錄編號或處理內容</span>
        <input type="search" maxLength={120} value={query} onChange={(event) => setQuery(event.target.value)} placeholder="搜尋設備、INC、MR、處理內容" />
        {query && <button type="button" className="records-clear-search" onClick={() => setQuery("")} aria-label="清除搜尋">清除</button>}
      </label>
      <div className="records-filter-row">
        <div className="records-tabs" role="group" aria-label="事件狀態">
          {STATUS_OPTIONS.map((option) => <button type="button" key={option.value} aria-pressed={status === option.value} className={status === option.value ? "is-selected" : ""} onClick={() => chooseStatus(option.value)}>{option.label}</button>)}
        </div>
        <label className="records-equipment-filter"><span>設備</span><select value={equipmentCode} onChange={(event) => { setEquipmentCode(event.target.value); setPage(0); }}><option value="">全部設備</option>{equipment.map((item) => <option key={item.code} value={item.code}>{item.code} · {item.name}</option>)}</select></label>
        <span className="records-sort-label">最近更新優先</span>
      </div>
    </section>

    {error && <ErrorNotice message={error} onRetry={() => searchParams.has("incident") || searchParams.has("record") ? setResolveAttempt((value) => value + 1) : void load()} />}
    {resolving && <div className="records-resolving" role="status"><LoadingState label="正在開啟指定維修紀錄…" /></div>}
    {!error && !resolving && items.length === 0 && <div className="records-no-results"><EmptyState title={debouncedQuery || equipmentCode || status !== "ALL" ? "找不到符合的維修事件" : mine ? "目前沒有你的報修" : "目前尚無維修事件"} detail={debouncedQuery || equipmentCode || status !== "ALL" ? "調整搜尋條件，或清除篩選查看全部事件。" : mine ? "你提出或追加觀察的維修事件會顯示在這裡。" : "報修與維修事件會顯示在這裡。"} />{(debouncedQuery || equipmentCode || status !== "ALL") && <button type="button" className="button button-secondary records-clear-all" onClick={() => { setQuery(""); setDebouncedQuery(""); setEquipmentCode(""); setStatus("ALL"); setPage(0); }}>清除篩選</button>}</div>}

    {items.length > 0 && <>
      <div className="records-list-meta"><span>{activeFilterLabel} · 共 {totalElements.toLocaleString("zh-TW")} 筆</span>{updatedAt && <span>{refreshing ? "正在更新" : `更新於 ${timeLabel(updatedAt)}`}</span>}</div>
      {!mine && <div className="records-table-wrap" aria-busy={refreshing}><table className="records-table"><thead><tr><th>設備／案件</th><th>狀態</th><th>負責人</th><th>最新紀錄</th><th>更新時間</th><th>明細</th></tr></thead><tbody>{items.map(incident => <tr key={incident.id}><td><strong>{incident.equipmentName || incident.equipmentCode}</strong><small>{incident.equipmentCode} · {incident.incidentNo}</small></td><td><span className={`record-status status-${incident.status.toLowerCase()}`}>{incidentStatusLabel(incident.status)}</span></td><td>{incident.assignedUserName || "未指派"}</td><td>{incident.latestActivity?.summary || "尚無工作紀錄"}</td><td>{timeLabel(incident.updatedAt)}</td><td><Link className="text-link" to={`/maintenance/${encodeURIComponent(incident.id)}`} state={{ from: returnToList }}>查看明細</Link></td></tr>)}</tbody></table></div>}
      {mine&&<section className="fluid-request-list" aria-label="我的報修清單">{items.map(incident=><Link key={incident.id} className="fluid-request-row" to={`/maintenance/${encodeURIComponent(incident.id)}`} state={{from:returnToList}}><div><small>{incident.equipmentCode} · {incident.incidentNo}</small><h2>{incident.equipmentName||incident.equipmentCode}</h2><p>{incident.assignedUserName?`維修人員：${incident.assignedUserName}`:incident.status==="OPEN"?"等待工程師接手":"維修人員未提供"}</p><span className={`record-status status-${incident.status.toLowerCase()}`}>{incidentStatusLabel(incident.status)}</span><small>更新於 {timeLabel(incident.updatedAt)}</small></div><span className="fluid-request-next">查看進度 →</span></Link>)}</section>}
      {!mine&&<section className="records-list records-list-mobile" aria-label="維修事件清單" aria-busy={refreshing}>
        {items.map((incident) => <Link className="record-incident-card" key={incident.id} to={`/maintenance/${encodeURIComponent(incident.id)}`} state={{ from: returnToList }}>
          <div className="record-card-top"><span className="record-incident-number">{incident.incidentNo}</span><span className={`record-status status-${incident.status.toLowerCase()}`}><span aria-hidden="true" className="record-status-dot" />{incidentStatusLabel(incident.status)}</span></div>
          <h2>{incident.equipmentName || incident.equipmentCode}</h2>
          <p className="record-equipment-line">{incident.equipmentCode} <span aria-hidden="true">·</span> {incident.modelCode || "型號未提供"}</p>
          <div className="record-alarm-preview" aria-label={incident.alarmCount ? `關聯警報 ${incident.alarmCount} 組` : "未關聯警報"}>
            {incident.alarmPreview.slice(0, 2).map((alarm) => <span className={`record-alarm-chip severity-${alarm.severity.toLowerCase()}`} key={`${alarm.code}:${alarm.title}`}>{alarm.code}</span>)}
            {incident.alarmCount > incident.alarmPreview.length && <span className="record-alarm-more">另有 {incident.alarmCount - incident.alarmPreview.length} 組</span>}
            {incident.alarmCount === 0 && <span className="record-alarm-none">未關聯警報</span>}
          </div>
          <p className="record-latest-activity">{incident.latestActivity ? <><span>{activityKindLabel(incident.latestActivity.kind)}</span>：{incident.latestActivity.summary}</> : "尚無工作紀錄"}</p>
          <div className="record-card-footer"><span>{incident.activityCount} 筆歷程 <i aria-hidden="true">·</i> {incident.recordCount} 份正式報告</span><time dateTime={incident.updatedAt}>{timeLabel(incident.updatedAt)}</time></div>
        </Link>)}
      </section>}
      {totalPages > 1 && <nav className="records-pagination" aria-label="維修事件分頁">
        <button type="button" className="button button-secondary" onClick={() => setPage((value) => Math.max(0, value - 1))} disabled={page === 0}>上一頁</button>
        <span>第 {page + 1} / {totalPages} 頁</span>
        <button type="button" className="button button-secondary" onClick={() => setPage((value) => Math.min(maxPage, value + 1))} disabled={page >= maxPage}>下一頁</button>
      </nav>}
    </>}
  </main>;
}

function validStatus(value: string | null): StatusGroup { return value && STATUS_OPTIONS.some((item) => item.value === value) ? value as StatusGroup : "ALL"; }
function validPage(value: string | null): number { const page = Number(value); return Number.isSafeInteger(page) && page >= 0 ? page : 0; }

export function incidentStatusLabel(status: Incident["status"]): string {
  return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[status];
}
export function activityKindLabel(kind: string): string {
  return ({ NOTE: "工作紀錄", CHECK_RESULT: "排查結果", AI_DIAGNOSIS: "AI 建議", STATE_CHANGE: "狀態更新", ALARM_LINK: "關聯警報", RECORD_CONFIRMED: "正式報告", REPORT_REQUESTED: "報修／現場觀察", DELIVERY_VERIFIED: "交付確認", CONTROL_ACTION: "設備控制" } as Record<string, string>)[kind] || "事件更新";
}
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法載入指定的維修資料，請重試。"; }
