import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate, useParams, useSearchParams } from "react-router";
import { api, ApiError, openMonitoringStream } from "../api";
import { AlarmPill, StatePill } from "../components/StatePill";
import { EmptyState, ErrorNotice, LoadingState } from "../components/LoadingState";
import { Icon } from "../components/Icon";
import { metricLabel, metricUnit, timeLabel } from "../lib/presentation";
import type { Alarm, ChatReply, EquipmentDetails, Incident, IncidentActivity, KnowledgeDocument, LinesResponse, MaintenanceRecord, User } from "../types";
import { addPending, clearPending, listPending, type PendingWorkspaceEvent } from "../lib/workspaceOutbox";

const activeStatuses = new Set<Incident["status"]>(["OPEN", "DIAGNOSING", "IN_REPAIR", "RESOLVED"]);
type WorkspaceProps = { user: User };

export function WorkspaceHomePage({ user }: WorkspaceProps) {
  const navigate = useNavigate();
  const [search] = useSearchParams();
  const startTarget = search.get("equipment") || "";
  const startDialogRef = useRef<HTMLElement>(null);
  const handledStartTarget = useRef("");
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [incidents, setIncidents] = useState<Incident[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [startChoice, setStartChoice] = useState<{ code: string; alarms: Alarm[] } | null>(null);
  const [selectedAlarmIds, setSelectedAlarmIds] = useState<string[]>([]);
  const canWrite = user.role !== "VIEWER";
  const load = useCallback(async () => {
    const results = await Promise.allSettled([api.lines(), api.incidents()]);
    if (results[0].status === "fulfilled") setLines(results[0].value);
    if (results[1].status === "fulfilled") setIncidents(results[1].value.items);
    const failure = results.find((item) => item.status === "rejected");
    setError(failure?.status === "rejected" ? errorText(failure.reason) : "");
    setLoading(false);
  }, []);
  useEffect(() => { void load(); const close = openMonitoringStream(() => void load(), () => undefined); return close; }, [load]);
  useEffect(() => { if (startChoice) startDialogRef.current?.querySelector<HTMLElement>("button, input")?.focus(); }, [startChoice]);
  useEffect(() => {
    if (loading || !startTarget || !canWrite || handledStartTarget.current === startTarget) return;
    handledStartTarget.current = startTarget;
    const existing = incidents.filter((item) => item.equipmentCode === startTarget && activeStatuses.has(item.status));
    if (existing.length === 1) navigate(`/workspace/${existing[0].id}`);
    else if (existing.length === 0) void (async () => {
      try { const current = await api.equipment(startTarget); setStartChoice({ code: startTarget, alarms: current.activeAlarms }); setSelectedAlarmIds(current.activeAlarms.map((alarm) => alarm.occurrenceId)); }
      catch (cause) { setError(errorText(cause)); }
    })();
  }, [loading, startTarget, canWrite, incidents, navigate]);

  const equipment = lines?.lines.flatMap((line) => line.equipment) ?? [];
  const inProgress = incidents.filter((incident) => activeStatuses.has(incident.status));
  const unresolvedByEquipment = new Map<string, Incident[]>();
  inProgress.forEach((incident) => unresolvedByEquipment.set(incident.equipmentCode, [...(unresolvedByEquipment.get(incident.equipmentCode) ?? []), incident]));
  const pendingEquipment = equipment.filter((item) => item.activeAlarmCount > 0 || item.stale || item.operatingState === "OFFLINE").sort((a, b) => severityRank(a.alarmLevel) - severityRank(b.alarmLevel) || a.code.localeCompare(b.code));
  const today = new Intl.DateTimeFormat("en-CA", { timeZone: "Asia/Taipei", year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date());
  const closedToday = incidents.filter((item) => item.status === "CLOSED" && (item.closedAt || "").slice(0, 10) === today).length;

  const prepareStart = async (code: string) => {
    if (!canWrite || busy) return;
    setBusy(true); setError("");
    try {
      const current = await api.equipment(code);
      setStartChoice({ code, alarms: current.activeAlarms });
      setSelectedAlarmIds(current.activeAlarms.map((alarm) => alarm.occurrenceId));
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const confirmStart = async () => {
    if (!startChoice || !canWrite || busy) return;
    setBusy(true); setError("");
    try {
      const incident = await api.createIncident({ equipmentCode: startChoice.code, alarmOccurrenceIds: selectedAlarmIds });
      const diagnosing = await api.updateIncident(incident.id, { version: incident.version, status: "DIAGNOSING" });
      navigate(`/workspace/${diagnosing.id}`);
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入現場任務…" /></main>;
  return <main className="page workspace-home">
    <header className="workspace-heading"><div><h1>現場工作台</h1><p>查看進行中的維修與待處理設備</p></div><Link className="button button-secondary" to="/monitoring">查看產線設備</Link></header>
    {error && <ErrorNotice message={error} onRetry={() => void load()} />}
    <section className="workspace-summary" aria-label="今日工作摘要"><div><span>進行中維修</span><strong>{inProgress.length}</strong></div><div><span>待處理設備</span><strong>{pendingEquipment.length}</strong></div><div><span>今日已結案</span><strong>{closedToday}</strong></div></section>
    <section className="workspace-section"><div className="workspace-section-title"><h2>進行中的維修</h2><Link to="/maintenance">查看歷史紀錄</Link></div>
      {inProgress.length === 0 ? <EmptyState title="目前沒有進行中的維修" detail={canWrite ? "從待處理設備選擇一台開始檢查。" : "工程師開始維修後，相關任務會顯示在這裡。"} /> : <div className="incident-cards">{inProgress.map((incident) => <IncidentCard key={incident.id} incident={incident} equipment={equipment.find((item) => item.code === incident.equipmentCode)?.name} onClick={() => navigate(`/workspace/${incident.id}`)} />)}</div>}
    </section>
    <section className="workspace-section"><div className="workspace-section-title"><h2>待處理設備</h2><span>{pendingEquipment.length} 台</span></div>
      {pendingEquipment.length === 0 ? <EmptyState title="目前沒有待處理設備" detail="設備狀態與警報會在此即時更新。" /> : <div className="pending-equipment-list">{pendingEquipment.map((item) => {
        const incidentsForItem = unresolvedByEquipment.get(item.code) ?? [];
        return <article className="pending-equipment-row" key={item.code}><div className="pending-copy"><div className="equipment-overline">{item.lineCode} · {item.code}</div><strong>{item.name}</strong><div className="equipment-tags"><StatePill state={item.operatingState} stale={item.stale} /><AlarmPill level={item.alarmLevel} /><span>{item.activeAlarmCount} 組作用中警報</span></div></div><div className="pending-actions">{incidentsForItem.length === 1 ? <button className="button button-primary" onClick={() => navigate(`/workspace/${incidentsForItem[0].id}`)}>繼續維修</button> : incidentsForItem.length > 1 ? incidentsForItem.map((incident) => <button className="button button-secondary" key={incident.id} onClick={() => navigate(`/workspace/${incident.id}`)}>{incident.incidentNo} · 接續</button>) : canWrite ? <button className="button button-primary" disabled={busy} onClick={() => void prepareStart(item.code)}>{busy ? "讀取告警…" : "開始維修"}</button> : <Link className="button button-secondary" to={`/equipment/${encodeURIComponent(item.code)}`}>查看設備</Link>}</div></article>;
      })}</div>}
    </section>
    {startChoice && <div className="workspace-dialog-backdrop" onMouseDown={(event) => { if (event.target === event.currentTarget) setStartChoice(null); }}><section ref={startDialogRef} className="workspace-dialog" role="dialog" aria-modal="true" aria-labelledby="start-title" onKeyDown={(event) => { if (event.key === "Escape") setStartChoice(null); if (event.key === "Tab") { const items = [...(event.currentTarget.querySelectorAll<HTMLElement>('button:not(:disabled), input:not(:disabled)'))]; const first = items[0], last = items[items.length - 1]; if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus(); } else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus(); } } }}><div className="workspace-dialog-header"><h2 id="start-title">開始維修</h2><button className="icon-button" aria-label="關閉" onClick={() => setStartChoice(null)}><Icon name="close" size={19} /></button></div><p>設備 {startChoice.code} · 請確認要關聯至本次維修的作用中告警。</p>{startChoice.alarms.length === 0 ? <p className="field-help">目前沒有作用中告警。仍可建立無告警維修事件。</p> : <div className="start-alarm-list">{startChoice.alarms.map((alarm) => <label key={alarm.occurrenceId}><input type="checkbox" checked={selectedAlarmIds.includes(alarm.occurrenceId)} onChange={(event) => setSelectedAlarmIds((current) => event.target.checked ? [...current, alarm.occurrenceId] : current.filter((id) => id !== alarm.occurrenceId))} /><span><strong>{alarm.code} · {alarm.title}</strong><small>{alarm.modelCode} · {timeLabel(alarm.raisedAt)}</small></span></label>)}</div>}<div className="workspace-dialog-actions"><button className="button button-secondary" onClick={() => setStartChoice(null)}>取消</button><button className="button button-primary" disabled={busy} onClick={() => void confirmStart()}>{busy ? "正在建立…" : "確認並進入排查"}</button></div></section></div>}
  </main>;
}

function IncidentCard({ incident, equipment, onClick }: { incident: Incident; equipment?: string; onClick: () => void }) {
  return <button className="incident-card" onClick={onClick}><div className="incident-card-main"><span className="equipment-overline">{incident.equipmentCode}{equipment ? ` · ${equipment}` : ""}</span><strong>{incident.incidentNo}</strong><span>{incident.alarmOccurrenceIds.length} 組關聯警報 · {statusLabel(incident.status)}</span></div><div className="incident-card-side"><span>{incident.startedAt ? `開始於 ${timeLabel(incident.startedAt)}` : `建立於 ${timeLabel(incident.openedAt)}`}</span><span>開啟工作台　<Icon name="chevron" size={17} /></span></div></button>;
}

type TabId = "checklist" | "timeline" | "documents";
type Diagnosis = { messageId: string; reply: ChatReply };
export function WorkspacePage({ user }: WorkspaceProps) {
  const { incidentId = "" } = useParams();
  const recorder = useRef<MediaRecorder | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const audioChunks = useRef<BlobPart[]>([]);
  const [incident, setIncident] = useState<Incident | null>(null);
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [equipmentCode, setEquipmentCode] = useState("");
  const [equipmentDetails, setEquipmentDetails] = useState<EquipmentDetails | null>(null);
  const [alarms, setAlarms] = useState<Alarm[]>([]);
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [pendingEvents, setPendingEvents] = useState<PendingWorkspaceEvent[]>([]);
  const [documents, setDocuments] = useState<KnowledgeDocument[]>([]);
  const [records, setRecords] = useState<MaintenanceRecord[]>([]);
  const [diagnosis, setDiagnosis] = useState<Diagnosis | null>(null);
  const [tab, setTab] = useState<TabId>("checklist");
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [note, setNote] = useState("");
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [offline, setOffline] = useState(!navigator.onLine);
  const canWrite = user.role !== "VIEWER";

  const refresh = useCallback(async () => {
    const results = await Promise.allSettled([api.incident(incidentId), api.incidentActivities(incidentId), api.lines(), api.records()]);
    if (results[0].status === "rejected") { setError(errorText(results[0].reason)); setLoading(false); return; }
    const loadedIncident = results[0].value;
    setIncident(loadedIncident); setEquipmentCode(loadedIncident.equipmentCode);
    if (results[1].status === "fulfilled") setActivities(results[1].value.items);
    if (results[2].status === "fulfilled") setLines(results[2].value);
    if (results[3].status === "fulfilled") setRecords(results[3].value.items.filter((record) => record.incidentId === incidentId));
    const details = await Promise.allSettled([api.equipment(loadedIncident.equipmentCode), api.knowledge.documents()]);
    if (details[0].status === "fulfilled") { setEquipmentDetails(details[0].value); setAlarms(details[0].value.activeAlarms); }
    if (details[1].status === "fulfilled") setDocuments(details[1].value.items);
    setError(""); setLoading(false);
  }, [incidentId]);

  useEffect(() => {
    void refresh();
    const close = openMonitoringStream(() => void refresh(), () => undefined);
    const sync = () => { setOffline(!navigator.onLine); if (navigator.onLine) void replayOutbox(); };
    const focus = () => { if (document.visibilityState === "visible") void refresh(); };
    window.addEventListener("online", sync); window.addEventListener("offline", sync); document.addEventListener("visibilitychange", focus);
    return () => { close(); window.removeEventListener("online", sync); window.removeEventListener("offline", sync); document.removeEventListener("visibilitychange", focus); streamRef.current?.getTracks().forEach((track) => track.stop()); };
  }, [refresh]);

  useEffect(() => {
    void api.chat.sessions().then(async (page) => {
      const related = page.items.filter((session) => session.incidentId === incidentId).sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
      for (const session of related) {
        const history = await api.chat.messages(session.id);
        const last = [...history.items].reverse().find((message) => message.role === "ASSISTANT" && message.structuredResult?.type === "DIAGNOSIS");
        if (last?.structuredResult) {
          setDiagnosis({ messageId: last.id, reply: { messageId: last.id, sessionId: session.id, result: last.structuredResult, sources: last.sourceRefs ?? [], toolTrace: last.toolTrace ?? [] } });
          break;
        }
      }
    }).catch(() => undefined);
  }, [incidentId]);

  const updateOutbox = async () => setPendingEvents(await listPending(user.id, incidentId));
  useEffect(() => { void updateOutbox(); }, [user.id, incidentId]);

  const replayOutbox = async () => {
    const pending = await listPending(user.id, incidentId);
    for (const item of pending) {
      try { await api.createIncidentActivity(incidentId, item); await clearPending(item.id); }
      catch (cause) { if (cause instanceof ApiError && [401, 403, 409].includes(cause.status)) break; }
    }
    await updateOutbox();
    if (pending.length) await refresh();
  };
  useEffect(() => { if (!offline && incident) void replayOutbox(); }, [offline, incident?.id]);

  const pushActivity = async (kind: "NOTE" | "CHECK_RESULT", payload: Record<string, unknown>) => {
    if (!incident || !canWrite || incident.status === "CLOSED") return;
    const item: PendingWorkspaceEvent = { id: crypto.randomUUID(), incidentId, kind, payload, clientEventId: crypto.randomUUID(), userId: user.id, createdAt: new Date().toISOString() };
    if (!navigator.onLine) {
      try { await addPending(item); setNotice("已保存在此裝置，連線後會重新同步。"); }
      catch { setError("此裝置暫存空間不足；請先複製紀錄文字，恢復連線後再送出。"); }
      await updateOutbox();
      return;
    }
    setBusy(true); setError(""); setNotice("");
    try { await api.createIncidentActivity(incidentId, item); setNotice("紀錄已同步至維修事件。"); await refresh(); }
    catch (cause) {
      if (!(cause instanceof ApiError) || cause.status >= 500) {
        try { await addPending(item); setNotice("伺服器連線中斷，紀錄已暫存在此裝置。"); await updateOutbox(); }
        catch { setError("紀錄未能送達且裝置暫存空間已滿，請複製內容並重試。"); }
      } else setError(errorText(cause));
    } finally { setBusy(false); }
  };

  const requestDiagnosis = async () => {
    if (!canWrite || !incident || offline) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const session = await api.chat.createSession({ incidentId, equipmentCode, alarmOccurrenceIds: alarms.map((item) => item.occurrenceId) });
      const reply = await api.chat.send(session.id, { text: "請依目前案件的設備、關聯告警、即時狀態與可用來源，提供維修排查建議。請指出限制，不要假設根因已確認。", equipmentCode, alarmOccurrenceIds: alarms.map((item) => item.occurrenceId) });
      if (reply.result.type !== "DIAGNOSIS") { setError(reply.result.text || "目前沒有可用的診斷排查清單；仍可繼續記錄現場觀察。"); return; }
      setDiagnosis({ messageId: reply.messageId, reply });
      setNotice("AI 排查建議已載入，請由工程師逐項判斷。");
      await refresh();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const startRecording = async () => {
    if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) { setError("此瀏覽器不支援錄音，請使用文字紀錄。"); return; }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true }); streamRef.current = stream;
      const mime = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4", "audio/aac"].find((type) => MediaRecorder.isTypeSupported(type));
      const media = new MediaRecorder(stream, mime ? { mimeType: mime } : undefined); recorder.current = media; audioChunks.current = [];
      media.ondataavailable = (event) => { if (event.data.size) audioChunks.current.push(event.data); };
      media.start(); setRecording(true); setError("");
      window.setTimeout(() => { if (media.state === "recording") media.stop(); }, 60_000);
    } catch { setError("未取得麥克風權限；可改用文字紀錄。"); }
  };
  const stopRecording = async () => {
    const media = recorder.current; if (!media) return;
    if (media.state === "recording") media.stop(); setRecording(false); streamRef.current?.getTracks().forEach((track) => track.stop());
    await new Promise<void>((resolve) => { media.onstop = () => resolve(); });
    const blob = new Blob(audioChunks.current, { type: media.mimeType || "audio/webm" });
    if (blob.size > 10 * 1024 * 1024) { setError("錄音超過 10 MiB，請縮短後重新錄製。"); return; }
    if (!blob.size) { setError("沒有錄到音訊，請重試或改用文字紀錄。"); return; }
    setTranscribing(true);
    try { const response = await api.transcribe(blob); setNote((value) => value ? `${value}\n${response.text}` : response.text); setNotice("轉寫完成；請檢查內容後再加入工作紀錄。"); }
    catch (cause) { setError(`${errorText(cause)} 文字紀錄仍可使用。`); }
    finally { setTranscribing(false); }
  };
  const cancelRecording = () => {
    const media = recorder.current;
    if (media?.state === "recording") { media.ondataavailable = null; media.stop(); }
    streamRef.current?.getTracks().forEach((track) => track.stop());
    audioChunks.current = []; setRecording(false); setNotice("錄音已取消，未送出音訊。");
  };

  const beginRepair = async () => {
    if (!incident || offline || !canWrite) return;
    setBusy(true);
    try { await api.updateIncident(incident.id, { version: incident.version, status: "IN_REPAIR" }); await refresh(); setNotice("維修狀態已更新。"); }
    catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const beginDiagnosis = async () => {
    if (!incident || offline || !canWrite) return;
    setBusy(true);
    try { await api.updateIncident(incident.id, { version: incident.version, status: "DIAGNOSING" }); await refresh(); setNotice("維修事件已進入診斷狀態。"); }
    catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const closeResolved = async () => {
    if (!incident || !canWrite || offline) return;
    setBusy(true);
    try {
      const latest = await api.equipment(equipmentCode);
      if (latest.stale || latest.activeAlarms.length || latest.operatingState !== "RUNNING") { setError("設備尚未恢復運轉、仍有作用中警報或資料已逾時；請先確認現場及即時狀態。"); return; }
      if (!window.confirm("請確認已在現場核對設備恢復正常，並確認維修紀錄正確。確認後將結案且不可修改。")) return;
      await api.updateIncident(incident.id, { version: incident.version, status: "CLOSED" }); await refresh(); setNotice("維修事件已結案。");
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入維修工作台…" /></main>;
  if (!incident) return <main className="page"><ErrorNotice message={error || "找不到維修事件。"} onRetry={() => void refresh()} /><Link className="button button-secondary" to="/workspace">回到工作台</Link></main>;
  const device = equipmentDetails;
  const deviceSummary = lines?.lines.flatMap((line) => line.equipment).find((item) => item.code === equipmentCode);
  const relatedRecords = records.filter((record) => record.incidentId === incidentId);
  const workspaceDocs = documents.filter((doc) => doc.status === "READY" && (!doc.modelCode || doc.modelCode === device?.modelCode));
  const checklist = diagnosis?.reply.result.possibleCauses ?? [];
  const checkedCount = checklist.filter((_, index) => currentCheck(activities, diagnosis?.messageId ?? "", index) === "NORMAL" || currentCheck(activities, diagnosis?.messageId ?? "", index) === "ABNORMAL").length;
  const canRequest = canWrite && !offline && incident.status !== "CLOSED";
  const addTextNote = async (event: FormEvent) => { event.preventDefault(); const text = note.trim(); if (!text) return; await pushActivity("NOTE", { text, source: "TEXT" }); setNote(""); setTab("timeline"); };

  return <main className="page field-workspace">
    <div className="workspace-back"><Link to="/workspace">← 回到工作台</Link><span>{incident.incidentNo}</span></div>
    <header className="workspace-heading"><div><h1>現場維修</h1><p>設備與告警脈絡會隨維修任務保留</p></div><span className={`sync-indicator${offline ? " pending" : ""}`} role="status">{offline ? "離線／待同步" : "已連線"}</span></header>
    {error && <ErrorNotice message={error} onRetry={() => { setError(""); void refresh(); }} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    <div className="field-workspace-grid">
      <section className="equipment-context-panel" aria-label="設備脈絡"><div className="equipment-overline">{device?.lineCode || deviceSummary?.lineCode || "產線"} · {equipmentCode}</div><h2>{device?.name || deviceSummary?.name || equipmentCode}</h2><p>{device?.modelCode ? `型號 ${device.modelCode}` : "設備狀態"}　·　{incident.incidentNo}</p><div className="incident-state-line"><span className={`status-tag status-${incident.status.toLowerCase()}`}>{statusLabel(incident.status)}</span><span>{incident.startedAt ? `維修開始 ${timeLabel(incident.startedAt)}` : `事件建立 ${timeLabel(incident.openedAt)}`}</span></div><div className="equipment-tags"><StatePill state={device?.operatingState ?? "OFFLINE"} stale={!device || device.stale} /><AlarmPill level={device?.alarmLevel ?? "NONE"} /><span className="sync-indicator small">{offline ? "待同步" : "已同步"}</span></div><div className="metric-grid workspace-metrics">{device && Object.entries(device.metrics).filter(([, value]) => typeof value === "number" || typeof value === "boolean").slice(0, 4).map(([key, value]) => <div className="metric-tile" key={key}><small>{metricLabel(key)}</small><strong>{typeof value === "boolean" ? (value ? "已連線" : "未連線") : Number(value).toLocaleString("zh-TW", { maximumFractionDigits: 2 })}<em>{typeof value === "boolean" ? "" : metricUnit(key)}</em></strong></div>)}</div><p className="context-updated">狀態更新：{device?.observedAt ? timeLabel(device.observedAt) : "目前無法取得"}{device?.stale ? " · 資料逾時" : ""}</p><div className="alarm-context"><h3>關聯告警</h3>{incident.alarmOccurrenceIds.length === 0 ? <p>此事件未關聯警報。</p> : <ul>{incident.alarmOccurrenceIds.map((id) => { const alarm = alarms.find((item) => item.occurrenceId === id); return <li key={id}><strong>{alarm?.code || "已解除告警"}</strong><span>{alarm?.title || "保留事件時的關聯"}</span>{alarm && <AlarmPill level={alarm.severity} />}</li>; })}</ul>}</div><div className="context-actions"><Link className="button button-secondary" to={`/equipment/${encodeURIComponent(equipmentCode)}`}>設備詳情</Link>{incident.status === "OPEN" && <button className="button button-primary" disabled={!canRequest || busy} onClick={() => void beginDiagnosis()}>開始排查</button>}{incident.status === "DIAGNOSING" && <button className="button button-primary" disabled={!canRequest || busy} onClick={() => void beginRepair()}>確認開始維修</button>}{incident.status === "RESOLVED" && <button className="button button-primary" disabled={!canRequest || busy} onClick={() => void closeResolved()}>結案檢查</button>}</div></section>
      <div className="workspace-main-panel"><div className="workspace-tabs" role="tablist" aria-label="維修工作區">{([["checklist", "排查清單"], ["timeline", "工作紀錄"], ["documents", "文件案例"]] as const).map(([value, label]) => <button role="tab" aria-selected={tab === value} className={tab === value ? "active" : ""} key={value} onClick={() => setTab(value)}>{label}</button>)}</div>
        {tab === "checklist" && <section className="workspace-panel-section" aria-labelledby="checklist-title"><div className="workspace-panel-heading"><div><h2 id="checklist-title">AI 排查建議</h2><p>{checklist.length ? `${checkedCount} / ${checklist.length} 項已檢查` : "由工程師決定是否取得排查建議"}</p></div>{!diagnosis && <button className="button button-primary" disabled={!canRequest || busy} onClick={() => void requestDiagnosis()}>{busy ? "正在查詢…" : "取得 AI 排查建議"}</button>}</div>{offline && <p className="offline-explanation">離線時無法呼叫 AI；已載入的任務資料仍可查看與暫存工作紀錄。</p>}{!diagnosis ? <EmptyState title="尚未取得這次維修的排查建議" detail="按下查詢後會以本次事件、設備及關聯告警取得一次真實 AI 回覆。" /> : <><div className="diagnosis-summary"><strong>{diagnosis.reply.result.summary || diagnosis.reply.result.text || "請依現場狀況逐項檢查。"}</strong><p>AI 建議不代表已確認根因。工程師請依現場安全規範自行判斷。</p></div><div className="checklist-items">{checklist.map((item, index) => <ChecklistItem key={`${diagnosis.messageId}:${index}`} diagnosis={diagnosis} item={item} index={index} activity={activities} disabled={!canRequest || busy} onCheck={(result, noteText) => void pushActivity("CHECK_RESULT", { diagnosisMessageId: diagnosis.messageId, itemIndex: index, result, ...(noteText ? { note: noteText } : {}) })} />)}</div>{diagnosis.reply.sources.length > 0 && <details className="source-disclosure"><summary>查看本次來源（{diagnosis.reply.sources.length}）</summary><ul>{diagnosis.reply.sources.map((source) => <li key={source.id}><strong>{source.title}</strong><span>{source.locator}</span><p>{source.snippet}</p></li>)}</ul></details>}</> }</section>}
        {tab === "timeline" && <section className="workspace-panel-section"><div className="workspace-panel-heading"><div><h2>工作紀錄</h2><p>依伺服器時間排序；每筆紀錄會保留操作者</p></div></div><form className="workspace-note-form" onSubmit={(event) => void addTextNote(event)}><label htmlFor="workspace-note">新增現場觀察或處理紀錄</label><textarea id="workspace-note" maxLength={4000} rows={3} value={note} onChange={(event) => setNote(event.target.value)} placeholder="輸入已實際觀察或完成的內容…" disabled={!canRequest} /><div className="note-actions"><span>{note.length} / 4000</span>{recording && <button type="button" className="button button-secondary" onClick={cancelRecording}>取消錄音</button>}<button type="button" className="button button-secondary" disabled={!canRequest || recording || transcribing} onClick={() => recording ? void stopRecording() : void startRecording()}>{recording ? "停止錄音" : transcribing ? "轉寫中…" : "語音紀錄"}</button><button className="button button-primary" disabled={!canRequest || busy || !note.trim()}>{busy ? "正在保存…" : "加入時間軸"}</button></div></form>{activities.length === 0 && pendingEvents.length === 0 ? <EmptyState title="目前尚無工作紀錄" detail="維修狀態、排查結果及工程師紀錄會出現在這裡。" /> : <ol className="activity-timeline">{activities.map((activity) => <ActivityRow activity={activity} key={activity.id} />)}{pendingEvents.map((item) => <li key={item.id}><span className="timeline-marker pending" aria-hidden="true" /><div className="timeline-entry pending-entry"><div><strong>{item.kind === "NOTE" ? "工程師紀錄" : "排查結果"}</strong><span>待同步</span></div><p>{typeof item.payload.text === "string" ? item.payload.text : `排查結果：${checkLabel(item.payload.result)}`}</p><time dateTime={item.createdAt}>{timeLabel(item.createdAt)} · 此裝置</time></div></li>)}</ol>}</section>}
        {tab === "documents" && <section className="workspace-panel-section"><div className="workspace-panel-heading"><div><h2>文件與歷史案例</h2><p>{device?.modelCode ? `優先顯示適用型號 ${device.modelCode} 的資料` : "目前沒有設備型號資訊"}</p></div><Link className="text-link" to={`/assistant?incident=${encodeURIComponent(incidentId)}`}>詢問 AI 助手</Link></div><h3>適用文件</h3>{workspaceDocs.length ? <ul className="workspace-doc-list">{workspaceDocs.map((doc) => <li key={doc.id}><span><strong>{doc.title}</strong><small>{doc.modelCode || "通用文件"} · 第 {doc.version} 版</small></span><a href={api.knowledge.downloadUrl(doc.id)} target="_blank" rel="noreferrer">開啟文件</a></li>)}</ul> : <EmptyState title="目前沒有適用文件" detail="可前往知識文件查看其他已索引文件。" />}<h3>同設備維修紀錄</h3>{relatedRecords.length ? <ul className="workspace-record-list">{relatedRecords.map((record) => <li key={record.id}><strong>{record.recordNo} · {record.result === "RESOLVED" ? "已排除" : record.result === "PARTIAL" ? "部分完成" : record.result === "FAILED" ? "未排除" : "待確認"}</strong><p>{record.actionTaken}</p></li>)}</ul> : <p className="field-help">此維修事件尚無已確認紀錄。</p>}</section>}
      </div>
    </div>
    <div className="workspace-sticky-actions"><Link className="button button-secondary" to={`/assistant?incident=${encodeURIComponent(incidentId)}&equipment=${encodeURIComponent(equipmentCode)}`}>詢問 AI</Link><button className="button button-secondary" onClick={() => { setTab("timeline"); document.getElementById("workspace-note")?.focus(); }} disabled={!canRequest}>文字／語音紀錄</button><Link className={`button button-primary${incident.status !== "IN_REPAIR" ? " is-disabled" : ""}`} to={`/workspace/${incidentId}/report`} aria-disabled={!canRequest || incident.status !== "IN_REPAIR"} onClick={(event) => { if (!canRequest || incident.status !== "IN_REPAIR") event.preventDefault(); }}>確認維修結果</Link></div>
    <div className="mobile-bottom-space" aria-hidden="true" />
  </main>;
}

function ChecklistItem({ diagnosis, item, index, activity, disabled, onCheck }: { diagnosis: Diagnosis; item: NonNullable<Diagnosis["reply"]["result"]["possibleCauses"]>[number]; index: number; activity: IncidentActivity[]; disabled: boolean; onCheck: (value: "NORMAL" | "ABNORMAL" | "SKIPPED", note: string) => void }) {
  const value = currentCheck(activity, diagnosis.messageId, index);
  return <article className="checklist-item"><div className="checklist-item-title"><span>{index + 1}</span><div><strong>{item.check || item.cause}</strong><p>{item.reason}</p></div></div>{item.sourceIds?.length ? <details className="checklist-sources"><summary>相關來源</summary><span>{item.sourceIds.join("、")}</span></details> : null}<div className="check-result-buttons" role="group" aria-label={`第 ${index + 1} 項排查結果`}>{([["NORMAL", "正常"], ["ABNORMAL", "異常"], ["SKIPPED", "未檢查"]] as const).map(([result, label]) => <button key={result} disabled={disabled} className={value === result ? "selected" : ""} aria-pressed={value === result} onClick={() => { if (value !== result) onCheck(result, ""); }}>{label}</button>)}</div></article>;
}

function ActivityRow({ activity }: { activity: IncidentActivity }) {
  const kind = activity.kind === "NOTE" ? "工程師紀錄" : activity.kind === "CHECK_RESULT" ? "排查結果" : activity.kind === "AI_DIAGNOSIS" ? "AI 排查" : activity.kind === "STATE_CHANGE" ? "狀態更新" : activity.kind === "RECORD_CONFIRMED" ? "維修紀錄" : "事件更新";
  const payload = activity.payload ?? {};
  const text = typeof payload.text === "string" ? payload.text : typeof payload.note === "string" ? payload.note : typeof payload.result === "string" ? `結果：${checkLabel(payload.result)}` : "維修事件已更新";
  const actor = activity.actor || "系統";
  return <li><span className="timeline-marker" aria-hidden="true" /><div className="timeline-entry"><div><strong>{kind}</strong><span>{actor}</span></div><p>{text}</p><time dateTime={activity.occurredAt}>{timeLabel(activity.occurredAt)}</time></div></li>;
}

function currentCheck(activities: IncidentActivity[], messageId: string, itemIndex: number) {
  return activities.filter((activity) => activity.kind === "CHECK_RESULT" && activity.payload.diagnosisMessageId === messageId && Number(activity.payload.itemIndex) === itemIndex).sort((a, b) => a.occurredAt.localeCompare(b.occurredAt) || a.id.localeCompare(b.id)).at(-1)?.payload.result as "NORMAL" | "ABNORMAL" | "SKIPPED" | undefined;
}
function checkLabel(result: unknown) { return ({ NORMAL: "正常", ABNORMAL: "異常", SKIPPED: "未檢查" } as Record<string, string>)[String(result)] || String(result); }
function severityRank(value: string) { return value === "FAULT" ? 0 : value === "WARNING" ? 1 : 2; }
function statusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "診斷中", IN_REPAIR: "維修中", RESOLVED: "待結案", CLOSED: "已結案" })[status]; }
function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法完成操作，請重試。"; }
