import { useCallback, useEffect, useState, type FormEvent } from "react";
import { useSearchParams } from "react-router";
import { api } from "../api";
import { EmptyState, ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { Alarm, Incident, LinesResponse, MaintenanceRecord, User } from "../types";

export function MaintenancePage({ user }: { user: User }) {
  const [search] = useSearchParams();
  const [recordQuery, setRecordQuery] = useState(search.get("record") || "");
  const canWrite = user.role === "ENGINEER" || user.role === "ADMIN";
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [incidents, setIncidents] = useState<Incident[]>([]);
  const [records, setRecords] = useState<MaintenanceRecord[]>([]);
  const [equipmentCode, setEquipmentCode] = useState("");
  const [selectedAlarmIds, setSelectedAlarmIds] = useState<string[]>([]);
  const [selectedIncidentId, setSelectedIncidentId] = useState(search.get("incident") || "");
  const [causeStatus, setCauseStatus] = useState<"CONFIRMED" | "UNCONFIRMED">("UNCONFIRMED");
  const [confirmedCause, setConfirmedCause] = useState("");
  const [actionTaken, setActionTaken] = useState("");
  const [result, setResult] = useState<MaintenanceRecord["result"]>("UNKNOWN");
  const [notes, setNotes] = useState("");
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  const load = useCallback(async () => {
    const outcomes = await Promise.allSettled([api.lines(), api.alarms(), api.incidents(), api.records()]);
    if (outcomes[0].status === "fulfilled") { setLines(outcomes[0].value); if (!equipmentCode) setEquipmentCode(outcomes[0].value.lines[0]?.equipment[0]?.code || ""); }
    if (outcomes[1].status === "fulfilled") setAlarms(outcomes[1].value.items);
    if (outcomes[2].status === "fulfilled") setIncidents(outcomes[2].value.items);
    if (outcomes[3].status === "fulfilled") setRecords(outcomes[3].value.items);
    const failed = outcomes.find((outcome) => outcome.status === "rejected");
    if (failed?.status === "rejected") setError(failed.reason instanceof Error ? failed.reason.message : "無法載入維修資料。");
    else setError("");
    setLoading(false);
  }, []);

  useEffect(() => { void load(); }, [load]);

  useEffect(() => {
    if (loading) return;
    const requested = search.get("incident");
    if (requested && incidents.some((incident) => incident.id === requested)) {
      setSelectedIncidentId(requested);
      document.getElementById("incident-" + requested)?.scrollIntoView({ block: "center" });
    }
  }, [loading, search, incidents]);

  const visibleRecords = records.filter((record) => (record.recordNo + " " + record.equipmentCode + " " + record.actionTaken + " " + (record.confirmedCause || "")).toLowerCase().includes(recordQuery.trim().toLowerCase()));
  const activeAlarms = alarms.filter((alarm) => alarm.equipmentCode === equipmentCode);
  const selectedIncident = incidents.find((item) => item.id === selectedIncidentId);

  const createIncident = async () => {
    if (!canWrite || !equipmentCode || selectedAlarmIds.length === 0) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const created = await api.createIncident({ equipmentCode, alarmOccurrenceIds: selectedAlarmIds });
      setSelectedIncidentId(created.id);
      setNotice(`已建立維修事件 ${created.incidentNo}。`);
      await load();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const submitRecord = async (event: FormEvent) => {
    event.preventDefault();
    if (!canWrite || !selectedIncident) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const record = await api.createRecord({
        equipmentCode: selectedIncident.equipmentCode,
        incidentId: selectedIncident.id,
        alarmOccurrenceIds: selectedIncident.alarmOccurrenceIds,
        causeStatus,
        confirmedCause: causeStatus === "CONFIRMED" ? confirmedCause.trim() : undefined,
        actionTaken: actionTaken.trim(),
        result,
        notes: notes.trim() || undefined,
      });
      setNotice(`已建立維修紀錄 ${record.recordNo}。`);
      setActionTaken(""); setConfirmedCause(""); setNotes(""); setCauseStatus("UNCONFIRMED"); setResult("UNKNOWN");
      await load();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const transition = async (incident: Incident, status: Incident["status"]) => {
    setBusy(true); setError(""); setNotice("");
    try { await api.updateIncident(incident.id, { version: incident.version, status }); setNotice(`${incident.incidentNo} 已更新為「${statusLabel(status)}」。`); await load(); }
    catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入維修事件與紀錄…" /></main>;
  return <main className="page">
    <PageHeading eyebrow="維修流程" title="維修紀錄" detail="新增紀錄：先選設備與警報建立事件，或從下方選既有事件，再填寫實際處理並確認。" action={<button className="button button-secondary" onClick={() => void load()}>更新資料</button>} />
    {error && <ErrorNotice message={error} onRetry={() => void load()} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    <p className="workflow-hint">維修事件彙整一次故障的警報；維修紀錄保存每次處理嘗試。同一事件可有多筆紀錄。</p><div className="maintenance-grid"><section className="section-block card-section"><div className="section-heading"><div><h2>建立維修事件</h2><p>從同一設備選取一組或多組作用中警報</p></div></div>{!canWrite && <p className="role-notice">目前帳號可查看紀錄；建立與更新需工程師權限。</p>}<div className="form-stack"><label className="field-label">設備<select value={equipmentCode} disabled={!canWrite} onChange={(event) => { setEquipmentCode(event.target.value); setSelectedAlarmIds([]); }}><option value="">請選擇設備</option>{lines?.lines.flatMap((line) => line.equipment).map((item) => <option key={item.code} value={item.code}>{item.code} · {item.name}</option>)}</select></label><div className="alarm-pick-list"><span className="field-label">作用中警報</span>{activeAlarms.length === 0 ? <p className="field-help">此設備目前沒有作用中警報。</p> : activeAlarms.map((alarm) => <label className="check-row" key={alarm.occurrenceId}><input type="checkbox" disabled={!canWrite} checked={selectedAlarmIds.includes(alarm.occurrenceId)} onChange={(event) => setSelectedAlarmIds((items) => event.target.checked ? [...items, alarm.occurrenceId] : items.filter((id) => id !== alarm.occurrenceId))} /><span><strong>故障代碼 {alarm.code} · {alarm.title}</strong><small>設備型號 {alarm.modelCode} · {timeLabel(alarm.raisedAt)}</small></span></label>)}</div><button className="button button-primary" disabled={!canWrite || busy || !equipmentCode || selectedAlarmIds.length === 0} onClick={() => void createIncident()}>{busy ? "處理中…" : "建立維修事件"}</button></div></section>
      <section id="record-form" className="section-block card-section"><div className="section-heading"><div><h2>新增維修紀錄</h2><p>需先選取或建立維修事件</p></div></div>{!selectedIncident ? <EmptyState title="尚未選擇維修事件" detail="建立新事件，或從下方事件清單選擇。" /> : <form className="form-stack" onSubmit={(event) => void submitRecord(event)}><div className="selected-incident"><span className="status-indicator" />{selectedIncident.incidentNo} · {selectedIncident.equipmentCode}</div><label className="field-label">原因狀態<select value={causeStatus} disabled={!canWrite} onChange={(event) => setCauseStatus(event.target.value as "CONFIRMED" | "UNCONFIRMED")}><option value="UNCONFIRMED">尚未確認</option><option value="CONFIRMED">工程師已確認</option></select></label>{causeStatus === "CONFIRMED" && <label className="field-label">確認原因<input required value={confirmedCause} onChange={(event) => setConfirmedCause(event.target.value)} placeholder="描述已確認的原因" /></label>}<label className="field-label">維修處理<textarea required minLength={2} value={actionTaken} onChange={(event) => setActionTaken(event.target.value)} rows={3} placeholder="描述實際完成的檢查或處理" /></label><label className="field-label">處理結果<select value={result} onChange={(event) => setResult(event.target.value as MaintenanceRecord["result"])}><option value="UNKNOWN">待確認</option><option value="RESOLVED">已排除</option><option value="PARTIAL">部分完成</option><option value="FAILED">未排除</option></select></label><label className="field-label">備註<textarea value={notes} onChange={(event) => setNotes(event.target.value)} rows={2} /></label><button className="button button-primary" disabled={!canWrite || busy || !actionTaken.trim()}>{busy ? "正在儲存…" : "確認並建立正式紀錄"}</button></form>}</section></div>
    <section className="section-block card-section"><div className="section-heading"><div><h2>維修事件</h2><p>事件狀態不會因警報解除而自動結案</p></div><span className="counter-chip">{incidents.length}</span></div>{incidents.length === 0 ? <EmptyState title="尚無維修事件" /> : <div className="table-wrap"><table><thead><tr><th>維修事件編號（點選填寫紀錄）</th><th>設備</th><th>狀態</th><th>關聯警報</th><th>建立時間</th><th>更新</th></tr></thead><tbody>{incidents.map((incident) => <tr id={"incident-" + incident.id} key={incident.id} className={selectedIncidentId === incident.id ? "selected-row" : ""}><td><button className="table-link" onClick={() => { setSelectedIncidentId(incident.id); document.getElementById("record-form")?.scrollIntoView({ behavior: "smooth", block: "start" }); }}>{incident.incidentNo}</button></td><td>{incident.equipmentCode}</td><td><span className={`status-tag status-${incident.status.toLowerCase()}`}>{statusLabel(incident.status)}</span></td><td>{incident.alarmOccurrenceIds.length} 組</td><td>{timeLabel(incident.openedAt)}</td><td><select aria-label={`${incident.incidentNo} 更新狀態`} disabled={!canWrite || busy || incident.status === "CLOSED"} value={incident.status} onChange={(event) => void transition(incident, event.target.value as Incident["status"])}>{validNext(incident.status).map((status) => <option key={status} value={status}>{statusLabel(status)}</option>)}</select></td></tr>)}</tbody></table></div>}</section>
    <section className="section-block card-section"><div className="section-heading"><div><h2>已確認維修紀錄</h2><p>可供後續診斷查詢的處理經驗</p></div><span className="counter-chip">{visibleRecords.length} / {records.length}</span></div><label className="field-label record-search">搜尋維修紀錄<input type="search" value={recordQuery} onChange={(event) => setRecordQuery(event.target.value)} placeholder="輸入紀錄編號、設備代碼或處理內容" /></label>{visibleRecords.length === 0 ? <EmptyState title={recordQuery ? "找不到符合的維修紀錄" : "尚無維修紀錄"} detail={recordQuery ? "請確認編號，或清除搜尋條件查看全部紀錄。" : "先選擇維修事件，再填寫並確認處理結果。"} /> : <div className="table-wrap"><table><thead><tr><th>紀錄編號</th><th>設備</th><th>原因狀態</th><th>實際處理</th><th>處理結果</th><th>確認時間</th></tr></thead><tbody>{visibleRecords.map((record) => <tr key={record.id}><td>{record.recordNo}</td><td>設備 {record.equipmentCode}</td><td>{record.causeStatus === "CONFIRMED" ? record.confirmedCause : "尚未確認"}</td><td>{record.actionTaken}</td><td>{resultLabel(record.result)}</td><td>{timeLabel(record.confirmedAt)}</td></tr>)}</tbody></table></div>}</section>
  </main>;
}

function statusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "診斷中", IN_REPAIR: "維修中", RESOLVED: "已排除", CLOSED: "已結案" })[status]; }
function resultLabel(result: MaintenanceRecord["result"]) { return ({ RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" })[result]; }
function validNext(status: Incident["status"]): Incident["status"][] { return status === "OPEN" ? ["OPEN", "DIAGNOSING"] : status === "DIAGNOSING" ? ["DIAGNOSING", "IN_REPAIR"] : status === "IN_REPAIR" ? ["IN_REPAIR", "RESOLVED"] : status === "RESOLVED" ? ["RESOLVED", "IN_REPAIR", "CLOSED"] : ["CLOSED"]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法完成操作，請稍後再試。"; }
