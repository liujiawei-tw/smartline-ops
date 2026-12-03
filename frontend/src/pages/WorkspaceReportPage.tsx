import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useNavigate, useParams } from "react-router";
import { api, ApiError } from "../api";
import { ErrorNotice, LoadingState } from "../components/LoadingState";
import { VoiceInput } from "../components/VoiceInput";
import { timeLabel } from "../lib/presentation";
import type { DraftPayload, Incident, MaintenanceDraft, User } from "../types";

export function WorkspaceReportPage({ user }: { user: User }) {
  const { incidentId = "" } = useParams();
  const navigate = useNavigate();
  const [incident, setIncident] = useState<Incident | null>(null);
  const [draft, setDraft] = useState<MaintenanceDraft | null>(null);
  const [payload, setPayload] = useState<DraftPayload>({ causeStatus: "UNCONFIRMED", confirmedCause: "", actionTaken: "", result: "UNKNOWN", notes: "" });
  const [workNotes, setWorkNotes] = useState("");
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [online, setOnline] = useState(navigator.onLine);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [conflictDraft, setConflictDraft] = useState<MaintenanceDraft | null>(null);
  const draftRef = useRef<MaintenanceDraft | null>(null);
  const saveQueue = useRef<Promise<MaintenanceDraft | null>>(Promise.resolve(null));
  const lastSavedPayload = useRef("");

  const load = useCallback(async () => {
    setLoading(true); setError("");
    try {
      const [loadedIncident, loadedDraft] = await Promise.all([api.incident(incidentId), api.workspaceDraft(incidentId)]);
      const notes = [];
      let page = 0;
      while (true) {
        const activities = await api.incidentActivities(incidentId, page++);
        notes.push(...activities.items.filter((item) => typeof item.payload.text === "string"));
        if (page >= activities.totalPages) break;
      }
      notes.sort((a, b) => a.occurredAt.localeCompare(b.occurredAt) || a.id.localeCompare(b.id));
      const workText = notes.map((item) => String(item.payload.text)).join("\n\n");
      setWorkNotes(workText);
      setIncident(loadedIncident);
      const activeDraft = loadedDraft || await api.createWorkspaceDraft(incidentId);
      setDraft(activeDraft);
      draftRef.current = activeDraft;
      const initialPayload = { causeStatus: "UNCONFIRMED" as const, confirmedCause: "", actionTaken: "", result: "UNKNOWN" as const, notes: "", ...activeDraft.payload, equipmentCode: loadedIncident.equipmentCode, incidentId, alarmOccurrenceIds: loadedIncident.alarmOccurrenceIds };
      setPayload({ ...initialPayload, actionTaken: initialPayload.actionTaken || workText.slice(0, 4000) }); lastSavedPayload.current = JSON.stringify(initialPayload);
    } catch (cause) { setError(errorText(cause)); }
    finally { setLoading(false); }
  }, [incidentId]);
  useEffect(() => { void load(); const onState = () => setOnline(navigator.onLine); window.addEventListener("online", onState); window.addEventListener("offline", onState); return () => { window.removeEventListener("online", onState); window.removeEventListener("offline", onState); }; }, [load]);

  useEffect(() => { draftRef.current = draft; }, [draft]);
  const save = useCallback((next: DraftPayload) => {
    const task = saveQueue.current.then(async () => {
      const currentDraft = draftRef.current;
      if (!currentDraft || !online || incident?.status === "CLOSED") return null;
      try {
        const current = await api.chat.updateDraft(currentDraft.id, currentDraft.version, next);
        draftRef.current = current; setDraft(current); lastSavedPayload.current = JSON.stringify(next); setNotice("草稿已同步至伺服器。"); setError("");
        return current;
      } catch (cause) {
        if (cause instanceof ApiError && cause.status === 409) {
          setError("另一裝置已更新這份草稿。請比較兩邊內容，再明確選擇使用哪一份。");
          void api.workspaceDraft(incidentId).then((remote) => { if (remote) setConflictDraft(remote); });
        }
        else setError(errorText(cause));
        return null;
      }
    });
    saveQueue.current = task;
    return task;
  }, [online, incident?.status]);

  const keepLocalVersion = async () => {
    if (!conflictDraft || !online) return;
    setBusy(true); setError("");
    try {
      const updated = await api.chat.updateDraft(conflictDraft.id, conflictDraft.version, payload);
      draftRef.current = updated; setDraft(updated); setConflictDraft(null); lastSavedPayload.current = JSON.stringify(payload); setNotice("已依你的選擇保留此裝置內容，並同步為最新草稿。");
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  useEffect(() => {
    if (!draft || loading || !online || incident?.status === "CLOSED" || lastSavedPayload.current === JSON.stringify(payload)) return;
    const timer = window.setTimeout(() => void save(payload), 800);
    return () => window.clearTimeout(timer);
  }, [payload, draft?.id, loading, online, incident?.status, save]);

  const update = <K extends keyof DraftPayload>(key: K, value: DraftPayload[K]) => setPayload((current) => ({ ...current, [key]: value }));
  const composeReport = async () => {
    if (payload.actionTaken?.trim() && !window.confirm("以 AI 重新整理的報告取代目前處理內容？")) return;
    setBusy(true); setError("");
    try {
      const result = await api.composeWorkspaceReport(incidentId);
      update("actionTaken", result.actionTaken);
      setNotice("已整理工作紀錄，請核對並修改後再確認正式紀錄。");
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };
  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (!draft || !incident || !online) { setError("離線時不可確認正式維修紀錄；請保持本頁，恢復連線後再試。"); return; }
    if (incident.status !== "IN_REPAIR") { setError("請先在維修工作台確認開始維修，再確認本次處理紀錄。"); return; }
    if (!payload.actionTaken?.trim()) { setError("請填寫實際完成的檢查或處理內容。"); return; }
    if (payload.causeStatus === "CONFIRMED" && !payload.confirmedCause?.trim()) { setError("請填寫工程師確認的原因，或改為「尚未確認」。"); return; }
    if (!window.confirm("確認內容是本次實際完成的維修紀錄嗎？確認後會建立正式紀錄。")) return;
    setBusy(true); setError(""); setNotice("");
    try {
      const latest = await save({ ...payload, equipmentCode: incident.equipmentCode, incidentId, alarmOccurrenceIds: incident.alarmOccurrenceIds });
      if (!latest) return;
      const record = await api.chat.confirmDraft(latest.id, latest.version);
      if (payload.result === "RESOLVED") {
        await api.updateIncident(incident.id, { version: incident.version, status: "RESOLVED" });
      }
      setNotice(`已建立正式維修紀錄 ${record.recordNo}。`);
      window.setTimeout(() => navigate(`/workspace/${incidentId}`, { replace: true }), 700);
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <main className="page"><LoadingState label="正在載入維修報告草稿…" /></main>;
  if (!incident || !draft) return <main className="page"><ErrorNotice message={error || "無法載入維修事件草稿。"} onRetry={() => void load()} /><Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回工作台</Link></main>;
  const readOnly = user.role === "VIEWER" || incident.status === "CLOSED";
  const updateInProgress = <K extends keyof DraftPayload>(key: K, value: DraftPayload[K]) => update(key, value);
  return <main className="page workspace-report">
    <div className="workspace-back"><Link to={`/workspace/${incidentId}`}>← 返回維修工作台</Link><span>{incident.incidentNo}</span></div>
    <header className="workspace-heading"><div><h1>維修報告確認</h1><p>檢查由維修事件與工作紀錄整理的草稿，再確認正式紀錄</p></div><span className={`sync-indicator${online ? "" : " pending"}`} role="status">{online ? "草稿同步中" : "離線／待同步"}</span></header>
    {error && <ErrorNotice message={error} onRetry={() => conflictDraft ? setConflictDraft(conflictDraft) : void save(payload)} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    {conflictDraft && <section className="draft-conflict" aria-label="草稿版本衝突"><h2>草稿在另一裝置已更新</h2><div className="draft-conflict-columns"><div><strong>此裝置內容</strong><p>{payload.actionTaken || "尚未填寫處理內容"}</p><small>補充：{payload.notes || "無"}</small></div><div><strong>伺服器最新內容</strong><p>{conflictDraft.payload.actionTaken || "尚未填寫處理內容"}</p><small>補充：{conflictDraft.payload.notes || "無"}</small></div></div><div className="draft-conflict-actions"><button className="button button-secondary" disabled={busy || !online} onClick={() => { const remote = conflictDraft; draftRef.current = remote; setDraft(remote); setPayload({ ...payload, ...remote.payload, equipmentCode: incident?.equipmentCode, incidentId, alarmOccurrenceIds: incident?.alarmOccurrenceIds }); lastSavedPayload.current = JSON.stringify({ ...payload, ...remote.payload, equipmentCode: incident?.equipmentCode, incidentId, alarmOccurrenceIds: incident?.alarmOccurrenceIds }); setConflictDraft(null); setError(""); setNotice("已載入伺服器最新版本。"); }}>載入伺服器版本</button><button className="button button-primary" disabled={busy || !online} onClick={() => void keepLocalVersion()}>{busy ? "正在同步…" : "保留此裝置內容"}</button></div></section>}
    <section className="report-context"><strong>{incident.equipmentCode} · {incident.incidentNo}</strong><span>{incident.startedAt ? `維修開始 ${timeLabel(incident.startedAt)}` : `事件建立 ${timeLabel(incident.openedAt)}`}</span><span className={`status-tag status-${incident.status.toLowerCase()}`}>{incident.status === "IN_REPAIR" ? "維修中" : incident.status === "RESOLVED" ? "待結案" : incident.status}</span></section>
    <form className="workspace-report-form" onSubmit={(event) => void submit(event)}>
      {workNotes && <section aria-label="已保存的工作紀錄"><h2>本次工作紀錄</h2><p className="report-work-notes">{workNotes}</p><p>工作紀錄已帶入空白的處理內容；已有草稿不會被覆蓋，請核對後確認。</p></section>}
      <div className="report-form-intro"><h2>請確認實際處理內容</h2><p>AI 建議不會自動填成已完成事實。請只保存工程師已核實的內容。</p></div>
      <label className="field-label" htmlFor="report-cause-status">原因狀態<select id="report-cause-status" disabled={readOnly} value={payload.causeStatus || "UNCONFIRMED"} onChange={(event) => updateInProgress("causeStatus", event.target.value as DraftPayload["causeStatus"])}><option value="UNCONFIRMED">尚未確認</option><option value="CONFIRMED">工程師已確認</option></select></label>
      {payload.causeStatus === "CONFIRMED" && <><label className="field-label" htmlFor="report-cause">工程師確認的原因<textarea id="report-cause" rows={3} maxLength={4000} disabled={readOnly} value={payload.confirmedCause || ""} onChange={(event) => updateInProgress("confirmedCause", event.target.value)} /></label><VoiceInput remaining={4000 - (payload.confirmedCause?.length || 0) - (payload.confirmedCause ? 1 : 0)} disabled={readOnly || busy || !online} onText={(text) => setPayload((current) => ({ ...current, confirmedCause: current.confirmedCause ? `${current.confirmedCause}\n${text}` : text }))} /></>}
      <button type="button" className="button button-secondary" disabled={readOnly || busy || !online} onClick={() => void composeReport()}>{busy ? "處理中…" : "AI 整理工作紀錄為維修報告"}</button>
      <label className="field-label" htmlFor="report-action">實際檢查與處理內容 <span aria-hidden="true">*</span><textarea id="report-action" required minLength={2} maxLength={4000} rows={5} disabled={readOnly} value={payload.actionTaken || ""} onChange={(event) => updateInProgress("actionTaken", event.target.value)} placeholder="描述本次實際檢查或處理…" /></label><VoiceInput remaining={4000 - (payload.actionTaken?.length || 0) - (payload.actionTaken ? 1 : 0)} disabled={readOnly || busy || !online} onText={(text) => setPayload((current) => ({ ...current, actionTaken: current.actionTaken ? `${current.actionTaken}\n${text}` : text }))} />
      <label className="field-label" htmlFor="report-result">本次處理結果<select id="report-result" disabled={readOnly} value={payload.result || "UNKNOWN"} onChange={(event) => updateInProgress("result", event.target.value as DraftPayload["result"])}><option value="UNKNOWN">待確認</option><option value="PARTIAL">部分完成</option><option value="FAILED">未排除</option><option value="RESOLVED">已排除</option></select></label>
      <label className="field-label" htmlFor="report-notes">補充紀錄<textarea id="report-notes" rows={3} maxLength={4000} disabled={readOnly} value={payload.notes || ""} onChange={(event) => updateInProgress("notes", event.target.value)} /></label><VoiceInput remaining={4000 - (payload.notes?.length || 0) - (payload.notes ? 1 : 0)} disabled={readOnly || busy || !online} onText={(text) => setPayload((current) => ({ ...current, notes: current.notes ? `${current.notes}\n${text}` : text }))} />
      {payload.result === "RESOLVED" && <p className="recovery-notice">確認維修紀錄後，事件會進入「待結案」。請返回工作台核對設備恢復、作用中警報與資料新鮮度，再由工程師確認結案。</p>}
      {!online && <p className="offline-explanation">目前無法將草稿同步到伺服器。此頁不提供離線正式確認；請恢復連線後重新載入草稿。</p>}
      {!readOnly && <div className="report-submit-row"><span className="draft-status">{online ? "自動保存草稿 · 約每 0.8 秒" : "草稿未同步"}</span><button type="submit" className="button button-primary" disabled={busy || !online}>{busy ? "正在確認…" : "確認並建立正式紀錄"}</button></div>}
    </form>
  </main>;
}

function errorText(cause: unknown) { return cause instanceof Error ? cause.message : "無法保存草稿，請重試。"; }
