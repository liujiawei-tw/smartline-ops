import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { Icon } from "../components/Icon";
import { VoiceInput } from "../components/VoiceInput";
import { ChatMaintenanceDraftCard } from "../components/maintenance/ChatMaintenanceDraftCard";
import { ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import { deriveReportCause } from "../lib/reportContent";
import type { ChatMessage, ChatSession, ChatResult, EquipmentDetails, Incident, LinesResponse, MaintenanceDraft, SourceRef, User } from "../types";

export function AssistantPage({ user, embeddedContext, onSaveWorkNote, onReviewDraft, onViewEquipment, active = true }: { user: User; active?: boolean; embeddedContext?: { incidentId: string; equipmentCode: string }; onSaveWorkNote?: (text: string) => Promise<boolean>; onReviewDraft?: () => void; onViewEquipment?: () => void }) {
  const [search] = useSearchParams();
  const requestedEquipment = embeddedContext?.equipmentCode || search.get("equipment") || undefined;
  const requestedIncident = embeddedContext?.incidentId || search.get("incident") || undefined;
  const requestedSession = !embeddedContext ? search.get("session") : null;
  const requestedAlarms = useMemo(() => {
    const all = search.get("alarms")?.split(",").filter(Boolean) ?? [];
    const single = search.get("alarm");
    return single ? [...new Set([...all, single])] : all;
  }, [search.get("alarms"), search.get("alarm")]);
  const [historyOpen,setHistoryOpen]=useState(()=>window.matchMedia("(min-width:768px)").matches);
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [sessionId, setSessionId] = useState("");
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [equipment, setEquipment] = useState<EquipmentDetails | null>(null);
  const [contextEquipment, setContextEquipment] = useState(requestedEquipment || "");
  const [selectedAlarms, setSelectedAlarms] = useState<string[]>(requestedAlarms);
  const [draft, setDraft] = useState<MaintenanceDraft | null>(null);
  const [incidents, setIncidents] = useState<Incident[]>([]);
  const [incidentError, setIncidentError] = useState("");
  const [draftBusy, setDraftBusy] = useState(false);
  const [confirmation, setConfirmation] = useState<import("../types").MaintenanceConfirmation | null>(null);
  const [draftAlternates, setDraftAlternates] = useState<import("../types").MaintenanceDraftAlternate[]>([]);
  const [input, setInputState] = useState("");
  const inputRef = useRef("");
  const inputKey = (id: string) => `smartline:chat-input:${user.id}:${id || requestedIncident || "new"}`;
  const storedInput = (id: string) => { try { return localStorage.getItem(inputKey(id)) || ""; } catch { return ""; } };
  const saveInput = (id: string, text: string) => { try { if (text) localStorage.setItem(inputKey(id), text); else localStorage.removeItem(inputKey(id)); } catch { /* 保留本頁輸入，避免儲存失敗中斷操作。 */ } };
  const setInput = (value: string | ((current: string) => string)) => {
    const next = typeof value === "function" ? value(inputRef.current) : value;
    inputRef.current = next; setInputState(next); saveInput(activeSession.current, next);
  };
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const [olderPage, setOlderPage] = useState(0);
  const [hasOlder, setHasOlder] = useState(false);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [sessionPage, setSessionPage] = useState(0);
  const [hasMoreSessions, setHasMoreSessions] = useState(false);
  const [loadingSessions, setLoadingSessions] = useState(false);
  const [voiceActive, setVoiceActive] = useState(false);
  const [notice, setNotice] = useState("");
  const activeSession = useRef("");
  const messageRequest = useRef<{ text: string; id: string }>({ text: "", id: "" });
  const scrollRef = useRef<HTMLDivElement>(null);
  const scrollAnchor = useRef<{ top: number; height: number } | null>(null);
  const canConfirm = user.role === "ENGINEER" || user.role === "ADMIN";
  const availableSessions = requestedIncident ? sessions.filter((session) => session.incidentId === requestedIncident) : sessions;

  const refreshSessions = async () => {
    const page = await api.chat.sessions();
    const visible = requestedIncident ? page.items.filter((session) => session.incidentId === requestedIncident) : page.items;
    setSessions(items => [...new Map([...visible, ...items.filter(item => !visible.some(value => value.id === item.id))].map(item => [item.id, item])).values()]);
    setHasMoreSessions(page.totalPages > sessionPage + 1);
    return visible;
  };

  useEffect(() => {
    if (!draft || !draft.legacyConflictCount) { setDraftAlternates([]); return; }
    let alive = true;
    void api.draftAlternates(draft.id).then((items) => { if (alive) setDraftAlternates(items); }).catch(() => { if (alive) setDraftAlternates([]); });
    return () => { alive = false; };
  }, [draft?.id, draft?.legacyConflictCount]);

  useEffect(() => {
    let alive = true;
    void api.lines().then((value) => { if (alive) setLines(value); }).catch(() => undefined);
    void api.chat.sessions().then(async (page) => {
      if (!alive) return;
      setSessions(requestedIncident ? page.items.filter((session) => session.incidentId === requestedIncident) : page.items);
      setSessionPage(0); setHasMoreSessions(page.totalPages > 1);
      if (requestedSession) {
        // 查詢全部必要分頁以恢復指定的本人對話，而非建立新會話或回到第一筆。
        let found=page.items.find(item=>item.id===requestedSession);
        for(let index=1;!found&&index<page.totalPages&&alive;index++){
          const next=await api.chat.sessions(index);
          if(!alive)return;
          found=next.items.find(item=>item.id===requestedSession);
        }
        if(!alive)return;
        if(!found || (requestedIncident && found.incidentId!==requestedIncident)){
          setError("找不到原對話或其案件不一致，請從對話列表重新選擇。");
          return;
        }
        const original=found;
        setSessions(items=>[original,...items.filter(item=>item.id!==original.id)]);
        activeSession.current=original.id;setSessionId(original.id);
        setContextEquipment(original.equipmentCode||"");setSelectedAlarms([]);
        return;
      }
      if (requestedEquipment || requestedIncident) {
        // 監控入口交由後端依警報 occurrence 找回對話，不再依設備沿用舊故障。
        const created = await api.chat.createSession({
          equipmentCode: requestedEquipment,
          incidentId: requestedIncident,
          alarmOccurrenceIds: requestedAlarms.length ? requestedAlarms : undefined,
        });
        if (alive) {
          setContextEquipment(requestedEquipment || "");
          setSelectedAlarms(requestedAlarms);
          setDraft(null);
          setSessions((items) => [created, ...items.filter((item) => item.id !== created.id)]);
          activeSession.current = created.id; setSessionId(created.id);
        }
      } else if (page.items[0]) {
        activeSession.current = page.items[0].id; setSessionId(page.items[0].id);
        setContextEquipment(page.items[0].equipmentCode || ""); setSelectedAlarms([]);
      }
    }).catch((cause) => { if (alive) setError(messageFor(cause)); });
    return () => { alive = false; };
  }, [requestedEquipment, requestedIncident, requestedAlarms, requestedSession]);

  useEffect(() => {
    if (!contextEquipment) { setEquipment(null); setSelectedAlarms([]); return; }
    let alive = true;
    void api.equipment(contextEquipment).then((value) => {
      if (!alive) return;
      setEquipment(value);
      setSelectedAlarms((current) => {
        const available = value.activeAlarms.map((alarm) => alarm.occurrenceId);
        const requested = requestedAlarms.filter((id) => available.includes(id));
        return current.length ? current.filter((id) => available.includes(id)) : requested.length ? requested : available;
      });
    }).catch((cause) => { if (alive) setError(messageFor(cause)); });
    return () => { alive = false; };
  }, [contextEquipment, requestedAlarms]);

  useEffect(() => {
    activeSession.current = sessionId;
    setOlderPage(0); setHasOlder(false); setLoadingOlder(false); scrollAnchor.current = null;
    const restored = storedInput(sessionId);
    inputRef.current = restored; setInputState(restored);
    if (!sessionId) { setMessages([]); return; }
    let alive = true;
    setLoadingMessages(true);
    void api.chat.messages(sessionId).then((page) => {
      if (!alive || activeSession.current !== sessionId) return;
      setMessages(page.items); setHasOlder(page.totalPages > 1);
      if (!canConfirm) { setDraft(null); setConfirmation(null); return; }
      return api.chat.draft(sessionId).then(async value => {
        if (!alive || activeSession.current !== sessionId) return;
        setDraft(value);
        const result = value?.recordId ? await api.confirmation(value.id).catch(() => null) : null;
        if (alive && activeSession.current === sessionId) setConfirmation(result);
      });
    }).catch((cause) => { if (alive) setError(messageFor(cause)); })
      .finally(() => { if (alive) setLoadingMessages(false); });
    return () => { alive = false; };
  }, [sessionId, canConfirm]);

  useEffect(() => {
    const container = scrollRef.current;
    if (!container) return;
    if (scrollAnchor.current) {
      const anchor = scrollAnchor.current; scrollAnchor.current = null;
      container.scrollTop = anchor.top + container.scrollHeight - anchor.height;
    } else container.scrollTo({ top: container.scrollHeight, behavior: "smooth" });
  }, [messages, draft]);

  const selectSession = (session: ChatSession) => {
    if (activeSession.current === session.id) return;
    saveInput(activeSession.current, inputRef.current);
    activeSession.current = session.id;
    setSessionId(session.id); setMessages([]); setDraft(null); setConfirmation(null);
    setInput(storedInput(session.id));
    setContextEquipment(session.equipmentCode || ""); setSelectedAlarms([]);
    setError(""); setNotice("");
  };

  const loadOlderMessages = async () => {
    const id = activeSession.current;
    if (!id || !hasOlder || loadingOlder || busy) return;
    setLoadingOlder(true);
    try {
      const page = await api.chat.messages(id, olderPage + 1);
      if (activeSession.current !== id) return;
      const container = scrollRef.current;
      if (container) scrollAnchor.current = { top: container.scrollTop, height: container.scrollHeight };
      setMessages(items => [...new Map([...page.items, ...items].map(item => [item.id, item])).values()]);
      setOlderPage(page.page); setHasOlder(page.page + 1 < page.totalPages);
    } catch (cause) { if (activeSession.current === id) setError(messageFor(cause)); }
    finally { if (activeSession.current === id) setLoadingOlder(false); }
  };

  const loadMoreSessions = async () => {
    if (!hasMoreSessions || loadingSessions) return;
    setLoadingSessions(true);
    try {
      const page = await api.chat.sessions(sessionPage + 1);
      const visible = requestedIncident ? page.items.filter(item => item.incidentId === requestedIncident) : page.items;
      setSessions(items => [...new Map([...items, ...visible].map(item => [item.id, item])).values()]);
      setSessionPage(page.page); setHasMoreSessions(page.page + 1 < page.totalPages);
    } catch (cause) { setError(messageFor(cause)); }
    finally { setLoadingSessions(false); }
  };

  const newSession = async () => {
    setError("");
    try {
      const created = await api.chat.createSession({ equipmentCode: contextEquipment || undefined, incidentId: requestedIncident });
      setSessions((items) => [created, ...items.filter(item => item.id !== created.id)]);
      selectSession(created);
    } catch (cause) { setError(messageFor(cause)); }
  };

  const sendMessage = async (event: FormEvent) => {
    event.preventDefault();
    const text = input.trim();
    if (!text || busy || voiceActive || !active) return;
    setBusy(true); setError(""); setNotice("");
    let activeId = sessionId;
    const clientRequestId = messageRequest.current.text === text && messageRequest.current.id ? messageRequest.current.id : crypto.randomUUID();
    messageRequest.current = { text, id: clientRequestId };
    try {
      if (!activeId) {
        const created = await api.chat.createSession({ equipmentCode: contextEquipment || undefined, incidentId: requestedIncident });
        activeId = created.id; saveInput(activeId, text); saveInput("", ""); activeSession.current = created.id; setSessionId(created.id); setSessions((items) => [created, ...items]);
      }
      const optimistic: ChatMessage = { id: crypto.randomUUID(), role: "USER", content: text, createdAt: new Date().toISOString() };
      if (activeSession.current === activeId) setMessages((items) => [...items, optimistic]);
      const reply = await api.chat.send(activeId, {
        text,
        equipmentCode: contextEquipment || undefined,
        alarmOccurrenceIds: selectedAlarms.length ? selectedAlarms : undefined,
        clientRequestId,
      });
      if (activeSession.current === activeId) setMessages((items) => [...items, {
        id: reply.messageId,
        role: "ASSISTANT",
        content: reply.result.text || reply.result.summary || "",
        structuredResult: reply.result,
        sourceRefs: reply.sources,
        toolTrace: reply.toolTrace,
        createdAt: new Date().toISOString(),
      }]);
      if (activeSession.current === activeId && !reply.draft) { setDraft(null); setConfirmation(null); }
      if (activeSession.current === activeId && reply.draft && canConfirm) {
        const nextDraft = { ...reply.draft, payload: { ...reply.draft.payload, causeStatus: reply.draft.payload.causeStatus ?? "UNCONFIRMED", result: reply.draft.payload.result ?? "UNKNOWN" } };
        setDraft(nextDraft);
        const result = nextDraft.recordId ? await api.confirmation(nextDraft.id).catch(() => null) : null;
        if (activeSession.current === activeId) setConfirmation(result);
      }
      if (messageRequest.current.id === clientRequestId) messageRequest.current = { text: "", id: "" };
      if (activeSession.current === activeId && inputRef.current.trim() === text) setInput("");
      else if (storedInput(activeId).trim() === text) saveInput(activeId, "");
      void refreshSessions().catch(() => undefined);
    } catch (cause) {
      if (activeSession.current === activeId || !activeId) {
        setInput(current => current || text);
        setError(messageFor(cause));
      } else if (activeId) {
        saveInput(activeId, storedInput(activeId) || text);
      }
      if (activeId) void api.chat.messages(activeId).then((page) => {
        if (activeSession.current === activeId) { setMessages(page.items); setOlderPage(0); setHasOlder(page.totalPages > 1); }
      }).catch(() => undefined);
    } finally { setBusy(false); }
  };

  const saveDraft = async () => {
    if (!draft) return;
    setDraftBusy(true); setError("");
    const session = activeSession.current;
    try { const saved = await api.chat.updateDraft(draft.id, draft.version, deriveReportCause(draft.payload)); if(activeSession.current===session){setDraft(saved);setNotice("草稿已更新，尚未建立正式維修紀錄。");} }
    catch (cause) { if(activeSession.current===session)setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  const acknowledgeDraftField = async (field: "result", value: NonNullable<MaintenanceDraft["payload"]["result"]>) => {
    if (!draft || !canConfirm) return;
    const session = activeSession.current;
    const payload = deriveReportCause({ ...draft.payload, [field]: value });
    const acknowledgements = {
      resultAcknowledged: field === "result" || draft.resultAcknowledged,
      causeAcknowledged: draft.causeAcknowledged,
    };
    setDraftBusy(true); setError("");
    try {
      const saved = await api.chat.updateDraft(draft.id, draft.version, payload, acknowledgements);
      if (activeSession.current === session) { setDraft(saved); setConfirmation(null);
        setNotice("已記錄你的欄位確認；請再核對維修內容。"); }
    } catch (cause) { if (activeSession.current === session) setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  const recoverBoundDraft = async () => {
    if (!draft || !canConfirm || draftBusy) return;
    const session = activeSession.current, id = draft.id;
    setDraftBusy(true); setError("");
    try {
      const remote = await api.draft(id);
      if (!remote.recordId) { setError("尚未建立正式紀錄，請前往維修成果重新核對。"); return; }
      await api.chat.confirmDraft(id, remote.version);
      const status = await api.confirmation(id);
      const latest = await api.draft(id);
      if (activeSession.current !== session) return;
      setConfirmation(status); setDraft(latest);
      setNotice(status.message);
    } catch (cause) {
      if (activeSession.current === session) setError(messageFor(cause));
    } finally { setDraftBusy(false); }
  };

  const bindExistingIncident = async (id: string) => {
    const selected = incidents.find(item => item.id === id);
    if (!draft || !selected || !canConfirm || draftBusy || selected.equipmentCode !== draft.payload.equipmentCode) return;
    const session = activeSession.current;
    setDraftBusy(true); setError("");
    try {
      const saved = await api.chat.updateDraft(draft.id, draft.version, { ...draft.payload, incidentId: selected.id, alarmOccurrenceIds: selected.alarmOccurrenceIds });
      if (activeSession.current === session) { setDraft(saved); setNotice("已關聯案件，請前往同一維修成果核對。"); }
    } catch (cause) { if (activeSession.current === session) setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  const reconcileBoundDraft = async (alternate: import("../types").MaintenanceDraftAlternate, payload: MaintenanceDraft["payload"]) => {
    if (!draft || !canConfirm || draftBusy) return;
    const session = activeSession.current;
    setDraftBusy(true); setError("");
    try {
      const saved = await api.reconcileDraft(draft.id, {
        version: draft.version,
        alternateDraftId: alternate.id,
        alternateVersion: alternate.version,
        payload,
        acknowledgements: {
          resultAcknowledged: draft.resultAcknowledged === true && draft.payload.result === payload.result,
          causeAcknowledged: draft.causeAcknowledged === true && draft.payload.causeStatus === payload.causeStatus && draft.payload.confirmedCause === payload.confirmedCause,
        },
      });
      if (activeSession.current === session) { setDraft(saved); setDraftAlternates([]); setNotice("已將核對內容保存至目前草稿，舊版已保留並標記為已處理。"); }
    } catch (cause) { if (activeSession.current === session) setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  const createDraftIncident = async () => {
    if (!draft?.payload.equipmentCode || !canConfirm || draftBusy) return;
    const session = activeSession.current;
    setDraftBusy(true); setError("");
    try {
      const details = await api.equipment(draft.payload.equipmentCode);
      const available = details.activeAlarms.map((alarm) => alarm.occurrenceId);
      const requested = draft.payload.alarmOccurrenceIds?.length ? draft.payload.alarmOccurrenceIds : contextEquipment === details.code && selectedAlarms.length ? selectedAlarms : available;
      const alarmOccurrenceIds = requested.filter((id) => available.includes(id));
      const saved = await api.chat.updateDraft(draft.id, draft.version, draft.payload);
      if (activeSession.current === session) setDraft(saved);
      const incident = await api.createIncident({ equipmentCode: details.code, alarmOccurrenceIds });
      if (activeSession.current === session) setIncidents((items) => [incident, ...items]);
      const bound = await api.chat.updateDraft(saved.id, saved.version, { ...saved.payload, incidentId: incident.id, alarmOccurrenceIds: incident.alarmOccurrenceIds });
      if (activeSession.current === session) { setDraft(bound);
        setNotice(`已建立維修事件 ${incident.incidentNo} 並保存草稿關聯；請前往維修成果核對。`); }
    } catch (cause) { if (activeSession.current === session) setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  useEffect(() => {
    if (!draft?.payload.equipmentCode) { setIncidents([]); return; }
    let alive = true;
    void api.incidents(draft.payload.equipmentCode).then((page) => { if (alive) { setIncidents(page.items); setIncidentError(""); } })
      .catch(() => { if (alive) setIncidentError("維修事件清單載入失敗，請儲存草稿後重新開啟，或到維修紀錄頁確認事件。"); });
    return () => { alive = false; };
  }, [draft?.id, draft?.payload.equipmentCode]);

  return <div className={embeddedContext ? "assistant-page workspace-inline-assistant fluid-assistant" : "page assistant-page fluid-assistant"}>
    {embeddedContext ? null : <PageHeading eyebrow={user.role === "OPERATOR" ? "現場查詢" : "維修協助"} title="AI 助手" detail={user.role === "OPERATOR" ? "可查設備、維修進度與知識來源，也可直接描述設備異常報修。" : "可查詢設備與維修資料、取得選用排查建議；正式維修與設備控制仍由工程師明確確認。"} action={<div className="assistant-heading-actions">{requestedIncident && !embeddedContext && <Link className="button button-secondary" to={user.role === "OPERATOR" ? `/maintenance/${encodeURIComponent(requestedIncident)}` : `/workspace/${encodeURIComponent(requestedIncident)}`}>{user.role === "OPERATOR" ? "查看報修進度" : "返回維修工作台"}</Link>}<button className="button button-secondary" onClick={() => void newSession()}>＋ 新對話</button></div>} />}
    {error && <ErrorNotice message={error} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    <div className="assistant-layout">
      {embeddedContext ? <div className="inline-ai-sessions"><label>案件對話<select aria-label="切換案件對話" value={sessionId} onChange={event=>{const selected=availableSessions.find(item=>item.id===event.target.value);if(selected)selectSession(selected);}}>{!sessionId&&<option value="">尚未開始</option>}{availableSessions.map(item=><option key={item.id} value={item.id}>{item.title || "新對話"}</option>)}</select></label><button type="button" className="button button-secondary" onClick={()=>void newSession()}>新對話</button>{hasMoreSessions&&<button type="button" className="button button-secondary" disabled={loadingSessions} onClick={()=>void loadMoreSessions()}>更多對話</button>}</div> : <details className="session-panel fluid-session-panel" open={historyOpen} onToggle={event=>setHistoryOpen(event.currentTarget.open)}><summary>對話紀錄</summary><div className="session-panel-heading"><span>對話紀錄</span><button className="icon-button" onClick={() => void newSession()} aria-label="建立新對話">＋</button></div>{availableSessions.length ? <div className="session-list">{availableSessions.map((session) => <button key={session.id} className={`session-item${session.id === sessionId ? " selected" : ""}`} onClick={() => {selectSession(session);if(window.matchMedia("(max-width:767px)").matches)setHistoryOpen(false);}}><strong>{session.title || session.equipmentCode || "新對話"}</strong><small>{session.equipmentCode || "未指定設備"} · {timeLabel(session.updatedAt)}</small></button>)}</div> : <p className="session-empty">開始一段新對話。</p>}{hasMoreSessions && <button type="button" className="button button-secondary" disabled={loadingSessions} onClick={() => void loadMoreSessions()}>{loadingSessions ? "正在載入…" : "載入更早的對話"}</button>}</details>}
      <section className="chat-panel" aria-label="AI 對話">
        {embeddedContext && <div className="field-ai-shortcuts" aria-label="本案工作入口">{onViewEquipment && <button type="button" className="button button-secondary" onClick={onViewEquipment}>查看設備</button>}{onReviewDraft && <button type="button" className="button button-secondary" onClick={onReviewDraft}>維修成果／交付</button>}</div>}
        {!embeddedContext && <details className="fluid-chat-context"><summary>{contextEquipment?`查詢情境：${contextEquipment}`:"查詢情境：不指定設備"}</summary><div className="chat-context-bar"><label htmlFor="chat-equipment">查詢設備</label><select id="chat-equipment" disabled={Boolean(embeddedContext)} value={contextEquipment} onChange={(event) => { setContextEquipment(event.target.value); setSelectedAlarms([]); }}><option value="">不指定設備</option>{lines?.lines.flatMap((line) => line.equipment).map((item) => <option key={item.code} value={item.code}>{item.code} · {item.name}</option>)}</select>{equipment && <span className="context-status">型號 {equipment.modelCode} · {equipment.activeAlarmCount} 組有效警報</span>}</div></details>}
        {equipment && equipment.activeAlarms.length > 0 && <details className="chat-alarm-context"><summary>警報查詢範圍 · {selectedAlarms.length} 組已選</summary><div className="alarm-selection">{equipment.activeAlarms.map((alarm) => <label key={alarm.occurrenceId}><input type="checkbox" checked={selectedAlarms.includes(alarm.occurrenceId)} disabled={selectedAlarms.length === 1 && selectedAlarms.includes(alarm.occurrenceId)} onChange={(event) => setSelectedAlarms((current) => event.target.checked ? [...current, alarm.occurrenceId] : current.filter((id) => id !== alarm.occurrenceId))} />{alarm.code}<small>{alarm.title}</small></label>)}</div></details>}
        <div className="chat-messages" ref={scrollRef} aria-live="polite">{!loadingMessages && hasOlder && <button type="button" className="button button-secondary" disabled={loadingOlder || busy} onClick={() => void loadOlderMessages()}>{loadingOlder ? "正在載入…" : "載入更早訊息"}</button>}{loadingMessages ? <LoadingState label="正在載入對話…" /> : messages.length === 0 ? <div className="chat-welcome"><span className="assistant-orbit" aria-hidden="true"><Icon name="assistant" size={23} /></span><h2>{user.role === "OPERATOR" ? "查詢設備或回報異常" : "從設備資料開始"}</h2><p>{user.role === "OPERATOR" ? "可查詢設備狀態、維修進度與知識來源。要報修時，直接說明設備與現場情況。" : "可詢問設備狀態、維修歷史或排查方向。維修紀錄與設備控制由工程師在工作台確認。"}</p><div className="suggestion-list"><button onClick={() => setInput(contextEquipment ? `${contextEquipment} 目前狀態如何？` : "目前有哪些設備有警報？")}>{contextEquipment ? `${contextEquipment} 目前狀態如何？` : "目前有哪些設備有警報？"}</button>{user.role !== "OPERATOR" && contextEquipment && <button onClick={() => setInput(`請依 ${contextEquipment} 目前警報，提供優先排查方向。`)}>優先檢查什麼？</button>}<button onClick={() => setInput(contextEquipment ? "請查詢 " + contextEquipment + " 的維修紀錄與事件。" : "請查詢最近的維修紀錄。")}>查詢維修紀錄</button>{user.role === "OPERATOR" ? <button onClick={() => setInput(contextEquipment ? `請替 ${contextEquipment} 報修，現場觀察：` : "我要為設備異常報修，設備代碼是：現場觀察：")}>回報設備異常</button> : <button onClick={() => setInput(contextEquipment ? `${contextEquipment} 已完成的實際工作：` : "我想整理本次實際維修工作：")}>整理維修草稿</button>}</div></div> : messages.map((message) => <MessageCard key={message.id} message={message} canSaveNote={user.role !== "OPERATOR"} />)}{busy && <div className="message-row assistant"><span className="message-avatar"><Icon name="assistant" size={15} /></span><div className="message-bubble assistant-bubble typing"><span /><span /><span />正在整理資料…</div></div>}{draft && canConfirm && (draft.payload.incidentId ? <ChatMaintenanceDraftCard draft={draft} equipmentCode={draft.payload.equipmentCode} incident={incidents.find((item) => item.id === draft.payload.incidentId) || null} confirmation={confirmation} alternates={draftAlternates} canWrite={canConfirm} busy={draftBusy} editHref={`/workspace/${encodeURIComponent(draft.payload.incidentId)}/report?from=assistant&session=${encodeURIComponent(sessionId)}`} onReview={draft.payload.incidentId===embeddedContext?.incidentId?onReviewDraft:undefined} onResult={(value) => void acknowledgeDraftField("result", value)} onRecover={() => void recoverBoundDraft()} onReconcile={(alternate, payload) => void reconcileBoundDraft(alternate, payload)} /> : <DraftEditor onCreateIncident={() => void createDraftIncident()} incidents={incidents} incidentError={incidentError} draft={draft} disabled={!canConfirm} busy={draftBusy} onChange={setDraft} onSave={() => void saveDraft()} onBind={(id) => void bindExistingIncident(id)} />)}</div>
        <form className="chat-composer" onSubmit={(event) => void sendMessage(event)}><div className="composer-actions"><VoiceInput key={`${sessionId}:${contextEquipment}`} disabled={busy || !active} remaining={Math.max(0,4000-input.length-(input?1:0))} onActiveChange={setVoiceActive} onText={text=>setInput(current=>[current,text].filter(Boolean).join("\n").slice(0,4000))}/><span>可用文字或即時語音描述問題</span></div><div className="composer-input-row"><textarea aria-label="輸入問題" value={input} onChange={(event) => { setInput(event.target.value); if (messageRequest.current.text && event.target.value.trim() !== messageRequest.current.text) messageRequest.current = { text: "", id: "" }; }} placeholder={user.role === "OPERATOR" ? "例如：查詢 CV-001 維修進度，或回報設備異常…" : "詢問設備狀況、維修歷史或排查方向…"} maxLength={4000} rows={4} onKeyDown={(event) => { if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} /><button className="button button-primary send-button" disabled={busy || voiceActive || !input.trim()} aria-label="送出訊息">送出 <span aria-hidden="true">↑</span></button></div>{onSaveWorkNote && <button type="button" className="button button-secondary" disabled={!input.trim() || busy || voiceActive} onClick={async () => { const text = input.trim(); if (text && await onSaveWorkNote(text)) setInput(current => current.trim() === text ? "" : current); }}>將輸入文字保存為工作紀錄</button>}<small className="composer-footnote">{user.role === "OPERATOR" ? "報修會記錄設備、告警與現場觀察；AI 不會替你開始維修或控制設備。" : "AI 提供排查方向，不取代現場核對；設備控制只能在工作台核對實際範圍後執行。"}</small></form>
      </section>
    </div>
  </div>;
}

function MessageCard({ message, canSaveNote }: { message: ChatMessage; canSaveNote: boolean }) {
  const isUser = message.role.toUpperCase() === "USER";
  const result: ChatResult | undefined = message.structuredResult || undefined;
  const sources = message.sourceRefs || [];
  const candidate = result?.workNoteCandidate;
  const [noteText, setNoteText] = useState(candidate?.text || "");
  const [noteBusy, setNoteBusy] = useState(false);
  const [noteSaved, setNoteSaved] = useState(false);
  const [noteError, setNoteError] = useState("");
  const saveNote = async () => {
    if (!candidate || !canSaveNote || !noteText.trim() || noteBusy || noteSaved) return;
    setNoteBusy(true); setNoteError("");
    try {
      await api.createIncidentActivity(candidate.incidentId, {clientEventId: message.id, kind:"NOTE", payload:{text:noteText.trim(),source:"TEXT"}});
      setNoteSaved(true);
    } catch (cause) {setNoteError(cause instanceof Error ? cause.message : "工作紀錄儲存失敗，請重試。");}
    finally {setNoteBusy(false);}
  };
  return <article className={`message-row${isUser ? " user" : " assistant"}`}><span className="message-avatar" aria-hidden="true">{isUser ? <Icon name="user" size={15} /> : <Icon name="assistant" size={15} />}</span><div className={`message-bubble${isUser ? " user-bubble" : " assistant-bubble"}`}><div className="message-content">{isUser ? message.content : result?.summary || result?.text || message.content}</div>{!isUser && candidate && canSaveNote && <section className="draft-card"><label>核對工作紀錄<textarea maxLength={4000} value={noteText} disabled={noteBusy || noteSaved} onChange={event=>setNoteText(event.target.value)} /></label>{noteError && <p role="alert">{noteError}</p>}<button type="button" className="button button-primary" disabled={!noteText.trim() || noteBusy || noteSaved} onClick={()=>void saveNote()}>{noteSaved?"已儲存":noteBusy?"儲存中…":"確認儲存工作紀錄"}</button></section>}{result?.possibleCauses?.length ? <div className="cause-list"><strong>可能原因，仍待現場確認</strong>{result.possibleCauses.map((item) => <div className="cause-item" key={`${item.priority}-${item.cause}`}><span>{item.priority}</span><div><strong>{item.cause}</strong><p>{item.reason}</p>{item.check && <small>{item.check}</small>}</div></div>)}</div> : null}{result?.recommendedActions?.length ? <div className="recommendation-block"><strong>建議查核</strong><ul>{result.recommendedActions.map((action, index) => <li key={index}>{action}</li>)}</ul></div> : null}{result?.limitations?.map((item) => <p className="limitation-note" key={item}>注意：{item}</p>)}{result?.type !== "DRAFT" && result?.missingFields?.length ? <p className="limitation-note">尚缺資料：{result.missingFields.map(fieldLabel).join("、")}</p> : null}{sources.length > 0 && <details className="tool-trace source-disclosure"><summary>參考來源 · {sources.length} 項</summary><div className="source-list">{sources.slice(0,5).map((source) => <SourceChip key={source.id} source={source} />)}{sources.length>5&&<details className="more-source-list"><summary>其餘 {sources.length-5} 項來源</summary><div className="source-list">{sources.slice(5).map(source=><SourceChip key={source.id} source={source}/>)}</div></details>}</div></details>}{message.toolTrace?.length ? <details className="tool-trace"><summary>本次查詢紀錄 · {message.toolTrace.length} 項工具</summary>{message.toolTrace.map((trace, index) => <div key={`${trace.name}-${index}`}><strong>{trace.name}</strong><span>{trace.success ? "完成" : "失敗"} · {trace.durationMs} ms · {trace.sourceIds.length} 項來源</span></div>)}</details> : null}{!isUser && <small className="message-time">{timeLabel(message.createdAt)}</small>}</div></article>;
}

function SourceChip({ source }: { source: SourceRef }) {
  const destination = source.recordId ? "/maintenance?record=" + encodeURIComponent(source.recordId) : source.type === "MAINTENANCE_INCIDENT" ? "/maintenance?incident=" + encodeURIComponent(source.id.replace(/^incident:/, "")) : source.type === "DOCUMENT" ? source.documentId ? "/knowledge?document=" + encodeURIComponent(source.documentId) : "/knowledge" : "/monitoring";
  return <Link to={destination} className="source-chip" title={source.snippet}><span className="source-type">{source.type === "DOCUMENT" ? "文件" : source.recordId ? "維修紀錄" : source.type === "MAINTENANCE_INCIDENT" ? "維修事件" : source.type === "ALARM" ? "警報" : source.type === "TELEMETRY" ? "量測" : "設備"}</span><span>{source.title}</span><small>{source.locator}</small></Link>;
}

function DraftEditor({ onCreateIncident, incidents, incidentError, draft, disabled, busy, onChange, onSave, onBind }: { onCreateIncident: () => void; incidents: Incident[]; incidentError: string; draft: MaintenanceDraft; disabled: boolean; busy: boolean; onChange: (draft: MaintenanceDraft) => void; onSave: () => void; onBind: (id: string) => void }) {
  const missingFields: string[] = (["equipmentCode", "incidentId", "actionTaken", "result"] as const).filter((field) => !draft.payload[field]?.trim());
  const patch = (values: Partial<MaintenanceDraft["payload"]>) => onChange({ ...draft, payload: deriveReportCause({ ...draft.payload, ...values }) });
  return <section className="draft-card"><div className="draft-heading"><div><h3>維修紀錄草稿（尚未正式建立）</h3></div><span className="draft-expiry">有效至 {timeLabel(draft.expiresAt)}</span></div><p className="draft-warning">可直接說「把處理結果改成已排除」或「確認建立正式紀錄」，先編輯內容並關聯案件，再使用共用維修成果核對。報修單追蹤故障狀態，維修紀錄保存每次實際處理。</p><div className="draft-form-grid"><label>設備代碼<input value={draft.payload.equipmentCode || ""} onChange={(event) => patch({ equipmentCode: event.target.value, incidentId: null, alarmOccurrenceIds: [] })} /></label><label>維修事件<select value={draft.payload.incidentId || ""} disabled={busy || disabled} onChange={(event) => { if(event.target.value) onBind(event.target.value); }}><option value="">請選擇此設備的維修事件</option>{incidents.filter((item) => item.equipmentCode === draft.payload.equipmentCode && (item.status !== "CLOSED" || item.id === draft.payload.incidentId)).map((item) => <option key={item.id} value={item.id}>{item.incidentNo} · {({ OPEN: "待處理", DIAGNOSING: "診斷中", IN_REPAIR: "維修中", RESOLVED: "已排除", CLOSED: "已結案" })[item.status]} · {item.alarmOccurrenceIds.length} 組警報</option>)}</select></label><label className="draft-wide">實際維修內容<textarea value={draft.payload.actionTaken || ""} onChange={(event) => patch({ actionTaken: event.target.value })} rows={2} /></label><label>結果<select value={draft.payload.result || "UNKNOWN"} onChange={(event) => patch({ result: event.target.value as NonNullable<MaintenanceDraft["payload"]["result"]> })}><option value="UNKNOWN">待確認</option><option value="RESOLVED">已排除</option><option value="PARTIAL">部分完成</option><option value="FAILED">未排除</option></select></label><label>停機分鐘<input type="number" min="0" value={draft.payload.downtimeMinutes ?? ""} onChange={(event) => patch({ downtimeMinutes: event.target.value ? Number(event.target.value) : null })} /></label><label className="draft-wide">備註<textarea value={draft.payload.notes || ""} onChange={(event) => patch({ notes: event.target.value })} rows={2} /></label></div><div className="draft-incident-help"><span>建立事件時會帶入目前有效警報；警報已解除或沒有警報時，也可明確建立新事件。</span>{!draft.payload.incidentId && <button className="button button-secondary" disabled={disabled || busy || !draft.payload.equipmentCode} onClick={onCreateIncident}>建立新維修事件</button>}</div>{incidentError && <p className="field-help" role="alert">{incidentError}</p>}{missingFields.length > 0 && <p className="field-help" aria-live="polite">待補欄位：{missingFields.map(fieldLabel).join("、")}</p>}<div className="draft-actions"><button className="button button-secondary" disabled={busy} onClick={onSave}>儲存草稿</button><span className="field-help">關聯案件後即可核對並正式提交。</span></div></section>;
}

function messageFor(cause: unknown) {
  if (cause instanceof ApiError && cause.status === 503) return "AI 服務目前不可用。監控與維修查詢仍可繼續，請稍後重試。";
  if (cause instanceof Error) return cause.message;
  return "目前無法完成操作，請稍後再試。";
}

function fieldLabel(field: string) { return ({ incidentId: "維修事件（請從清單選擇）", equipmentCode: "設備代碼", actionTaken: "維修處理", causeStatus: "原因狀態", confirmedCause: "已確認原因", result: "處理結果", alarmOccurrenceIds: "關聯警報" } as Record<string, string>)[field] || field; }
