import { useCallback, useEffect, useRef, useState, type FormEvent } from "react";
import { Link, useParams } from "react-router";
import { api, ApiError } from "../api";
import { ErrorNotice, LoadingState } from "../components/LoadingState";
import { ReportConfirmForm } from "../components/maintenance/ReportConfirmForm";
import { listPending } from "../lib/workspaceOutbox";
import { LocalReportRecovery } from "../components/maintenance/LocalReportRecovery";
import { useReportDraft, type DraftAcknowledgements } from "../lib/useReportDraft";
import { applyReportCandidate, extractExplicitCause, reconcileReportSources, reportSourceText, containsReportSourceText } from "../lib/reportContent";
import { timeLabel } from "../lib/presentation";
import { draftFieldLabel, draftFieldValue } from "../lib/reportPresentation";
import type { DraftPayload, Incident, IncidentActivity, MaintenanceDraft, MaintenanceRecord, User, WorkflowSnapshot } from "../types";

type Props = { user: User; embedded?: boolean; active?: boolean; newWork?: {id:string;text:string}[]; workflow?: WorkflowSnapshot; workflowUnavailable?: boolean; onAttemptSaved?: () => void; onWorkflowRefresh?: () => void };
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
type ComposeResult = { actionTaken: string; suggestedCause?: string | null };
const emptyPayload: DraftPayload = { causeStatus: "UNCONFIRMED", confirmedCause: "", actionTaken: "", result: "UNKNOWN", notes: "" };
const emptyAcknowledgements: DraftAcknowledgements = { resultAcknowledged: false, causeAcknowledged: false };

// 比對完整正式業務欄位，不因物件鍵順序、空選填欄位或 ISO 時區格式不同而誤判。
function reviewedPayload(value: DraftPayload): string {
  const instant=(v?:string|null)=>v ? (Number.isFinite(Date.parse(v)) ? new Date(v).toISOString() : v) : null;
  return JSON.stringify({
    equipmentCode:value.equipmentCode??null, incidentId:value.incidentId??null,
    alarmOccurrenceIds:[...(value.alarmOccurrenceIds||[])].sort(),
    sourceActivityIds:value.sourceActivityIds===undefined?null:[...value.sourceActivityIds].sort(),
    causeStatus:value.causeStatus??"UNCONFIRMED",
    confirmedCause:value.causeStatus==="CONFIRMED"?(value.confirmedCause||"").trim():"",
    actionTaken:(value.actionTaken||"").trim(), result:value.result??"UNKNOWN",
    notes:(value.notes||"").trim(), startedAt:instant(value.startedAt), finishedAt:instant(value.finishedAt),
    downtimeMinutes:value.downtimeMinutes??null,
    feedback:value.feedback?{helpful:value.feedback.helpful??null,comment:(value.feedback.comment||"").trim()}:null,
  });
}

export function WorkspaceReportPage({ user, embedded = false, active = true, newWork, workflow: suppliedWorkflow, workflowUnavailable = false, onAttemptSaved, onWorkflowRefresh }: Props) {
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
  const [actionSource, setActionSource] = useState<"AI 已整理，請核對" | "由工作紀錄帶入" | "由你的回報帶入" | "手動填寫">("由工作紀錄帶入");
  const [composePreview, setComposePreview] = useState<ComposeResult | null>(null);
  const initialDraftUpdatedAt = useRef<string | undefined>(undefined);
  const sourceSequence = useRef(0);
  const [previousAction, setPreviousAction] = useState<string | null>(null);
  const [suggestedCause, setSuggestedCause] = useState<string | null>(null);
  const composeSource = useRef("");
  const operation = useRef(false);
  const payloadRef = useRef(payload);
  payloadRef.current = payload;
  const [submission, setSubmission] = useState<MaintenanceRecord | null>(null);
  const [unavailableOwnerRecord,setUnavailableOwnerRecord]=useState<MaintenanceRecord|null>(null);
  const [ownerRecoveryError,setOwnerRecoveryError]=useState("");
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
  const canEditReport = Boolean(canWrite && incident?.status === "IN_REPAIR" && workflow?.allowedActions.includes("COMPLETE_REPAIR") && !draft?.recordId && !submission && !terminal && !unavailableOwnerRecord && !ownerRecoveryError);

  const load = useCallback(async () => {
    setLoading(true); setError("");setOwnerRecoveryError("");setUnavailableOwnerRecord(null);
    try {
      const provided = suppliedRef.current;
      const [loadedWorkflow, loadedIncident] = await Promise.all([
        provided?.incident.id === incidentId ? Promise.resolve(provided) : api.workflow(incidentId),
        api.incident(incidentId),
      ]);
      if (activeIncident.current !== incidentId) return;
      setWorkflow(loadedWorkflow); setIncident(loadedIncident);
      if (loadedWorkflow.latestRecord && loadedWorkflow.incident.status !== "IN_REPAIR") setSubmission(loadedWorkflow.latestRecord);
      if(canWrite && loadedWorkflow.latestRecord){
        try{
          const recoverable=await api.unavailableOwnerSubmission(incidentId);
          if(activeIncident.current!==incidentId)return;
          setUnavailableOwnerRecord(recoverable);
          if(recoverable)return;
        }catch(cause){
          if(activeIncident.current!==incidentId)return;
          setOwnerRecoveryError(errorText(cause));return;
        }
      }
      if (canWrite && loadedWorkflow.incident.status === "IN_REPAIR" && loadedWorkflow.allowedActions.includes("COMPLETE_REPAIR")) {
        let loadedDraft = await api.workspaceDraft(incidentId);
        if (!loadedDraft || (!loadedDraft.recordId && loadedDraft.state === "PENDING" && Date.parse(loadedDraft.expiresAt) <= Date.now())) loadedDraft = await api.createWorkspaceDraft(incidentId);
        if (activeIncident.current !== incidentId) return;
        if (!loadedDraft) { setError("案件狀態已變更，請重新核對最新工作狀態。"); return; }
        initialDraftUpdatedAt.current = loadedDraft.updatedAt;
        setDraft(loadedDraft);
        const initial = { ...emptyPayload, ...loadedDraft.payload, confirmedCause: loadedDraft.payload.confirmedCause ?? "", equipmentCode: loadedIncident.equipmentCode, incidentId, alarmOccurrenceIds: loadedIncident.alarmOccurrenceIds };
        setPayload(initial);
        setAcknowledgements({ resultAcknowledged: loadedDraft.resultAcknowledged === true, causeAcknowledged: loadedDraft.causeAcknowledged === true });
        setActionSource(loadedDraft.origin === "CHAT" ? "由你的回報帶入" : loadedDraft.payload.actionTaken?.trim() ? "由工作紀錄帶入" : "手動填寫");
        if (loadedDraft.recordId || loadedDraft.state === "CONFIRMED") {
          const current = await api.confirmation(loadedDraft.id).catch(() => null);
          if (current?.record) { setSubmission(current.record); setConfirmation(current); }
          else if (loadedDraft.recordId) setError("正式紀錄已建立，但暫時無法讀取提交狀態；請重試。");
        }
      }
    } catch (cause) { if (activeIncident.current === incidentId) setError(errorText(cause)); }
    finally { if (activeIncident.current === incidentId) setLoading(false); }
  }, [incidentId, canWrite]);

  const loadSources = useCallback(async () => {
    const sequence=++sourceSequence.current; setSourcesLoading(true); setSourcesError("");
    try {
      const result = await api.workspaceReportSources(incidentId);
      if (activeIncident.current === incidentId && sequence===sourceSequence.current) setActivities(result);
    } catch { if (activeIncident.current === incidentId && sequence===sourceSequence.current) setSourcesError("暫時無法讀取本次工作來源；仍可直接填寫與保存草稿。"); }
    finally { if (activeIncident.current === incidentId && sequence===sourceSequence.current) setSourcesLoading(false); }
  }, [incidentId]);
  useEffect(() => { void load(); }, [load]);
  useEffect(() => { if (active && canWrite && workflow?.incident.status === "IN_REPAIR") void loadSources(); }, [active, canWrite, workflow?.incident.status, workflow?.latestRecord?.id, workflow?.incident.updatedAt, newWork?.length, loadSources]);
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
  const applyPayload = useCallback((value: DraftPayload) => { payloadRef.current = value; setPayload(value); setComposePreview(null); setSuggestedCause(null); }, []);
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

  useEffect(()=>{if(active&&draft&&canEditReport&&!sync.recovering&&online)void sync.refreshRemote();},[active,draft?.id,canEditReport,sync.recovering,online,sync.refreshRemote]);

  // 以伺服器的本輪來源為準，避免重新開啟既有草稿時遺漏新增紀錄。
  const reconcileSources = (sources: IncidentActivity[]) => {
    const previous = payloadRef.current;
    const next = reconcileReportSources(previous, sources, initialDraftUpdatedAt.current);
    if (next === previous) return false;
    payloadRef.current = next; setPayload(next); setComposePreview(null); setSuggestedCause(null);
    setActionSource("由工作紀錄帶入"); setNotice("已帶入新增工作紀錄，請核對目前正文。");
    return true;
  };
  useEffect(() => {
    if (!active || !draft || !canEditReport || sync.recovering || sync.conflictDraft || busy || sourcesLoading || sourcesError) return;
    reconcileSources(activities);
  }, [active, activities, draft?.id, canEditReport, sync.recovering, sync.conflictDraft, busy, sourcesLoading, sourcesError]);

  const sourceIdsOutsideRound = (payload.sourceActivityIds || []).filter(id => !activities.some(source => source.id === id));
  const staleSources = !sourcesLoading && !sourcesError && sourceIdsOutsideRound.length > 0;
  const reviewCurrentSources = () => {
    const current = payloadRef.current;
    const next = { ...current, sourceActivityIds: (current.sourceActivityIds || []).filter(id => activities.some(source => source.id === id)) };
    payloadRef.current = next; setPayload(next);
    setNotice("已重新核對來源範圍，請確認正文只記錄本輪實際工作。");
  };
  const untrackedSources = draft && payload.sourceActivityIds === undefined
    ? activities.filter(source => { const text=reportSourceText(source); return text && !containsReportSourceText(source.kind==="REPORT_REQUESTED"?payload.notes||"":payload.actionTaken||"",text); })
    : [];
  const reviewLegacySources = (append: boolean) => {
    if (busy || sync.recovering || sync.conflictDraft || !canEditReport) return;
    const current = payloadRef.current;
    const next = append ? reconcileReportSources({...current,sourceActivityIds:[]},activities) : {...current,sourceActivityIds:activities.map(item=>item.id)};
    payloadRef.current=next;setPayload(next);setComposePreview(null);setSuggestedCause(null);
    setNotice(append?"已帶入尚未核對的來源，請確認正文。":"已保留核對後正文。");
  };

  // 初次核對時呈現正文中的原因；已明確選擇尚未確認時不重新帶入。
  useEffect(() => {
    if (!canEditReport || !draft || sync.recovering || sync.conflictDraft || busy || acknowledgements.causeAcknowledged || payload.causeStatus === "CONFIRMED") return;
    const cause = extractExplicitCause(payload.actionTaken);
    if (cause) { const next: DraftPayload = { ...payload, causeStatus: "CONFIRMED", confirmedCause: cause }; payloadRef.current = next; setPayload(next); }
  }, [canEditReport, draft, sync.recovering, sync.conflictDraft, busy, acknowledgements.causeAcknowledged, payload]);

  const compose = async () => {
    if (!canEditReport || workflowUnavailable || !workflow?.allowedActions.includes("PREPARE_REPORT") || !online || operation.current || sync.state === "conflict" || sync.recovering) return;
    const source = payloadRef.current.actionTaken || "";
    if (source.trim().length < 2 || source.length > 10000) { setError("請先填寫 2 至 10000 字的實際維修內容。"); return; }
    operation.current = true; setBusy(true);
    try {
    const pending = await listPending(user.id, incidentId);
    if (pending.length) { setError("此事件有未同步工作紀錄。請先回工作台同步，再使用 AI 整理；你仍可直接編輯報告內容。"); return; }
    setError(""); setNotice("");
      const result = await api.composeWorkspaceReport(incidentId, source);
      if (!result.actionTaken?.trim()) throw new Error("目前工作紀錄不足以整理報告，可直接編輯實際處理內容。");
      if (activeIncident.current !== incidentId) return;
      composeSource.current = source;
      setComposePreview(result);
    } catch (cause) { setError(`${errorText(cause)} 可重試或直接編輯。`); }
    finally { operation.current = false; setBusy(false); }
  };

  const adoptSuggestion = () => {
    if (!composePreview || operation.current || sync.recovering || sync.conflictDraft || !canEditReport) return;
    if ((payloadRef.current.actionTaken || "") !== composeSource.current) { setComposePreview(null); setError("正文已變更，請重新整理，避免覆蓋你的新內容。"); return; }
    setPreviousAction(payloadRef.current.actionTaken || "");
    const next = applyReportCandidate(payloadRef.current, composePreview.actionTaken);
    payloadRef.current = next; setPayload(next);
    setSuggestedCause(composePreview.suggestedCause?.trim() || null);
    if (next.causeStatus !== payload.causeStatus) setAcknowledgements(current => ({ ...current, causeAcknowledged: false }));
    setActionSource("AI 已整理，請核對"); setComposePreview(null); setNotice("已將核對內容替換至實際維修內容；原始工作紀錄仍保留，可還原原稿。");
    window.requestAnimationFrame(() => document.getElementById("rcf-action")?.focus({ preventScroll: true }));
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (operation.current || sync.recovering || sync.conflictDraft || !canEditReport) return;
    if (composePreview) { setError("請先採用或取消 AI 候選，確保送出的就是目前核對的正文。"); return; }
    if (!draft || !incident || !workflow || !online) { setError("目前無法連線至伺服器，內容仍留在本頁，恢復連線後可重試。"); return; }
    if (workflowUnavailable) { setError("暫時無法核對維修事件，請等最新狀態恢復後再正式確認；草稿仍可編輯。"); return; }
    if (!workflow.allowedActions.includes("COMPLETE_REPAIR") || controlPending) { setError("控制命令仍在等待設備回覆；請先保存工作紀錄，收到回覆後再完成維修。"); return; }
    if (incident.status !== "IN_REPAIR") { setError("此事件目前不在維修中，請返回工作台確認最新狀態。"); return; }
    const target = structuredClone(payloadRef.current);
    const reviewed = reviewedPayload(target);
    if (!target.actionTaken?.trim() || target.actionTaken.trim().length < 2) { setError("請填寫至少 2 個字的實際處理內容。"); return; }
    if (target.actionTaken.length > 10000 || (target.notes?.length||0)>4000) { setError("實際維修內容上限 10000 字、補充紀錄上限 4000 字，原始工作紀錄仍保留。請核對並精簡正文後確認。"); return; }
    if (target.causeStatus === "CONFIRMED" && !target.confirmedCause?.trim()) { setError("原因已選為確認，請核對已核實原因或改選尚未確認。"); return; }
    operation.current = true; setBusy(true); setError(""); setNotice(""); setRecoveredSubmission(false);
    let latest: MaintenanceDraft | null = null;
    let requestKey = "";
    try {
      const pending = await listPending(user.id, incidentId);
      if (pending.length) { setError("此裝置仍有未同步工作紀錄。請先返回工作台同步後再正式確認。"); return; }
      const sourceCheck=++sourceSequence.current;
      const freshSources = await api.workspaceReportSources(incidentId);
      if(sourceCheck!==sourceSequence.current){setError("工作來源正在更新，請重新核對後確認。");return;}
      setActivities(freshSources);setSourcesLoading(false);setSourcesError("");
      if ((target.sourceActivityIds || []).some(id=>!freshSources.some(source=>source.id===id))) {
        setError("部分來源已由其他成果使用，請重新核對本輪來源及正文。"); return;
      }
      if (reconcileSources(freshSources)) { setError("本次工作有新增來源，已帶入正文，請重新核對後確認。"); return; }
      if (payloadRef.current.sourceActivityIds === undefined && freshSources.some(source => { const text=reportSourceText(source); return text && !containsReportSourceText(source.kind==="REPORT_REQUESTED"?target.notes||"":target.actionTaken||"",text); })) { setError("舊草稿仍有未核對的工作來源，請先確認是否帶入。"); return; }
      latest = await sync.flush();
      if (!latest) { setError("草稿尚未同步完成，請稍後重試。"); return; }
      // 正式提交只能使用伺服器已保存且與眼前正文相符的同一版本。
      const savedPayload = latest.payload;
      if (latest.recordId || latest.state !== "PENDING" || reviewedPayload(savedPayload)!==reviewed || reviewedPayload(payloadRef.current)!==reviewed) { setError("草稿內容已變更，請核對完整內容後再確認。"); return; }
      const intent = savedPayload.result === "RESOLVED" ? canCompleteNow ? "COMPLETE_DELIVERY" : "SAVE_REPAIR" : "SAVE_ATTEMPT";
      requestKey = `report:${latest.id}:${latest.version}:${intent}`;
      await sync.markSubmitting(latest.version);
      if(reviewedPayload(payloadRef.current)!==reviewed){setError("確認期間內容已更新，請重新核對。");return;}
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
      const submittedStatus = result.confirmation || await api.confirmation(latest.id).catch(() => null);
      setSubmission(saved); setConfirmation(submittedStatus);
      if (submittedStatus?.phase === "COMPLETE") await sync.completeSubmission();
      const next = await api.workflow(incidentId).catch(() => null);
      if (next) setWorkflow(next);
      setNotice(next?.incident.status === "IN_REPAIR" && saved.result==="RESOLVED" ? submittedStatus?.message || "正式紀錄已保留；請核對最新工作並繼續維修。" : intent === "COMPLETE_DELIVERY" ? next?.incident.status === "CLOSED" ? "本次維修成果與現場恢復已確認，事件已完成交付。" : "維修成果已保存，請核對最新交付狀態。" : intent === "SAVE_REPAIR" ? `已保存維修成果 ${saved.recordNo}，目前等待設備交付。` : `已保存本次處理紀錄 ${saved.recordNo}，維修仍可繼續。`);
      onWorkflowRefresh?.();
      if (submittedStatus?.phase === "COMPLETE" && (intent === "SAVE_ATTEMPT" || next?.incident.status === "IN_REPAIR")) onAttemptSaved?.();
    } catch (cause) {
      const confirmationStatus = latest ? await api.confirmation(latest.id).catch(() => null) : null;
      if (confirmationStatus?.record) {
        mutationIds.current.delete(requestKey);
        setSubmission(confirmationStatus.record); setConfirmation(confirmationStatus); setRecoveredSubmission(true); if (confirmationStatus.phase === "COMPLETE") await sync.completeSubmission();
        setNotice(confirmationStatus.phase === "COMPLETE" ? `已從伺服器確認紀錄 ${confirmationStatus.record.recordNo}，沒有重複建立。` : `已保存正式紀錄 ${confirmationStatus.record.recordNo}；尚有提交步驟待完成。`);
        const next = await api.workflow(incidentId).catch(() => null); if (next) setWorkflow(next); onWorkflowRefresh?.();
        if (confirmationStatus.phase === "COMPLETE" && (confirmationStatus.record.result !== "RESOLVED" || next?.incident.status==="IN_REPAIR")) onAttemptSaved?.();
      } else {setError(errorText(cause));if(cause instanceof ApiError&&cause.status===409)void sync.refreshRemote();}
    } finally { operation.current = false; setBusy(false); }
  };

  const recoverSubmission = async () => {
    if (!draft || !online || operation.current) return;
    operation.current = true; setBusy(true); setError("");
    try {
      const remote = await api.draft(draft.id);
      if (!remote.recordId) { setError("尚未找到正式紀錄，請重新載入核對。"); return; }
      await api.chat.confirmDraft(remote.id, remote.version);
      const status = await api.confirmation(remote.id);
      setDraft(await api.draft(remote.id)); setConfirmation(status); setSubmission(status.record);
      if (status.phase === "COMPLETE") await sync.completeSubmission();
      setNotice(status.message);
      onWorkflowRefresh?.();
      const next = await api.workflow(incidentId); setWorkflow(next);
      if (status.phase === "COMPLETE" && status.record && (status.record.result !== "RESOLVED" || next.incident.status==="IN_REPAIR")) onAttemptSaved?.();
    } catch (cause) { setError(errorText(cause)); }
    finally { operation.current = false; setBusy(false); }
  };

  const recoverUnavailableOwner=async()=>{
    if(!unavailableOwnerRecord || operation.current || !online)return;
    operation.current=true;setBusy(true);setError("");
    try{
      await api.recoverUnavailableOwnerSubmission(incidentId,unavailableOwnerRecord.id);
      const next=await api.workflow(incidentId);
      if(activeIncident.current!==incidentId)return;
      setWorkflow(next);setIncident(current=>current?{...current,...next.incident}:current);
      setUnavailableOwnerRecord(null);setDraft(null);setConfirmation(null);setSubmission(next.incident.status==="IN_REPAIR"?null:next.latestRecord);
      setNotice("已完成原紀錄剩餘提交步驟，未改寫原維修成果。");
      onWorkflowRefresh?.();
      if(next.incident.status==="IN_REPAIR") {
        if(onAttemptSaved)onAttemptSaved();
        else { suppliedRef.current=next; await load(); }
      }
    }catch(cause){if(activeIncident.current===incidentId)setError(errorText(cause));}
    finally{operation.current=false;setBusy(false);}
  };

  const confirmDelivery = async () => {
    if (unavailableOwnerRecord || ownerRecoveryError || (draft && (draft.recordId || submission) && confirmation?.phase !== "COMPLETE") || workflowUnavailable || !workflow?.latestRecord || !workflow.allowedActions.includes("COMPLETE_DELIVERY") || !workflow.delivery.canConfirmDelivery || controlPending || !online || operation.current) return;
    operation.current = true;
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
    finally { operation.current = false; setBusy(false); }
  };

  if (loading) return <section className={embedded ? "wrr-inline" : "page workspace-report-refined"}><LoadingState label="正在載入完成維修資料…" /></section>;
  if (!incident || !workflow) return <section className={embedded ? "wrr-inline" : "page workspace-report-refined"}><ErrorNotice message={error || "無法載入維修事件。"} onRetry={() => void load()} />{!embedded && <Link className="button button-secondary" to={`/workspace/${incidentId}`}>返回工作台</Link>}{canWrite && <LocalReportRecovery key={`${user.id}:${incidentId}`} userId={user.id} incidentId={incidentId} active={active} refreshKey="offline"/>}</section>;

  const isResolved = workflow.incident.status === "RESOLVED";
  const isClosed = workflow.incident.status === "CLOSED";
  const latestRecord = workflow.latestRecord;
  const readOnly = !canEditReport || !draft || draft.state !== "PENDING" || Boolean(sync.conflictDraft) || sync.state === "conflict" || sync.recovering;
  const submitLabel = payload.result !== "RESOLVED"
    ? "儲存本次處理紀錄"
    : canCompleteNow
      ? "確認完成（含結案）"
      : "儲存維修成果・等待交付";
  const rootClass = embedded ? "wrr-inline" : "page workspace-report-refined";

  return <section className={rootClass}>
    {!embedded && <div className="wrr-back"><Link to={`/workspace/${incidentId}`}>← 返回維修工作台</Link><span>{incident.incidentNo}</span></div>}
    <header className="wrr-heading"><div>{!embedded && <><h2>{latestRecord ? "本次正式維修紀錄" : "維修完成內容"}</h2><p>{incident.equipmentName || workflow.equipment.name || incident.equipmentCode} · {incident.equipmentCode} · {incident.incidentNo}</p></>}{embedded && <span className="report-section-kicker">{isResolved || isClosed ? "正式維修成果" : "核對維修成果"}</span>}</div>{draft && !submission && <span className={`wrr-sync wrr-sync-${sync.state}`} role="status">{sync.syncLabel}</span>}</header>
    {error && <div className="wrr-error" role="alert"><p>{error}</p>{sync.state === "failed" && <button className="button button-secondary" type="button" onClick={() => void sync.flush()}>重試同步</button>}</div>}
    {notice && <div className="wrr-notice" role="status">{notice}</div>}
    {draft && (submission || draft.recordId) && confirmation?.phase !== "COMPLETE" && <section className="wrr-warning" role="status"><strong>正式紀錄已建立，尚待確認提交完成</strong><p>{confirmation?.message || "目前無法確認剩餘步驟的狀態。原紀錄不會重複建立。"}</p><button type="button" className="button button-primary" disabled={busy || !online} onClick={()=>void recoverSubmission()}>續作原提交</button></section>}
    {ownerRecoveryError&&<ErrorNotice message={ownerRecoveryError} onRetry={()=>void load()}/>}
    {unavailableOwnerRecord&&<section className="wrr-warning" role="status"><strong>原確認者目前無法操作，正式紀錄尚待續作</strong>
      <p>{unavailableOwnerRecord.recordNo} · {unavailableOwnerRecord.confirmedBy||"原確認者未提供"}</p>
      <p>{unavailableOwnerRecord.actionTaken}</p>
      <p>此操作只完成已保存的正式紀錄與回饋，不會修改原內容或直接結案。</p>
      <button type="button" className="button button-primary" disabled={busy||!online} onClick={()=>void recoverUnavailableOwner()}>續作原正式紀錄</button></section>}
    {canWrite && <LocalReportRecovery key={`${user.id}:${incidentId}`} userId={user.id} incidentId={incidentId}
      active={active} currentEditableId={canEditReport && draft?.state==="PENDING" && !draft.recordId ? draft.id : undefined}
      refreshKey={`${draft?.id || ""}:${draft?.state || ""}:${submission?.id || ""}:${sync.state}`}/>}
    {sync.recovering && <p className="wrr-warning" role="status">正在恢復此裝置尚未同步的內容…</p>}
    {sync.state === "conflict" && sync.conflictDraft && <section className="wrr-conflict"><h3>草稿版本需要核對</h3><p>{sync.conflictDraft.recordId?"正式紀錄已建立，不能覆蓋。請先複製仍需要的本機文字，再選擇保留正式紀錄。":"只有真正衝突或缺少可靠共同基準的內容需要人工核對。比較差異後再選擇，不會自動改變確認結果。"}</p><details open><summary>比較本機與伺服器內容</summary>{Array.from(new Set([...Object.keys(payload), ...Object.keys(sync.conflictDraft.payload)])).filter(key => JSON.stringify(payload[key as keyof DraftPayload]) !== JSON.stringify(sync.conflictDraft!.payload[key as keyof DraftPayload])).map(key => <div key={key}><strong>{draftFieldLabel(key)}</strong><p>本機：{draftFieldValue(key,payload[key as keyof DraftPayload],workflow.linkedAlarms)}</p><p>伺服器：{draftFieldValue(key,sync.conflictDraft!.payload[key as keyof DraftPayload],workflow.linkedAlarms)}</p></div>)}</details><div className="wrr-preview-actions"><button type="button" className="button button-secondary" disabled={busy} onClick={() => void sync.chooseRemote()}>{sync.conflictDraft.recordId?"放棄本機未提交修改":"保留伺服器版本"}</button>{!sync.conflictDraft.recordId&&<button type="button" className="button button-primary" disabled={busy || !online} onClick={() => void sync.chooseLocal()}>保留本機版本並同步</button>}</div></section>}

    {latestRecord && (isResolved || isClosed) && <section className="wrr-delivery-result" role="status"><div><strong>{isClosed ? "維修已完成・已結案" : "維修完成・待交付"}</strong><span>{latestRecord.recordNo} · {resultLabel(latestRecord.result)} · {timeLabel(latestRecord.confirmedAt)}（台灣時間 UTC+8）</span></div><p>{latestRecord.actionTaken}</p>{latestRecord.confirmedCause && <p><strong>已確認原因：</strong>{latestRecord.confirmedCause}</p>}{!embedded && !isClosed && workflow.blockers.length > 0 && <ul>{workflow.blockers.map((blocker, index) => <li key={`${blocker.code}:${index}`}>{blocker.message}</li>)}</ul>}{!isClosed && <button type="button" className="button button-primary" disabled={Boolean(unavailableOwnerRecord||ownerRecoveryError) || (Boolean(draft && (draft.recordId || submission)) && confirmation?.phase !== "COMPLETE") || workflowUnavailable || !workflow.allowedActions.includes("COMPLETE_DELIVERY") || !workflow.delivery.canConfirmDelivery || controlPending || busy || !online} onClick={() => void confirmDelivery()}>{busy ? "正在確認交付…" : "確認交付並結案"}</button>}{isClosed && <Link className="button button-secondary" to={`/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(latestRecord.id)}`}>查看正式紀錄</Link>}{recoveredSubmission && <p>已核對伺服器提交結果，沒有重複建立紀錄。</p>}</section>}

    {latestRecord && !isResolved && !isClosed && <section className="wrr-saved-attempt" role="status"><strong>已保存 {latestRecord.recordNo}</strong><span>{resultLabel(latestRecord.result)} · {latestRecord.result === "RESOLVED" ? "等待設備交付" : "維修仍可繼續"}</span><Link className="button button-secondary" to={`/maintenance/${incidentId}?tab=reports&record=${encodeURIComponent(latestRecord.id)}`}>查看正式紀錄</Link></section>}

    {canEditReport && !submission && !unavailableOwnerRecord && !ownerRecoveryError && <>
      <div className="wrr-report-context"><span>{sourcesLoading ? "正在讀取本次工作來源…" : `本次可參考 ${activitiesForReport.length} 筆工作紀錄`}</span><span>{incident.startedAt ? `維修開始 ${timeLabel(incident.startedAt)}（台灣時間 UTC+8）` : "事件開始時間未提供"}</span><button type="button" className="button button-secondary" disabled={sourcesLoading || !online} onClick={() => void loadSources()}>更新來源</button></div>
      {sourcesError && <p className="wrr-warning" role="status">{sourcesError}</p>}
      {workflowUnavailable && <p className="wrr-warning" role="status">維修狀態尚未同步；草稿仍可編輯，正式確認暫停。</p>}
      {pendingActivityCount > 0 && <p className="wrr-warning" role="status">有工作紀錄尚未同步。可繼續編輯及保存草稿，正式確認前請返回工作台完成同步。</p>}
      {controlPending && <p className="wrr-warning" role="status">控制命令仍在等待設備回覆。你可以繼續編輯並保存草稿；收到回覆前無法正式確認維修或交付。</p>}
      {activities.length > 0 && <details className="wrr-work-log"><summary>查看本輪工作來源（{activities.length}）</summary><ol>{activities.map((activity) => <li key={activity.id}><span>{activity.kind === "CHECK_RESULT" ? "排查結果" : activity.kind==="REPORT_REQUESTED"?"現場觀察":"工作紀錄"} · {activity.actor || "未提供操作者"} · {timeLabel(activity.occurredAt)}（台灣時間 UTC+8）</span><p>{reportSourceText(activity)||activityText(activity)}</p></li>)}</ol></details>}
      {staleSources&&<section className="wrr-warning" role="alert"><strong>本輪工作來源已變更</strong><p>其他成果可能已使用部分工作來源。請核對正文是否仍符合本輪實際工作，再確認新的來源範圍。</p><button type="button" className="button button-secondary" disabled={busy||readOnly} onClick={reviewCurrentSources}>重新核對本輪來源</button></section>}
      {untrackedSources.length>0&&<section className="wrr-warning"><strong>舊草稿有 {untrackedSources.length} 筆來源尚未追蹤</strong><p>既有正文可能已摘要這些紀錄。可帶入未包含文字，或核對來源後保留目前正文。</p><div className="wrr-preview-actions"><button type="button" className="button button-secondary" disabled={busy||readOnly} onClick={()=>reviewLegacySources(true)}>補入來源</button><button type="button" className="button button-secondary" disabled={busy||readOnly} onClick={()=>reviewLegacySources(false)}>已核對，保留目前正文</button></div></section>}
      <ReportConfirmForm payload={payload} acknowledgements={acknowledgements} actionSource={actionSource} active={active} suggestedCause={extractExplicitCause(payload.actionTaken) || suggestedCause} actionTools={<div className="report-action-tools">{workflow.allowedActions.includes("PREPARE_REPORT") && <div className="wrr-ai-row"><button type="button" className="button button-secondary" disabled={readOnly || !online || busy || workflowUnavailable || (payload.actionTaken || "").trim().length < 2} onClick={() => void compose()}>{busy && !composePreview ? "處理中…" : "AI 整理（選用）"}</button><span>只整理上方目前正文，不改變實際結果。</span></div>}{composePreview && <section className="wrr-compose-preview"><h3>核對整理內容</h3><p>採用後會替換上方正文，不會自動儲存正式紀錄。</p><textarea readOnly rows={5} aria-label="AI 整理候選" value={composePreview.actionTaken} />{composePreview.suggestedCause && <p>原因候選：{composePreview.suggestedCause}（由工程師確認）</p>}<div className="wrr-preview-actions"><button type="button" className="button button-secondary" onClick={() => setComposePreview(null)}>不採用</button><button type="button" className="button button-primary" disabled={readOnly || busy} onClick={adoptSuggestion}>採用核對後內容（替換目前文字）</button></div></section>}{previousAction !== null && <button type="button" className="button button-secondary" disabled={busy || readOnly} onClick={() => { const next = applyReportCandidate(payloadRef.current, previousAction); payloadRef.current = next; setPayload(next); setSuggestedCause(null); setComposePreview(null); setPreviousAction(null); setActionSource("手動填寫"); setNotice("已還原採用前正文。"); }}>還原採用前正文</button>}</div>} previousCause={incident.confirmedCause} startedAt={incident.startedAt} readOnly={readOnly} busy={busy} onChange={(next) => { if (operation.current || sync.recovering || sync.conflictDraft || readOnly) return; const previous = payloadRef.current; if (next.actionTaken !== previous.actionTaken) { const derived = applyReportCandidate(previous, next.actionTaken || ""); if (derived.causeStatus !== previous.causeStatus) { next = { ...next, causeStatus: derived.causeStatus, confirmedCause: derived.confirmedCause }; setAcknowledgements(current => ({ ...current, causeAcknowledged: false })); } setComposePreview(null); setSuggestedCause(null); setActionSource("手動填寫"); } payloadRef.current = next; setPayload(next); }} onAcknowledgements={setAcknowledgements} onSubmit={(event) => void submit(event)} syncLabel={sync.syncLabel} syncError={sync.state === "failed" || sync.state === "memory" ? sync.syncError : ""} submitLabel={controlPending ? "等待設備回覆" : submitLabel} submitDisabled={controlPending || workflowUnavailable || Boolean(composePreview) || !online || sourcesLoading || Boolean(sourcesError) || staleSources || Boolean(untrackedSources.length)} />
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
