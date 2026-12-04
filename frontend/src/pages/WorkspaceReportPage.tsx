import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useParams } from "react-router";
import { api, ApiError } from "../api";
import { ErrorNotice, LoadingState } from "../components/LoadingState";
import { ReportConfirmForm } from "../components/maintenance/ReportConfirmForm";
import { listPending } from "../lib/workspaceOutbox";
import { useReportDraft, type DraftAcknowledgements } from "../lib/useReportDraft";
import { timeLabel } from "../lib/presentation";
import type { DraftPayload, Incident, IncidentActivity, MaintenanceDraft, MaintenanceRecord, User, WorkflowSnapshot } from "../types";
import "./workspace-report-refinement.css";

type Props = { user: User; embedded?: boolean; workflow?: WorkflowSnapshot; workflowUnavailable?: boolean; onWorkflowRefresh?: () => void };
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
type ComposeResult = { actionTaken: string; suggestedCause?: string | null; activityCount?: number; checkResultCount?: number; sourceActivityIds?: string[]; timezone?: string };
const emptyPayload: DraftPayload = { causeStatus: "UNCONFIRMED", confirmedCause: "", actionTaken: "", result: "UNKNOWN", notes: "" };
const emptyAcknowledgements: DraftAcknowledgements = { resultAcknowledged: false, causeAcknowledged: false };

export function WorkspaceReportPage({ user, embedded = false, workflow: suppliedWorkflow, workflowUnavailable = false, onWorkflowRefresh }: Props) {
  const { incidentId = "" } = useParams();
  const [incident, setIncident] = useState<Incident | null>(null);
  const [workflow, setWorkflow] = useState<WorkflowSnapshot | null>(suppliedWorkflow || null);
  const [draft, setDraft] = useState<MaintenanceDraft | null>(null);
  const [payload, setPayload] = useState<DraftPayload>(emptyPayload);
  const [acknowledgements, setAcknowledgements] = useState<DraftAcknowledgements>(emptyAcknowledgements);
  const [activities, setActivities] = useState<IncidentActivity[]>([]);
  const [sourcesError, setSourcesError] = useState("");
  const [sourcesLoading, setSourcesLoading] = useState(false);
  const suppliedRef = useRef(suppliedWorkflow);
  suppliedRef.current = suppliedWorkflow;
  const activeIncident = useRef(incidentId);
  activeIncident.current = incidentId;
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [online, setOnline] = useState(navigator.onLine);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [actionSource, setActionSource] = useState<"由工作紀錄帶入" | "由你的回報帶入" | "手動填寫">("由工作紀錄帶入");
  const [composePreview, setComposePreview] = useState<ComposeResult | null>(null);
  const [previousAction, setPreviousAction] = useState<string | null>(null);
  const [suggestedCause, setSuggestedCause] = useState<string | null>(null);
  const [submission, setSubmission] = useState<MaintenanceRecord | null>(null);
  const [confirmation, setConfirmation] = useState<ConfirmationStatus | null>(null);
  const [recoveredSubmission, setRecoveredSubmission] = useState(false);
  const mutationIds = useRef(new Map<string, string>());
  const mutationIdFor = (key: string) => {
    const existing = mutationIds.current.get(key);
    if (existing) return existing;
    const next = crypto.randomUUID();
    mutationIds.current.set(key, next);
    return next;
  };
  const canWrite = user.role === "ENGINEER" || user.role === "ADMIN";
  const terminal = incident?.status === "CLOSED";
  const activitiesForReport = activities.filter((activity) => activity.kind === "NOTE" || activity.kind === "CHECK_RESULT");
  const pendingActivityCount = activitiesForReport.filter((activity) => activity.payload.synced === false).length;
  const controlPending = Boolean(workflow && (workflow.allowedActions.includes("WAIT_FOR_CONTROL_RESULT") || workflow.blockers.some((blocker) => blocker.code === "CONTROL_PENDING")));
  const canCompleteNow = Boolean(workflow && !workflowUnavailable && !controlPending && workflow.delivery.monitoringValid
    && workflow.delivery.noActiveAlarms && workflow.delivery.running && workflow.newActiveAlarms.length === 0);
  const canEditReport = Boolean(canWrite && incident?.status === "IN_REPAIR" && workflow?.allowedActions.includes("COMPLETE_REPAIR") && !submission && !terminal);

  const load = useCallback(async () => {
    setLoading(true); setError("");
    try {
      const provided = suppliedRef.current;
      const [loadedWorkflow, loadedIncident] = await Promise.all([
        provided?.incident.id === incidentId ? Promise.resolve(provided) : api.workflow(incidentId),
        api.incident(incidentId),
      ]);
      if (activeIncident.current !== incidentId) return;
      setWorkflow(loadedWorkflow); setIncident(loadedIncident);
      if (loadedWorkflow.latestRecord && loadedWorkflow.incident.status !== "IN_REPAIR") setSubmission(loadedWorkflow.latestRecord);
      if (canWrite && loadedWorkflow.incident.status === "IN_REPAIR" && loadedWorkflow.allowedActions.includes("COMPLETE_REPAIR")) {
        let loadedDraft = await api.workspaceDraft(incidentId);
        if (!loadedDraft) loadedDraft = await api.createWorkspaceDraft(incidentId);
        if (activeIncident.current !== incidentId) return;
        setDraft(loadedDraft);
        const initial = { ...emptyPayload, ...loadedDraft.payload, confirmedCause: loadedDraft.payload.confirmedCause || loadedIncident.confirmedCause || "", equipmentCode: loadedIncident.equipmentCode, incidentId, alarmOccurrenceIds: loadedIncident.alarmOccurrenceIds };
        setPayload(initial);
        setAcknowledgements({ resultAcknowledged: loadedDraft.resultAcknowledged === true, causeAcknowledged: loadedDraft.causeAcknowledged === true });
        setActionSource(loadedDraft.origin === "CHAT" ? "由你的回報帶入" : loadedDraft.payload.actionTaken?.trim() ? "由工作紀錄帶入" : "手動填寫");
        if (loadedDraft.recordId || loadedDraft.state === "CONFIRMED") {
          const current = await api.confirmation(loadedDraft.id).catch(() => null);
          if (current?.record) { setSubmission(current.record); setConfirmation(current); }
        }
      }
    } catch (cause) { if (activeIncident.current === incidentId) setError(errorText(cause)); }
    finally { if (activeIncident.current === incidentId) setLoading(false); }
  }, [incidentId, canWrite]);

  const loadSources = useCallback(async () => {
    setSourcesLoading(true); setSourcesError("");
    try {
      const result = await api.workspaceReportSources(incidentId);
      if (activeIncident.current === incidentId) setActivities(result);
    } catch { if (activeIncident.current === incidentId) setSourcesError("暫時無法讀取本次工作來源；仍可直接填寫與保存草稿。"); }
    finally { if (activeIncident.current === incidentId) setSourcesLoading(false); }
  }, [incidentId]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => { if (canWrite && workflow?.incident.status === "IN_REPAIR") void loadSources(); }, [canWrite, workflow?.incident.status, workflow?.latestRecord?.id, loadSources]);
  useEffect(() => {
    if (!suppliedWorkflow) return;
    setWorkflow(suppliedWorkflow);
    setIncident((current) => current ? { ...current, ...suppliedWorkflow.incident } : current);
    if (suppliedWorkflow.incident.status !== "IN_REPAIR" && suppliedWorkflow.latestRecord) setSubmission(suppliedWorkflow.latestRecord);
  }, [suppliedWorkflow]);
  useEffect(() => {
    const onNetwork = () => setOnline(navigator.onLine);
    window.addEventListener("online", onNetwork); window.addEventListener("offline", onNetwork);
    return () => { window.removeEventListener("online", onNetwork); window.removeEventListener("offline", onNetwork); };
  }, []);

  const applyDraft = useCallback((value: MaintenanceDraft) => setDraft(value), []);
  const applyPayload = useCallback((value: DraftPayload) => setPayload(value), []);
  const applyAcknowledgements = useCallback((value: DraftAcknowledgements) => setAcknowledgements(value), []);
  const sync = useReportDraft({
    userId: user.id,
    incidentId,
    draft,
    payload,
    acknowledgements,
    enabled: Boolean(draft) && !loading && canEditReport,
    online,
    locked: !canEditReport || Boolean(syncRecord(submission)) || Boolean(confirmation?.record),
    onDraft: applyDraft,
    onPayload: applyPayload,
    onAcknowledgements: applyAcknowledgements,
  });

  const compose = async () => {
    if (!canEditReport || workflowUnavailable || !workflow?.allowedActions.includes("PREPARE_REPORT") || !online || busy) return;
    const pending = await listPending(user.id, incidentId);
    if (pending.length) { setError("此事件有未同步工作紀錄。請先回工作台同步，再使用 AI 整理；你仍可直接編輯報告內容。"); return; }
    setBusy(true); setError(""); setNotice("");
    try {
      const result = await api.composeWorkspaceReport(incidentId);
      if (!result.actionTaken?.trim()) throw new Error("目前工作紀錄不足以整理報告，可直接編輯實際處理內容。");
      setComposePreview(result); setSuggestedCause(result.suggestedCause?.trim() || null);
    } catch (cause) { setError(`${errorText(cause)} 可重試或直接編輯。`); }
    finally { setBusy(false); }
  };

  const adoptSuggestion = () => {
    if (!composePreview) return;
    setPreviousAction(payload.actionTaken || "");
    setPayload((current) => ({ ...current, actionTaken: composePreview.actionTaken }));
    setActionSource("手動填寫"); setComposePreview(null); setNotice("已採用 AI 整理版本；原始工作紀錄仍保留，可還原原稿。");
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!draft || !incident || !workflow || !online) { setError("目前無法連線至伺服器，內容仍留在本頁，恢復連線後可重試。"); return; }
    if (workflowUnavailable) { setError("暫時無法核對維修事件，請等最新狀態恢復後再正式確認；草稿仍可編輯。"); return; }
    if (!workflow.allowedActions.includes("COMPLETE_REPAIR") || controlPending) { setError("控制命令仍在等待設備回覆；請先保存工作紀錄，收到回覆後再完成維修。"); return; }
    if (incident.status !== "IN_REPAIR") { setError("此事件目前不在維修中，請返回工作台確認最新狀態。"); return; }
    const pending = await listPending(user.id, incidentId);
    if (pending.length) { setError("此裝置仍有未同步工作紀錄。請先返回工作台同步後再正式確認。"); return; }
    const latest = await sync.flush();
    if (!latest) { setError(sync.syncError || "草稿尚未同步完成，請稍後重試。"); return; }
    if (!payload.actionTaken?.trim() || payload.actionTaken.trim().length < 2) { setError("請填寫至少 2 個字的實際處理內容。"); return; }
    if (payload.actionTaken.length > 4000) { setError("實際處理內容超過 4000 字，請修正後再確認。"); return; }
    if (payload.causeStatus === "CONFIRMED" && !payload.confirmedCause?.trim()) { setError("原因已選為確認，請填寫已核實的原因或改選尚未確認。"); return; }
    const intent = payload.result === "RESOLVED" ? canCompleteNow ? "COMPLETE_DELIVERY" : "SAVE_REPAIR" : "SAVE_ATTEMPT";
    const requestKey = `report:${latest.id}:${latest.version}:${intent}`;
    setBusy(true); setError(""); setNotice(""); setRecoveredSubmission(false);
    try {
      await sync.markSubmitting(latest.version);
      const result = await api.confirmMaintenanceDraft(latest.id, {
        version: latest.version,
        intent,
        clientRequestId: mutationIdFor(requestKey),
        incidentVersion: workflow.incident.version,
        finalReportAcknowledged: true,
        ...(intent === "COMPLETE_DELIVERY" ? { deliveryConfirmation: { confirmed: true as const } } : {}),
      });
      const saved = result.confirmation?.record || result;
      if (!saved.id) throw new Error(result.confirmation?.message || "伺服器尚未確認正式紀錄，請重新取得狀態後再操作。");
      mutationIds.current.delete(requestKey);
      setSubmission(saved); setConfirmation(result.confirmation || null);
      await sync.completeSubmission();
      const next = await api.workflow(incidentId).catch(() => null);
      if (next) setWorkflow(next);
      setNotice(intent === "COMPLETE_DELIVERY" ? next?.incident.status === "CLOSED" ? "本次維修成果與現場恢復已確認，事件已完成交付。" : "維修成果已保存，請核對最新交付狀態。" : intent === "SAVE_REPAIR" ? `已保存維修成果 ${saved.recordNo}，目前等待設備交付。` : `已保存本次處理紀錄 ${saved.recordNo}，維修仍可繼續。`);
      onWorkflowRefresh?.();
    } catch (cause) {
      const confirmationStatus = await api.confirmation(latest.id).catch(() => null);
      if (confirmationStatus?.record) {
        mutationIds.current.delete(requestKey);
        setSubmission(confirmationStatus.record); setConfirmation(confirmationStatus); setRecoveredSubmission(true); await sync.completeSubmission();
        setNotice(`已從伺服器確認紀錄 ${confirmationStatus.record.recordNo}，沒有重複建立。`);
        const next = await api.workflow(incidentId).catch(() => null); if (next) setWorkflow(next); onWorkflowRefresh?.();
      } else setError(errorText(cause));
    } finally { setBusy(false); }
  };

  const confirmDelivery = async () => {
    if (workflowUnavailable || !workflow?.latestRecord || !workflow.allowedActions.includes("COMPLETE_DELIVERY") || !workflow.delivery.canConfirmDelivery || controlPending || !online || busy) return;
    const requestKey = `delivery:${workflow.latestRecord.id}:${workflow.incident.version}`;
    setBusy(true); setError(""); setNotice("");
    try {
      const next = await api.completeDelivery(incidentId, {
        recordId: workflow.latestRecord.id,
        version: workflow.incident.version,
        clientRequestId: mutationIdFor(requestKey),
        deliveryConfirmation: { confirmed: true },
      });
      mutationIds.current.delete(requestKey); setWorkflow(next); setNotice("已確認設備交付，維修事件已結案。"); onWorkflowRefresh?.();
    } catch (cause) { setError(errorText(cause)); }
    finally { setBusy(false); }
  };

  if (loading) return <section className={embedded ? "wrr-inline" : "page workspace-report-refined"}><LoadingState label="正在載入完成維修資料…" /></section>;
  if (!incident || !workflow) return <section className={embedded ? "wrr-inline" : "page workspace-report-refined"}><ErrorNotice message={error || "無法載入維修事件。"} onRetry={() => void load()} />{!embedded && <Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回工作台</Link>}</section>;

  const isResolved = workflow.incident.status === "RESOLVED";
  const isClosed = workflow.incident.status === "CLOSED";
  const latestRecord = workflow.latestRecord;
  const readOnly = !canEditReport || !draft || draft.state !== "PENDING" || Boolean(sync.conflictDraft);
  const submitLabel = payload.result !== "RESOLVED"
    ? "儲存本次處理紀錄"
    : canCompleteNow
      ? "確認完成（含結案）"
      : "儲存維修成果・等待交付";
  const rootClass = embedded ? "wrr-inline" : "page workspace-report-refined";

  return <section className={rootClass}>
    {!embedded && <div className="wrr-back"><Link to={`/workspace/${incidentId}`}>← 返回維修工作台</Link><span>{incident.incidentNo}</span></div>}
    <header className="wrr-heading"><div>{!embedded && <><h2>{latestRecord ? "本次正式維修紀錄" : "維修完成內容"}</h2><p>{incident.equipmentName || workflow.equipment.name || incident.equipmentCode} · {incident.equipmentCode} · {incident.incidentNo}</p></>}{embedded && <span className="report-section-kicker">{isResolved || isClosed ? "正式維修成果" : "填寫本次處理成果"}</span>}</div>{draft && !submission && <span className={`wrr-sync wrr-sync-${sync.state}`} role="status">{sync.syncLabel}</span>}</header>
    {error && <div className="wrr-error" role="alert"><p>{error}</p>{sync.state === "failed" && <button className="button button-secondary" type="button" onClick={() => void sync.flush()}>重試同步</button>}</div>}
    {notice && <div className="wrr-notice" role="status">{notice}</div>}
    {sync.state === "conflict" && sync.conflictDraft && <section className="wrr-conflict"><h3>草稿版本需要核對</h3><p>只有真正衝突或缺少可靠共同基準的內容需要人工核對。比較差異後再選擇，不會自動改變確認結果。</p><details open><summary>比較本機與伺服器內容</summary>{Array.from(new Set([...Object.keys(payload), ...Object.keys(sync.conflictDraft.payload)])).filter(key => JSON.stringify(payload[key as keyof DraftPayload]) !== JSON.stringify(sync.conflictDraft!.payload[key as keyof DraftPayload])).map(key => <div key={key}><strong>{({actionTaken:"實際處理",notes:"備註",result:"結果",causeStatus:"原因確認狀態",confirmedCause:"確認原因"} as Record<string,string>)[key] || key}</strong><p>本機：{JSON.stringify(payload[key as keyof DraftPayload]) || "未填寫"}</p><p>伺服器：{JSON.stringify(sync.conflictDraft!.payload[key as keyof DraftPayload]) || "未填寫"}</p></div>)}</details><div className="wrr-preview-actions"><button type="button" className="button button-secondary" disabled={busy} onClick={() => void sync.chooseRemote()}>保留伺服器版本</button><button type="button" className="button button-primary" disabled={busy || !online} onClick={() => void sync.chooseLocal()}>保留本機版本並同步</button></div></section>}

    {latestRecord && (isResolved || isClosed) && <section className="wrr-delivery-result" role="status"><div><strong>{isClosed ? "維修已完成・已結案" : "維修完成・待交付"}</strong><span>{latestRecord.recordNo} · {resultLabel(latestRecord.result)} · {timeLabel(latestRecord.confirmedAt)}（台灣時間 UTC+8）</span></div><p>{latestRecord.actionTaken}</p>{!embedded && !isClosed && workflow.blockers.length > 0 && <ul>{workflow.blockers.map((blocker, index) => <li key={`${blocker.code}:${index}`}>{blocker.message}</li>)}</ul>}{!isClosed && <button type="button" className="button button-primary" disabled={workflowUnavailable || !workflow.allowedActions.includes("COMPLETE_DELIVERY") || !workflow.delivery.canConfirmDelivery || controlPending || busy || !online} onClick={() => void confirmDelivery()}>{busy ? "正在確認交付…" : "確認交付並結案"}</button>}{isClosed && <Link className="button button-secondary" to={`/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(latestRecord.id)}`}>查看正式紀錄</Link>}{recoveredSubmission && <p>已核對伺服器提交結果，沒有重複建立紀錄。</p>}</section>}

    {latestRecord && !isResolved && !isClosed && <section className="wrr-saved-attempt" role="status"><strong>已保存 {latestRecord.recordNo}</strong><span>{resultLabel(latestRecord.result)} · {latestRecord.result === "RESOLVED" ? "等待設備交付" : "維修仍可繼續"}</span><Link className="button button-secondary" to={`/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(latestRecord.id)}`}>查看正式紀錄</Link></section>}

    {canEditReport && !submission && <>
      <div className="wrr-report-context"><span>{sourcesLoading ? "正在讀取本次工作來源…" : `本次可參考 ${activitiesForReport.length} 筆工作紀錄`}</span><span>{incident.startedAt ? `維修開始 ${timeLabel(incident.startedAt)}（台灣時間 UTC+8）` : "事件開始時間未提供"}</span><button type="button" className="button button-secondary" disabled={sourcesLoading || !online} onClick={() => void loadSources()}>更新來源</button></div>
      {sourcesError && <p className="wrr-warning" role="status">{sourcesError}</p>}
      {workflowUnavailable && <p className="wrr-warning" role="status">維修狀態尚未同步；草稿仍可編輯，正式確認暫停。</p>}
      {pendingActivityCount > 0 && <p className="wrr-warning" role="status">有工作紀錄尚未同步。可繼續編輯及保存草稿，正式確認前請返回工作台完成同步。</p>}
      {controlPending && <p className="wrr-warning" role="status">控制命令仍在等待設備回覆。你可以繼續編輯並保存草稿；收到回覆前無法正式確認維修或交付。</p>}
      {activitiesForReport.length > 0 && <details className="wrr-work-log"><summary>查看已帶入的工作紀錄（{activitiesForReport.length}）</summary><ol>{activitiesForReport.map((activity) => <li key={activity.id}><span>{activity.kind === "CHECK_RESULT" ? "排查結果" : "工作紀錄"} · {activity.actor || "未提供操作者"} · {timeLabel(activity.occurredAt)}（台灣時間 UTC+8）</span><p>{activityText(activity)}</p></li>)}</ol></details>}
      {workflow.allowedActions.includes("PREPARE_REPORT") && <div className="wrr-ai-row"><button type="button" className="button button-secondary" disabled={!online || busy || workflowUnavailable} onClick={() => void compose()}>{busy ? "正在整理…" : "AI 整理（選用）"}</button><span>可直接修改已帶入內容，不需要使用 AI。</span></div>}
      {composePreview && <section className="wrr-compose-preview"><h3>AI 候選內容</h3><p>依 {composePreview.sourceActivityIds?.length ?? composePreview.activityCount ?? 0} 筆本次工作紀錄整理 · {composePreview.timezone === "Asia/Taipei" ? "台灣時間（UTC+8）" : composePreview.timezone || "時間以伺服器回傳為準"}。以下內容尚未保存，請核對是否符合實際處理。</p><label>目前正文（採用後可還原）<textarea readOnly rows={3} value={payload.actionTaken || ""} /></label><label>AI 候選<textarea readOnly rows={4} value={composePreview.actionTaken} /></label><div className="wrr-preview-actions"><button type="button" className="button button-secondary" onClick={() => setComposePreview(null)}>先不採用</button><button type="button" className="button button-primary" onClick={adoptSuggestion}>以候選內容替換目前正文</button></div></section>}
      {previousAction !== null && <button type="button" className="button button-secondary" disabled={busy || readOnly} onClick={() => { setPayload(current => ({ ...current, actionTaken: previousAction })); setPreviousAction(null); setNotice("已還原採用前的正文。"); }}>還原採用前正文</button>}
      <ReportConfirmForm payload={payload} acknowledgements={acknowledgements} actionSource={actionSource} suggestedCause={suggestedCause} previousCause={incident.confirmedCause} startedAt={incident.startedAt} readOnly={readOnly} busy={busy} onChange={setPayload} onAcknowledgements={setAcknowledgements} onSubmit={(event) => void submit(event)} syncLabel={sync.syncLabel} syncError={sync.state === "failed" || sync.state === "memory" ? sync.syncError : ""} submitLabel={controlPending ? "等待設備回覆" : submitLabel} submitDisabled={controlPending || workflowUnavailable} />
      {sync.state === "memory" && <p className="wrr-warning" role="status">內容僅暫存在此頁，重新整理可能遺失。請複製尚未同步的文字並保持頁面。</p>}
    </>}

    {isClosed && !latestRecord && <p className="wrr-warning">事件已結案，目前沒有可顯示的正式紀錄。</p>}
    {!latestRecord && !canEditReport && !isClosed && <div className="wrr-warning"><strong>目前無法編輯完成內容</strong><p>請返回工作台確認事件狀態。</p><Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回工作台</Link></div>}
  </section>;
}

function activityText(activity: IncidentActivity) {
  const payload = activity.payload || {};
  if (typeof payload.text === "string") return payload.text;
  if (typeof payload.description === "string") return payload.description;
  if (typeof payload.note === "string") return payload.note;
  if (typeof payload.result === "string") return `檢查結果：${({ NORMAL: "正常", ABNORMAL: "異常", SKIPPED: "未檢查" } as Record<string, string>)[payload.result] || payload.result}`;
  return "維修工作紀錄已更新";
}

function resultLabel(result: MaintenanceRecord["result"]) { return ({ RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" })[result]; }
function syncRecord(value: MaintenanceRecord | null) { return value?.id || null; }
function errorText(cause: unknown) { return cause instanceof ApiError ? cause.message : cause instanceof Error ? cause.message : "無法保存維修內容，請重試。"; }
