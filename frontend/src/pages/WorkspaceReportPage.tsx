import { useCallback, useEffect, useMemo, useState, type FormEvent } from "react";
import { Link, useParams, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { ErrorNotice, LoadingState } from "../components/LoadingState";
import { ReportConfirmForm } from "../components/maintenance/ReportConfirmForm";
import { listPending } from "../lib/workspaceOutbox";
import { useReportDraft, type DraftAcknowledgements } from "../lib/useReportDraft";
import { timeLabel } from "../lib/presentation";
import type { DraftPayload, Incident, IncidentActivity, MaintenanceDraft, MaintenanceRecord, User } from "../types";
import "./workspace-report-refinement.css";

type Step = "prepare" | "confirm" | "success";
type ActionSource = "AI 已整理，請核對" | "由你的回報帶入" | "手動填寫";
type ConfirmationStatus = {
  phase: "NOT_SUBMITTED" | "INCOMPLETE" | "COMPLETE" | "REVIEW_REQUIRED";
  record: MaintenanceRecord | null;
  incidentId: string | null;
  incidentStatus: Incident["status"] | null;
  feedbackComplete: boolean;
  statusComplete: boolean;
  message: string;
  retryable: boolean;
};
type ComposeResult = { actionTaken: string; suggestedCause?: string | null; activityCount?: number; checkResultCount?: number };

const emptyPayload: DraftPayload = { causeStatus: "UNCONFIRMED", confirmedCause: "", actionTaken: "", result: "UNKNOWN", notes: "" };
const emptyAcknowledgements: DraftAcknowledgements = { resultAcknowledged: false, causeAcknowledged: false };

export function WorkspaceReportPage({ user }: { user: User }) {
  const { incidentId = "" } = useParams();
  const [search] = useSearchParams();
  const [incident, setIncident] = useState<Incident | null>(null);
  const [draft, setDraft] = useState<MaintenanceDraft | null>(null);
  const [payload, setPayload] = useState<DraftPayload>(emptyPayload);
  const [acknowledgements, setAcknowledgements] = useState<DraftAcknowledgements>(emptyAcknowledgements);
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [online, setOnline] = useState(navigator.onLine);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [step, setStep] = useState<Step>("prepare");
  const [actionSource, setActionSource] = useState<ActionSource>("手動填寫");
  const [suggestedCause, setSuggestedCause] = useState<string | null>(null);
  const [composePreview, setComposePreview] = useState<ComposeResult | null>(null);
  const [confirmation, setConfirmation] = useState<ConfirmationStatus | null>(null);
  const [submissionRecovered, setSubmissionRecovered] = useState(false);

  const canWrite = user.role === "ENGINEER" || user.role === "ADMIN";
  const terminal = incident?.status === "CLOSED";
  const writableState = incident?.status === "IN_REPAIR";
  const activitiesForReport = useMemo(() => activities.filter((activity) => activity.kind === "NOTE" || activity.kind === "CHECK_RESULT"), [activities]);
  const readyActivities = activitiesForReport.filter((activity) => activity.payload.synced !== false);
  const selectedActionSource = actionSource;

  const load = useCallback(async () => {
    setLoading(true); setError("");
    try {
      const [loadedIncident, loadedDraft] = await Promise.all([api.incident(incidentId), api.workspaceDraft(incidentId)]);
      const pageItems: IncidentActivity[] = [];
      let page = 0;
      let totalPages = 1;
      while (page < totalPages) {
        const result = await api.incidentActivities(incidentId, page++);
        pageItems.push(...result.items);
        totalPages = Math.max(1, result.totalPages);
        if (page >= 20) break;
      }
      pageItems.sort((a, b) => a.occurredAt.localeCompare(b.occurredAt) || a.id.localeCompare(b.id));
      setIncident(loadedIncident);
      setActivities(pageItems);
      if (loadedDraft) {
        setDraft(loadedDraft);
        const initial = { ...emptyPayload, ...loadedDraft.payload, confirmedCause: loadedDraft.payload.confirmedCause || loadedIncident.confirmedCause || "", equipmentCode: loadedIncident.equipmentCode, incidentId, alarmOccurrenceIds: loadedIncident.alarmOccurrenceIds };
        setPayload(initial);
        const initialAck = { resultAcknowledged: loadedDraft.resultAcknowledged === true, causeAcknowledged: loadedDraft.causeAcknowledged === true };
        setAcknowledgements(initialAck);
        setActionSource(loadedDraft.origin === "CHAT" ? "由你的回報帶入" : "手動填寫");
        const edited = Boolean(initial.actionTaken?.trim() || initial.notes?.trim() || initial.confirmedCause?.trim() || initialAck.resultAcknowledged || initialAck.causeAcknowledged);
        setStep(edited ? "confirm" : "prepare");
        if (loadedDraft.recordId || loadedDraft.state === "CONFIRMED") {
          const recovered = await api.confirmation(loadedDraft.id).catch(() => null) as ConfirmationStatus | null;
          if (recovered) { setConfirmation(recovered); if (recovered.record) setStep("success"); }
        }
      } else {
        setDraft(null);
        setPayload({ ...emptyPayload, equipmentCode: loadedIncident.equipmentCode, incidentId, alarmOccurrenceIds: loadedIncident.alarmOccurrenceIds });
        setAcknowledgements(emptyAcknowledgements);
        setActionSource("手動填寫");
        setStep("prepare");
      }
    } catch (cause) { setError(errorText(cause)); }
    finally { setLoading(false); }
  }, [incidentId]);

  useEffect(() => {
    void load();
    const onNetwork = () => setOnline(navigator.onLine);
    window.addEventListener("online", onNetwork); window.addEventListener("offline", onNetwork);
    return () => { window.removeEventListener("online", onNetwork); window.removeEventListener("offline", onNetwork); };
  }, [load]);

  const applyDraft = useCallback((value: MaintenanceDraft) => setDraft(value), []);
  const applyPayload = useCallback((value: DraftPayload) => setPayload(value), []);
  const applyAcknowledgements = useCallback((value: DraftAcknowledgements) => setAcknowledgements(value), []);
  const sync = useReportDraft({
    userId: user.id,
    incidentId,
    draft,
    payload,
    acknowledgements,
    enabled: step === "confirm" && Boolean(draft) && !loading,
    online,
    locked: !canWrite || terminal || !writableState || step === "success",
    onDraft: applyDraft,
    onPayload: applyPayload,
    onAcknowledgements: applyAcknowledgements,
  });

  const createDraft = async () => {
    if (!incident || !canWrite || terminal || !writableState || !online) return null;
    const created = await api.createWorkspaceDraft(incidentId);
    setDraft(created);
    setPayload({ ...emptyPayload, ...created.payload, confirmedCause: created.payload.confirmedCause || incident.confirmedCause || "", equipmentCode: incident.equipmentCode, incidentId, alarmOccurrenceIds: incident.alarmOccurrenceIds });
    setAcknowledgements({ resultAcknowledged: created.resultAcknowledged === true, causeAcknowledged: created.causeAcknowledged === true });
    return created;
  };

  const startManual = async () => {
    if (!canWrite || !incident || !writableState) return;
    setBusy(true); setError("");
    try {
      const current = draft || await createDraft();
      if (!current) return;
      setActionSource("手動填寫"); setStep("confirm");
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const compose = async () => {
    if (!incident || !canWrite || !online || readyActivities.length === 0 || !writableState) return;
    const pending = await listPending(user.id, incidentId);
    if (pending.length > 0) { setError("此事件仍有未同步的工作紀錄，請先回工作台同步後再整理報告。"); return; }
    setBusy(true); setError(""); setNotice(""); setComposePreview(null);
    try {
      const result = await api.composeWorkspaceReport(incidentId) as ComposeResult;
      if (!result.actionTaken?.trim()) throw new Error("目前工作紀錄不足以整理出維修內容，請直接手動填寫。");
      setComposePreview(result);
      setSuggestedCause(result.suggestedCause?.trim() || null);
      if (!draft) {
        const created = await createDraft();
        if (!created) return;
        setPayload({ ...emptyPayload, ...created.payload, confirmedCause: created.payload.confirmedCause || incident.confirmedCause || "", equipmentCode: incident.equipmentCode, incidentId, alarmOccurrenceIds: incident.alarmOccurrenceIds });
      }
      setNotice(`已整理 ${result.checkResultCount ?? readyActivities.filter((item) => item.kind === "CHECK_RESULT").length} 筆排查結果與 ${readyActivities.filter((item) => item.kind === "NOTE").length} 筆工作紀錄。請檢視建議後選擇採用或保留原稿。`);
    } catch (cause) { setError(`${errorText(cause)} 可重試或直接手動填寫。`); }
    finally { setBusy(false); }
  };

  const adoptSuggestion = () => {
    if (!composePreview) return;
    setPayload((current) => ({ ...current, actionTaken: composePreview.actionTaken }));
    setActionSource("AI 已整理，請核對");
    setComposePreview(null);
    setStep("confirm");
    setNotice("已帶入 AI 整理候選；正式提交前請核對實際內容。");
  };

  const keepCurrent = () => {
    setComposePreview(null);
    setStep("confirm");
    setNotice("已保留目前處理內容，其他欄位沒有變更。");
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!draft || !incident || !online) { setError("目前無法連線至伺服器，正式紀錄尚未送出。恢復連線後請重試。"); return; }
    if (incident.status !== "IN_REPAIR") { setError("請先在工作台明確開始維修，再確認本次處理紀錄。"); return; }
    const pending = await listPending(user.id, incidentId);
    if (pending.length > 0) { setError("此事件仍有未同步的工作紀錄，請返回工作台同步後再確認正式報告。"); return; }
    const latest = await sync.flush();
    if (!latest) { setError(sync.syncError || "草稿尚未完成伺服器同步，請稍後再試。"); return; }
    if (!acknowledgements.resultAcknowledged || !acknowledgements.causeAcknowledged) { setError("請明確選擇本次處理結果與原因是否已確認。"); return; }
    if (!payload.actionTaken?.trim() || payload.actionTaken.trim().length < 2) { setError("請填寫至少 2 個字的實際維修內容。"); return; }
    if (payload.actionTaken.length > 4000) { setError("實際維修內容超過 4000 字，請核對並修正。"); return; }
    if (payload.causeStatus === "CONFIRMED" && !payload.confirmedCause?.trim()) { setError("原因已選為確認，請填寫原因內容或改選尚未確認。"); return; }
    setBusy(true); setError(""); setNotice(""); setSubmissionRecovered(false);
    try {
      await sync.markSubmitting(latest.version);
      const result = await api.chat.confirmDraft(latest.id, latest.version) as MaintenanceRecord & { confirmation?: ConfirmationStatus };
      const status = result.confirmation || await api.confirmation(latest.id) as ConfirmationStatus;
      setConfirmation(status);
      if (status.record || result.id) {
        const completed = status.record || result;
        await sync.completeSubmission();
        setConfirmation({ ...status, phase: status.phase || "COMPLETE", record: completed });
        setStep("success");
        setNotice(status.phase === "INCOMPLETE" || status.phase === "REVIEW_REQUIRED" ? status.message : `已建立正式維修紀錄 ${completed.recordNo}。`);
      } else {
        setError(status.message || "正式紀錄尚未完成，請檢查提交狀態後再重試。");
      }
    } catch (cause) {
      const status = await api.confirmation(draft.id).catch(() => null) as ConfirmationStatus | null;
      if (status?.record) {
        await sync.completeSubmission();
        setConfirmation(status); setSubmissionRecovered(true); setStep("success");
        setNotice(`已找回正式紀錄 ${status.record.recordNo}。${status.message}`);
      } else setError(errorText(cause));
    } finally { setBusy(false); }
  };

  const retryCompletion = async () => {
    if (!draft || !confirmation?.retryable || !online) return;
    setBusy(true); setError("");
    try {
      const status = await api.confirmation(draft.id) as ConfirmationStatus;
      if (status.record && (status.phase === "INCOMPLETE" || status.phase === "REVIEW_REQUIRED")) {
        const retried = await api.chat.confirmDraft(draft.id, draft.version) as MaintenanceRecord & { confirmation?: ConfirmationStatus };
        const next = retried.confirmation || await api.confirmation(draft.id) as ConfirmationStatus;
        setConfirmation(next); setNotice(next.message); setSubmissionRecovered(true);
      } else setConfirmation(status);
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  const chooseRemote = async () => {
    await sync.chooseRemote();
  };
  const chooseLocal = async () => {
    await sync.chooseLocal();
  };
  const onSubmit = (event: FormEvent<HTMLFormElement>) => void submit(event);

  if (loading) return <main className="page"><LoadingState label="正在載入維修報告與草稿…" /></main>;
  if (!incident) return <main className="page"><ErrorNotice message={error || "無法載入維修事件。"} onRetry={() => void load()} /></main>;

  const sessionId = search.get("session");
  const safeSessionId = sessionId && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(sessionId) ? sessionId : null;
  const backHref = search.get("from") === "assistant" && safeSessionId ? `/assistant?session=${encodeURIComponent(safeSessionId)}` : `/workspace/${incidentId}`;
  const noActivity = readyActivities.length === 0;
  const readOnly = !canWrite || terminal || !writableState;

  return <main className="page workspace-report-refined">
    <div className="wrr-back"><Link to={backHref}>← {search.get("from") === "assistant" && safeSessionId ? "返回 AI 助手" : "返回維修工作台"}</Link><span>{incident.incidentNo}</span></div>
    <header className="wrr-heading"><div><h1>{step === "success" ? "維修紀錄已送出" : "維修報告"}</h1><p>{incident.equipmentName ? `${incident.equipmentName} · ` : ""}{incident.equipmentCode} · {incident.modelCode || "型號資料載入中"}</p></div>{draft && <span className={`wrr-sync wrr-sync-${sync.state}`} role="status">{sync.syncLabel}</span>}</header>
    <nav className="wrr-steps" aria-label="報告步驟"><span className={step !== "prepare" ? "is-complete" : "is-current"}>{step !== "prepare" ? "✓" : "1"} 整理報告</span><span aria-hidden="true" className="wrr-step-line" /><span className={step === "confirm" ? "is-current" : step === "success" ? "is-complete" : ""}>{step === "success" ? "✓" : "2"} 確認內容</span></nav>
    <section className="wrr-context"><div><strong>{incident.incidentNo} · {incident.equipmentCode}</strong><span>{incident.equipmentName || "設備"} · {incident.modelCode || "型號未提供"}</span></div><span className={`status-tag status-${incident.status.toLowerCase()}`}>{statusLabel(incident.status)}</span><span>{incident.startedAt ? `實際開始 ${timeLabel(incident.startedAt)}` : `事件建立 ${timeLabel(incident.openedAt)}`}</span></section>
    {error && <div className="wrr-error" role="alert"><p>{error}</p>{sync.state === "failed" && <button className="button button-secondary" onClick={() => void sync.flush()}>重試同步</button>}</div>}
    {notice && <div className="wrr-notice" role="status">{notice}</div>}
    {!writableState && !terminal && <div className="wrr-warning" role="status"><strong>此事件尚未開始維修</strong><p>請先回到工作台選擇「開始維修」，再建立正式報告。</p><Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回並開始維修</Link></div>}
    {terminal && <div className="wrr-warning" role="status"><strong>已結案事件為唯讀</strong><p>此事件不可新增或修改報告；如有復發，請依工作台流程另開事件。</p><Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回工作台</Link></div>}
    {!canWrite && <div className="wrr-warning" role="status"><strong>目前帳號僅能檢視</strong><p>正式維修報告需由工程師或管理員確認。</p></div>}

    {step === "prepare" && !readOnly && <section className="wrr-prepare">
      <h2>整理本次維修紀錄</h2>
      <p>AI 僅整理已同步的現場工作內容；你也可以直接手動填寫。</p>
      <div className="wrr-activity-summary"><strong>{readyActivities.filter((item) => item.kind === "CHECK_RESULT").length} 筆排查結果</strong><strong>{readyActivities.filter((item) => item.kind === "NOTE").length} 筆工作紀錄</strong></div>
      {noActivity ? <p className="wrr-empty-activity">還沒有可整理的工作紀錄，可以直接填寫。</p> : <details className="wrr-work-log"><summary>查看本次工作紀錄</summary><ol>{readyActivities.map((item) => <li key={item.id}><span>{item.kind === "CHECK_RESULT" ? "排查結果" : "工作紀錄"} · {timeLabel(item.occurredAt)}</span><p>{String(item.payload.text || "")}</p></li>)}</ol></details>}
      {activitiesForReport.length > readyActivities.length && <p className="wrr-warning" role="status">有未同步紀錄，先同步後整理；你仍可直接手動填寫。</p>}
      <div className="wrr-prepare-actions"><button className="button button-primary" disabled={busy || !online || noActivity || activitiesForReport.length > readyActivities.length} onClick={() => void compose()}>{busy ? "正在整理…" : "AI 整理維修報告"}</button><button className="button button-secondary" disabled={busy || !online} onClick={() => void startManual()}>直接手動填寫</button></div>
      {error.includes("AI 整理") && <button className="wrr-text-action" disabled={busy || !online} onClick={() => void compose()}>重試 AI 整理</button>}
    </section>}

    {composePreview && <section className="wrr-compose-preview" aria-labelledby="wrr-compose-title"><h2 id="wrr-compose-title">核對 AI 整理建議</h2><p>這是候選內容，尚未保存成正式紀錄。請核對是否符合本次實際處理。</p><label>AI 整理的實際維修內容<textarea readOnly rows={5} value={composePreview.actionTaken} /></label>{composePreview.suggestedCause && <p>原因候選（未確認）：{composePreview.suggestedCause}</p>}<div className="wrr-preview-actions"><button className="button button-secondary" onClick={keepCurrent}>保留原稿</button><button className="button button-primary" onClick={adoptSuggestion}>採用建議並核對</button></div></section>}

    {step === "confirm" && draft && <section className="wrr-confirm-step">
      {activitiesForReport.length > readyActivities.length && <p className="wrr-warning">有未同步的工作紀錄，請先返回工作台處理。未同步內容不會被當作已保存資料。</p>}
      {sync.conflictDraft && <section className="wrr-conflict" aria-labelledby="wrr-conflict-heading"><h2 id="wrr-conflict-heading">草稿版本需要核對</h2><p>本機和伺服器都保留各自內容。比較後選擇一份繼續，系統不會自動合併或覆蓋。</p><div className="wrr-diff"><div><strong>此裝置</strong><dl><dt>處理內容</dt><dd>{payload.actionTaken || "未填寫"}</dd><dt>處理結果</dt><dd>{payload.result || "待選擇"}</dd><dt>原因</dt><dd>{payload.causeStatus === "CONFIRMED" ? payload.confirmedCause || "待填寫" : "尚未確認"}</dd><dt>補充</dt><dd>{payload.notes || "無"}</dd></dl></div><div><strong>伺服器最新版本</strong><dl><dt>處理內容</dt><dd>{sync.conflictDraft.payload.actionTaken || "未填寫"}</dd><dt>處理結果</dt><dd>{sync.conflictDraft.payload.result || "待選擇"}</dd><dt>原因</dt><dd>{sync.conflictDraft.payload.causeStatus === "CONFIRMED" ? sync.conflictDraft.payload.confirmedCause || "待填寫" : "尚未確認"}</dd><dt>補充</dt><dd>{sync.conflictDraft.payload.notes || "無"}</dd></dl></div></div><div className="wrr-preview-actions"><button type="button" className="button button-secondary" disabled={!online || busy} onClick={() => void chooseRemote()}>保留伺服器版本</button><button type="button" className="button button-primary" disabled={!online || busy} onClick={() => void chooseLocal()}>保留本機版本並同步</button></div></section>}
      {confirmation && confirmation.record && (confirmation.phase === "INCOMPLETE" || confirmation.phase === "REVIEW_REQUIRED") && <section className="wrr-warning" role="status"><strong>紀錄已建立，仍有後續操作待完成</strong><p>{confirmation.message}</p>{confirmation.retryable && <button className="button button-secondary" disabled={busy || !online} onClick={() => void retryCompletion()}>{busy ? "正在恢復…" : "重試未完成步驟"}</button>}</section>}
      <ReportConfirmForm payload={payload} acknowledgements={acknowledgements} actionSource={selectedActionSource} suggestedCause={suggestedCause} previousCause={incident.confirmedCause} startedAt={incident.startedAt} readOnly={readOnly || draft.state !== "PENDING" || Boolean(sync.conflictDraft) || Boolean(confirmation?.record)} busy={busy} onChange={setPayload} onAcknowledgements={setAcknowledgements} onSubmit={onSubmit} syncLabel={sync.syncLabel} syncError={sync.state === "failed" || sync.state === "memory" ? sync.syncError : ""} />
    </section>}

    {step === "success" && confirmation?.record && <section className="wrr-success" role="status"><span className="wrr-success-mark" aria-hidden="true">✓</span><h2>已建立正式維修紀錄</h2><p>{confirmation.record.recordNo} · {incident.incidentNo}</p><p>目前事件狀態：{statusLabel(confirmation.incidentStatus || incident.status)}</p>{confirmation.message && <p>{confirmation.message}</p>}{submissionRecovered && <p>已從伺服器確認提交結果，沒有重複建立紀錄。</p>}{confirmation.phase === "INCOMPLETE" || confirmation.phase === "REVIEW_REQUIRED" ? <><p className="wrr-warning">紀錄已建立，尚有操作未完成。</p>{confirmation.retryable && <button className="button button-secondary" disabled={busy || !online} onClick={() => void retryCompletion()}>{busy ? "正在恢復…" : "重試未完成步驟"}</button>}</> : null}<div className="wrr-success-actions"><Link className="button button-primary" to={`/maintenance/${incident.id}?tab=reports&record=${encodeURIComponent(confirmation.record.id)}`}>查看正式報告</Link><Link className="button button-secondary" to={`/workspace/${incident.id}`}>返回工作台</Link></div></section>}

    {step === "prepare" && readOnly && !terminal && <div className="wrr-warning" role="status"><strong>沒有可編輯的報告草稿</strong><p>目前帳號或事件狀態無法建立報告。請從維修紀錄查看已確認內容。</p><Link className="button button-secondary" to={`/maintenance/${incident.id}`}>查看維修歷程</Link></div>}
    {step === "confirm" && sync.state === "memory" && <p className="wrr-warning" role="status">僅暫存在本頁，重新整理可能遺失。請保持頁面並恢復連線。</p>}
  </main>;
}

function statusLabel(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "診斷中", IN_REPAIR: "維修中", RESOLVED: "待結案", CLOSED: "已結案" })[status]; }
function errorText(cause: unknown) { return cause instanceof ApiError ? cause.message : cause instanceof Error ? cause.message : "無法保存草稿，請重試。"; }
