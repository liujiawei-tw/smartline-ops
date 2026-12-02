import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router";
import { api, ApiError } from "../api";
import { Icon } from "../components/Icon";
import { ErrorNotice, LoadingState, PageHeading } from "../components/LoadingState";
import { timeLabel } from "../lib/presentation";
import type { ChatMessage, ChatSession, ChatResult, EquipmentDetails, LinesResponse, MaintenanceDraft, SourceRef, User } from "../types";

export function AssistantPage({ user }: { user: User }) {
  const [search] = useSearchParams();
  const requestedEquipment = search.get("equipment") || undefined;
  const requestedAlarms = useMemo(() => {
    const all = search.get("alarms")?.split(",").filter(Boolean) ?? [];
    const single = search.get("alarm");
    return single ? [...new Set([...all, single])] : all;
  }, [search]);
  const [sessions, setSessions] = useState<ChatSession[]>([]);
  const [sessionId, setSessionId] = useState("");
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [lines, setLines] = useState<LinesResponse | null>(null);
  const [equipment, setEquipment] = useState<EquipmentDetails | null>(null);
  const [contextEquipment, setContextEquipment] = useState(requestedEquipment || "");
  const [selectedAlarms, setSelectedAlarms] = useState<string[]>(requestedAlarms);
  const [draft, setDraft] = useState<MaintenanceDraft | null>(null);
  const [draftBusy, setDraftBusy] = useState(false);
  const [input, setInput] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const [recording, setRecording] = useState(false);
  const [transcribing, setTranscribing] = useState(false);
  const [notice, setNotice] = useState("");
  const recorder = useRef<MediaRecorder | null>(null);
  const chunks = useRef<Blob[]>([]);
  const timer = useRef<number | undefined>(undefined);
  const scrollRef = useRef<HTMLDivElement>(null);
  const canConfirm = user.role === "ENGINEER" || user.role === "ADMIN";

  const refreshSessions = async () => {
    const page = await api.chat.sessions();
    setSessions(page.items);
    return page.items;
  };

  useEffect(() => {
    let alive = true;
    void api.lines().then((value) => { if (alive) setLines(value); }).catch(() => undefined);
    void api.chat.sessions().then(async (page) => {
      if (!alive) return;
      setSessions(page.items);
      const matching = requestedEquipment ? page.items.find((item) => item.equipmentCode === requestedEquipment) : undefined;
      if (matching) setSessionId(matching.id);
      else if (requestedEquipment) {
        const created = await api.chat.createSession({ equipmentCode: requestedEquipment }).catch(() => null);
        if (alive && created) { setSessions((items) => [created, ...items]); setSessionId(created.id); }
      } else if (page.items[0]) setSessionId(page.items[0].id);
    }).catch((cause) => { if (alive) setError(messageFor(cause)); });
    return () => { alive = false; window.clearTimeout(timer.current); recorder.current?.stream.getTracks().forEach((track) => track.stop()); };
  }, []);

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
    if (!sessionId) { setMessages([]); return; }
    let alive = true;
    setLoadingMessages(true);
    void api.chat.messages(sessionId).then((page) => {
      if (alive) setMessages(page.items);
    }).catch((cause) => { if (alive) setError(messageFor(cause)); })
      .finally(() => { if (alive) setLoadingMessages(false); });
    return () => { alive = false; };
  }, [sessionId]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: "smooth" });
  }, [messages, draft]);

  const newSession = async () => {
    setError("");
    try {
      const created = await api.chat.createSession({ equipmentCode: contextEquipment || undefined });
      setSessions((items) => [created, ...items]);
      setSessionId(created.id);
      setDraft(null);
    } catch (cause) { setError(messageFor(cause)); }
  };

  const sendMessage = async (event: FormEvent) => {
    event.preventDefault();
    const text = input.trim();
    if (!text || busy) return;
    setBusy(true); setError(""); setNotice(""); setInput(""); setDraft(null);
    let activeId = sessionId;
    try {
      if (!activeId) {
        const created = await api.chat.createSession({ equipmentCode: contextEquipment || undefined });
        activeId = created.id; setSessionId(created.id); setSessions((items) => [created, ...items]);
      }
      const optimistic: ChatMessage = { id: crypto.randomUUID(), role: "USER", content: text, createdAt: new Date().toISOString() };
      setMessages((items) => [...items, optimistic]);
      const reply = await api.chat.send(activeId, {
        text,
        equipmentCode: contextEquipment || undefined,
        alarmOccurrenceIds: selectedAlarms.length ? selectedAlarms : undefined,
      });
      setMessages((items) => [...items, {
        id: reply.messageId,
        role: "ASSISTANT",
        content: reply.result.text || reply.result.summary || "",
        structuredResult: reply.result,
        sourceRefs: reply.sources,
        toolTrace: reply.toolTrace,
        createdAt: new Date().toISOString(),
      }]);
      setDraft(reply.draft || null);
      void refreshSessions().catch(() => undefined);
    } catch (cause) {
      setInput(text);
      setError(messageFor(cause));
      if (activeId) void api.chat.messages(activeId).then((page) => setMessages(page.items)).catch(() => undefined);
    } finally { setBusy(false); }
  };

  const startRecording = async () => {
    setError(""); setNotice("");
    if (!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {
      setError("此瀏覽器不支援錄音，請直接輸入文字。"); return;
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      const preferred = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4", "audio/aac"].find((type) => MediaRecorder.isTypeSupported(type));
      const instance = preferred ? new MediaRecorder(stream, { mimeType: preferred }) : new MediaRecorder(stream);
      chunks.current = [];
      instance.ondataavailable = (event) => { if (event.data.size) chunks.current.push(event.data); };
      instance.onerror = () => setError("錄音發生錯誤，請改用文字輸入。");
      instance.onstop = () => {
        stream.getTracks().forEach((track) => track.stop());
        const blob = new Blob(chunks.current, { type: instance.mimeType || "audio/webm" });
        if (!blob.size) { setError("沒有錄到音訊，請再試一次或輸入文字。"); return; }
        setTranscribing(true);
        void api.transcribe(blob).then((result) => {
          setInput((current) => current ? `${current} ${result.text}` : result.text);
          setNotice(result.warnings?.join(" ") || "轉寫完成；請檢查設備代碼與內容後再送出。 ");
        }).catch((cause) => setError(messageFor(cause))).finally(() => setTranscribing(false));
      };
      recorder.current = instance;
      instance.start(); setRecording(true);
      timer.current = window.setTimeout(() => instance.state === "recording" && instance.stop(), 60_000);
    } catch {
      setError("無法使用麥克風。你仍可直接輸入文字。");
    }
  };

  const stopRecording = () => {
    window.clearTimeout(timer.current);
    if (recorder.current?.state === "recording") recorder.current.stop();
    setRecording(false);
  };

  const saveDraft = async () => {
    if (!draft) return;
    setDraftBusy(true); setError("");
    try { setDraft(await api.chat.updateDraft(draft.id, draft.version, draft.payload)); setNotice("草稿已更新，尚未建立正式維修紀錄。"); }
    catch (cause) { setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  const confirmDraft = async () => {
    if (!draft || !canConfirm) return;
    setDraftBusy(true); setError("");
    try {
      const record = await api.chat.confirmDraft(draft.id, draft.version);
      setDraft(null); setNotice(`已建立維修紀錄 ${record.recordNo}。`);
    } catch (cause) { setError(messageFor(cause)); }
    finally { setDraftBusy(false); }
  };

  return <main className="page assistant-page">
    <PageHeading eyebrow="ASSISTED TROUBLESHOOTING" title="AI 維修助手" detail="依據設備狀態、技術文件與歷史紀錄整理可追溯的排查方向。" action={<button className="button button-secondary" onClick={() => void newSession()}>＋ 新對話</button>} />
    {error && <ErrorNotice message={error} />}{notice && <div className="success-notice" role="status">{notice}</div>}
    <div className="assistant-layout">
      <aside className="session-panel"><div className="session-panel-heading"><span>對話紀錄</span><button className="icon-button" onClick={() => void newSession()} aria-label="建立新對話">＋</button></div>{sessions.length ? <div className="session-list">{sessions.map((session) => <button key={session.id} className={`session-item${session.id === sessionId ? " selected" : ""}`} onClick={() => { setSessionId(session.id); setDraft(null); }}><strong>{session.title || session.equipmentCode || "新對話"}</strong><small>{session.equipmentCode || "未指定設備"} · {timeLabel(session.updatedAt)}</small></button>)}</div> : <p className="session-empty">開始一段新對話。</p>}</aside>
      <section className="chat-panel" aria-label="AI 對話">
        <div className="chat-context-bar"><label htmlFor="chat-equipment">設備脈絡</label><select id="chat-equipment" value={contextEquipment} onChange={(event) => { setContextEquipment(event.target.value); setSelectedAlarms([]); }}><option value="">不指定設備</option>{lines?.lines.flatMap((line) => line.equipment).map((item) => <option key={item.code} value={item.code}>{item.code} · {item.name}</option>)}</select>{equipment && <span className="context-status">{equipment.modelCode} · {equipment.activeAlarmCount} 組有效告警</span>}</div>
        {equipment && equipment.activeAlarms.length > 0 && <div className="alarm-selection"><span>帶入告警</span>{equipment.activeAlarms.map((alarm) => <label key={alarm.occurrenceId}><input type="checkbox" checked={selectedAlarms.includes(alarm.occurrenceId)} disabled={selectedAlarms.length === 1 && selectedAlarms.includes(alarm.occurrenceId)} onChange={(event) => setSelectedAlarms((current) => event.target.checked ? [...current, alarm.occurrenceId] : current.filter((id) => id !== alarm.occurrenceId))} />{alarm.code}<small>{alarm.title}</small></label>)}</div>}
        <div className="chat-messages" ref={scrollRef} aria-live="polite">{loadingMessages ? <LoadingState label="正在載入對話…" /> : messages.length === 0 ? <div className="chat-welcome"><span className="assistant-orbit" aria-hidden="true"><Icon name="assistant" size={23} /></span><h2>從證據開始排查</h2><p>可以詢問設備狀態、型號故障碼、手冊內容，或查看相似維修案例。</p><div className="suggestion-list"><button onClick={() => setInput(contextEquipment ? `${contextEquipment} 目前狀態如何？` : "目前有哪些設備有告警？")}>{contextEquipment ? `${contextEquipment} 目前狀態如何？` : "目前有哪些設備有告警？"}</button><button onClick={() => setInput("請說明可能的原因及可查證的資料來源。")}>說明可能原因與資料來源</button></div></div> : messages.map((message) => <MessageCard key={message.id} message={message} />)}{busy && <div className="message-row assistant"><span className="message-avatar"><Icon name="assistant" size={15} /></span><div className="message-bubble assistant-bubble typing"><span /><span /><span />正在整理資料…</div></div>}{draft && <DraftEditor draft={draft} disabled={!canConfirm} busy={draftBusy} onChange={setDraft} onSave={() => void saveDraft()} onConfirm={() => void confirmDraft()} />}</div>
        <form className="chat-composer" onSubmit={(event) => void sendMessage(event)}><div className="composer-actions"><button type="button" className={`icon-button microphone-button${recording ? " recording" : ""}`} disabled={transcribing} onClick={() => recording ? stopRecording() : void startRecording()} aria-label={recording ? "停止錄音" : transcribing ? "正在轉寫" : "語音輸入"}>{recording ? <Icon name="stop" size={17} /> : transcribing ? "…" : <Icon name="microphone" size={17} />}</button><span>{recording ? "錄音中，最長 60 秒" : transcribing ? "正在轉成文字…" : "可用文字或語音描述問題"}</span></div><div className="composer-input-row"><textarea aria-label="輸入問題" value={input} onChange={(event) => setInput(event.target.value)} placeholder="描述設備狀況或輸入問題…" maxLength={4000} rows={2} onKeyDown={(event) => { if (event.key === "Enter" && !event.shiftKey) { event.preventDefault(); event.currentTarget.form?.requestSubmit(); } }} /><button className="button button-primary send-button" disabled={busy || transcribing || !input.trim()} aria-label="送出訊息">送出 <span aria-hidden="true">↑</span></button></div><small className="composer-footnote">AI 提供排查方向，不取代工程師確認；維修紀錄須經人員確認。</small></form>
      </section>
    </div>
  </main>;
}

function MessageCard({ message }: { message: ChatMessage }) {
  const isUser = message.role.toUpperCase() === "USER";
  const result: ChatResult | undefined = message.structuredResult || undefined;
  const sources = message.sourceRefs || [];
  return <article className={`message-row${isUser ? " user" : " assistant"}`}><span className="message-avatar" aria-hidden="true">{isUser ? <Icon name="user" size={15} /> : <Icon name="assistant" size={15} />}</span><div className={`message-bubble${isUser ? " user-bubble" : " assistant-bubble"}`}><div className="message-content">{isUser ? message.content : result?.summary || result?.text || message.content}</div>{result?.possibleCauses?.length ? <div className="cause-list"><strong>可能原因，仍待現場確認</strong>{result.possibleCauses.map((item) => <div className="cause-item" key={`${item.priority}-${item.cause}`}><span>{item.priority}</span><div><strong>{item.cause}</strong><p>{item.reason}</p>{item.check && <small>{item.check}</small>}</div></div>)}</div> : null}{result?.recommendedActions?.length ? <div className="recommendation-block"><strong>建議查核</strong><ul>{result.recommendedActions.map((action, index) => <li key={index}>{action}</li>)}</ul></div> : null}{result?.limitations?.map((item) => <p className="limitation-note" key={item}>注意：{item}</p>)}{result?.missingFields?.length ? <p className="limitation-note">尚缺資料：{result.missingFields.join("、")}</p> : null}{sources.length > 0 && <div className="source-list"><span>參考來源</span>{sources.map((source) => <SourceChip key={source.id} source={source} />)}</div>}{message.toolTrace?.length ? <details className="tool-trace"><summary>本次查詢紀錄 · {message.toolTrace.length} 項工具</summary>{message.toolTrace.map((trace, index) => <div key={`${trace.name}-${index}`}><strong>{trace.name}</strong><span>{trace.success ? "完成" : "失敗"} · {trace.durationMs} ms · {trace.sourceIds.length} 項來源</span></div>)}</details> : null}{!isUser && <small className="message-time">{timeLabel(message.createdAt)}</small>}</div></article>;
}

function SourceChip({ source }: { source: SourceRef }) {
  const destination = source.recordId ? "/maintenance" : "/knowledge";
  return <Link to={destination} className="source-chip" title={source.snippet}><span className="source-type">{source.type === "DOCUMENT" ? "文件" : source.type === "RECORD" ? "維修" : "設備"}</span><span>{source.title}</span><small>{source.locator}</small></Link>;
}

function DraftEditor({ draft, disabled, busy, onChange, onSave, onConfirm }: { draft: MaintenanceDraft; disabled: boolean; busy: boolean; onChange: (draft: MaintenanceDraft) => void; onSave: () => void; onConfirm: () => void }) {
  const patch = (values: Partial<MaintenanceDraft["payload"]>) => onChange({ ...draft, payload: { ...draft.payload, ...values } });
  return <section className="draft-card"><div className="draft-heading"><div><span className="eyebrow">待確認</span><h3>維修紀錄草稿</h3></div><span className="draft-expiry">有效至 {timeLabel(draft.expiresAt)}</span></div><p className="draft-warning">AI 擷取內容僅作草稿；請確認設備、原因與實際處理情形。</p><div className="draft-form-grid"><label>設備代碼<input value={draft.payload.equipmentCode || ""} onChange={(event) => patch({ equipmentCode: event.target.value })} /></label><label>原因狀態<select value={draft.payload.causeStatus || "UNCONFIRMED"} onChange={(event) => patch({ causeStatus: event.target.value as "CONFIRMED" | "UNCONFIRMED" })}><option value="UNCONFIRMED">尚未確認</option><option value="CONFIRMED">已確認</option></select></label><label className="draft-wide">確認原因<input value={draft.payload.confirmedCause || ""} onChange={(event) => patch({ confirmedCause: event.target.value })} placeholder="原因未確認時可留空" /></label><label className="draft-wide">維修處理<textarea value={draft.payload.actionTaken || ""} onChange={(event) => patch({ actionTaken: event.target.value })} rows={2} /></label><label>結果<select value={draft.payload.result || "UNKNOWN"} onChange={(event) => patch({ result: event.target.value as NonNullable<MaintenanceDraft["payload"]["result"]> })}><option value="UNKNOWN">待確認</option><option value="RESOLVED">已排除</option><option value="PARTIAL">部分完成</option><option value="FAILED">未排除</option></select></label><label>停機分鐘<input type="number" min="0" value={draft.payload.downtimeMinutes ?? ""} onChange={(event) => patch({ downtimeMinutes: event.target.value ? Number(event.target.value) : null })} /></label><label className="draft-wide">備註<textarea value={draft.payload.notes || ""} onChange={(event) => patch({ notes: event.target.value })} rows={2} /></label></div>{draft.missingFields.length > 0 && <p className="field-help">待補欄位：{draft.missingFields.join("、")}</p>}<div className="draft-actions"><button className="button button-secondary" disabled={busy} onClick={onSave}>儲存草稿</button><button className="button button-primary" disabled={disabled || busy || draft.state !== "PENDING"} onClick={onConfirm}>{busy ? "處理中…" : disabled ? "需工程師確認" : "確認並建立正式紀錄"}</button></div></section>;
}

function messageFor(cause: unknown) {
  if (cause instanceof ApiError && cause.status === 503) return "AI 服務目前不可用。監控與維修查詢仍可繼續，請稍後重試。";
  if (cause instanceof Error) return cause.message;
  return "目前無法完成操作，請稍後再試。";
}
