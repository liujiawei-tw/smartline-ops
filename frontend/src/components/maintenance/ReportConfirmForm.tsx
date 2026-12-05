import { useEffect, useRef, useState, type FormEvent, type ReactNode } from "react";
import { VoiceInput } from "../VoiceInput";
import { timeLabel } from "../../lib/presentation";
import type { DraftPayload } from "../../types";
import { extractExplicitCause, appendReportText } from "../../lib/reportContent";
import type { DraftAcknowledgements } from "../../lib/useReportDraft";

type Props = {
  payload: DraftPayload;
  acknowledgements: DraftAcknowledgements;
  actionSource: "AI 已整理，請核對" | "由工作紀錄帶入" | "由你的回報帶入" | "手動填寫";
  suggestedCause?: string | null;
  actionTools?: ReactNode;
  active?: boolean;
  previousCause?: string | null;
  startedAt?: string | null;
  readOnly: boolean;
  busy: boolean;
  onChange: (payload: DraftPayload) => void;
  onAcknowledgements: (next: DraftAcknowledgements) => void;
  onSubmit: (event: FormEvent<HTMLFormElement>) => void;
  syncLabel: string;
  submitLabel?: string;
  submitDisabled?: boolean;
  syncError?: string;
};

const results = [
  { value: "RESOLVED", title: "已排除", detail: "本次處理已排除問題，接續設備恢復確認；事件尚未結案。" },
  { value: "PARTIAL", title: "部分完成", detail: "已完成部分處理，仍需繼續排查。" },
  { value: "FAILED", title: "未排除", detail: "本次處理未能解決問題。" },
  { value: "UNKNOWN", title: "待確認", detail: "尚未完成確認或測試。" },
] as const;

// datetime-local 以台灣 UTC+8 輸入及顯示，不依裝置時區。
function taipeiInput(iso?:string|null):string {
  if(!iso || !Number.isFinite(Date.parse(iso)))return "";
  return new Date(Date.parse(iso)+8*60*60*1000).toISOString().slice(0,19);
}
function taipeiInstant(value:string):string|null {
  if(!value)return null;
  const millis=Date.parse(value+"+08:00");
  return Number.isFinite(millis)?new Date(millis).toISOString():null;
}

export function ReportConfirmForm({ payload, acknowledgements, actionSource, suggestedCause, actionTools, active = true, previousCause, startedAt, readOnly, busy, onChange, onAcknowledgements, onSubmit, syncLabel, submitLabel = "確認並儲存維修紀錄", submitDisabled = false, syncError }: Props) {
  const [editCause, setEditCause] = useState(false);
  const currentPayload = useRef(payload); currentPayload.current = payload;
  const [notesOpen, setNotesOpen] = useState(Boolean(payload.notes?.trim()));
  useEffect(() => { if (payload.notes?.trim()) setNotesOpen(true); }, [payload.notes]);
  const actionLength = payload.actionTaken?.length ?? 0;
  const candidateCause = extractExplicitCause(payload.actionTaken) || suggestedCause || "";
  const causeLength = payload.confirmedCause?.length ?? 0;
  const actionInvalid = actionLength > 0 && actionLength < 2 || actionLength > 10000;
  const causeMissing = payload.causeStatus === "CONFIRMED" && !payload.confirmedCause?.trim();
  const actionMissing = actionLength < 2 || !payload.actionTaken?.trim();
  const missing = actionMissing || causeMissing;
  const timeInvalid=Boolean(payload.startedAt && payload.finishedAt && Date.parse(payload.finishedAt)<Date.parse(payload.startedAt));
  const downtimeInvalid=payload.downtimeMinutes!=null && (!Number.isSafeInteger(payload.downtimeMinutes)||payload.downtimeMinutes<0||payload.downtimeMinutes>2147483647);
  const durationMismatch=Boolean(payload.startedAt && payload.finishedAt && payload.downtimeMinutes!=null && !timeInvalid
    && Math.floor((Date.parse(payload.finishedAt)-Date.parse(payload.startedAt))/60000)!==payload.downtimeMinutes);
  const readOnlyReason = readOnly ? "此事件目前唯讀，請返回工作台查看狀態。" : "";
  const addVoice = (key: "actionTaken" | "confirmedCause" | "notes", text: string) => {
    if (readOnly || busy || !active) return;
    const current = currentPayload.current;
    const next = { ...current, [key]: appendReportText(current[key], text) };
    currentPayload.current = next; onChange(next);
  };
  const patch = <K extends keyof DraftPayload>(key: K, value: DraftPayload[K]) => onChange({ ...payload, [key]: value });

  return <form className="report-confirm-form" onSubmit={onSubmit}>
    {readOnlyReason && <p className="rcf-readonly" role="status">{readOnlyReason}</p>}
    <section className="rcf-field" aria-labelledby="rcf-action-title">
      <div className="rcf-field-heading"><label id="rcf-action-title" htmlFor="rcf-action">實際維修內容 <span aria-hidden="true">*</span></label><span className="rcf-source">{actionSource}</span></div>
      <textarea id="rcf-action" rows={5} maxLength={10000} value={payload.actionTaken || ""} disabled={readOnly || busy || !active} aria-describedby="rcf-action-help rcf-action-error" onChange={(event) => patch("actionTaken", event.target.value)} placeholder="描述本次實際完成的檢查或處理" />
      <div className="rcf-field-foot"><span id="rcf-action-help">至少 2 個字，最多 10000 字。只記錄本次實際完成的內容。</span><span>{actionLength} 字</span></div>
      {actionInvalid && <p className="rcf-error" id="rcf-action-error">{actionLength > 10000 ? "內容超過 10000 字，請修正後再儲存。" : "請至少輸入 2 個字。"}</p>}
      {actionTools}
      <VoiceInput remaining={Math.max(0, 10000 - actionLength - (actionLength ? 1 : 0))} disabled={readOnly || busy || !active || actionLength >= 10000} onText={(text) => addVoice("actionTaken", text)} />
    </section>

    <fieldset className="rcf-field rcf-cause fluid-cause" disabled={readOnly || busy || !active}>
      <legend>故障原因</legend>
      <div className="fluid-cause-summary"><div><small>{payload.causeStatus === "CONFIRMED" ? (acknowledgements.causeAcknowledged ? "工程師確認的原因" : "從正文帶入 · 最終確認時核對") : candidateCause ? "從正文擷取的候選（尚未確認）" : "目前尚未確認"}</small><strong>{payload.causeStatus === "CONFIRMED" ? payload.confirmedCause || "請補充已確認原因" : candidateCause || "尚未確認"}</strong></div>
      {payload.causeStatus !== "CONFIRMED" && candidateCause && <button type="button" className="button button-secondary" onClick={() => { onChange({ ...payload, causeStatus: "CONFIRMED", confirmedCause: candidateCause }); onAcknowledgements({ ...acknowledgements, causeAcknowledged: true }); }}>確認此原因</button>}
      <button type="button" className="text-button" onClick={() => { if (!editCause && payload.causeStatus !== "CONFIRMED") onChange({ ...payload, causeStatus: "CONFIRMED", confirmedCause: candidateCause }); setEditCause(value => !value); }}>{editCause ? "收合" : "修改／補充"}</button></div>
      {(editCause || causeMissing) && <div className="rcf-confirmed-cause"><label htmlFor="rcf-cause-text">已核實原因</label><textarea id="rcf-cause-text" rows={2} maxLength={4000} value={payload.confirmedCause || ""} onChange={event => patch("confirmedCause", event.target.value)} placeholder="只填寫已核實的原因"/><VoiceInput remaining={Math.max(0,4000-causeLength-(causeLength?1:0))} disabled={readOnly || busy || !active} onText={text => addVoice("confirmedCause",text)}/></div>}
      {previousCause && previousCause !== payload.confirmedCause && <p className="rcf-info">先前確認：{previousCause}（本次仍需核對）</p>}
      <button className="text-button" type="button" aria-pressed={payload.causeStatus !== "CONFIRMED" && acknowledgements.causeAcknowledged} onClick={() => { onChange({ ...payload, causeStatus: "UNCONFIRMED", confirmedCause: "" }); onAcknowledgements({ ...acknowledgements, causeAcknowledged: true }); setEditCause(false); }}>原因尚未確認</button>
    </fieldset>
    <fieldset className="rcf-field rcf-result" disabled={readOnly || busy || !active}>
      <legend>本次處理結果 <span aria-hidden="true">*</span></legend>
      
      <div className="rcf-result-options">
        {results.map((item) => <label className={`rcf-choice${payload.result === item.value ? " is-selected" : ""}`} key={item.value}>
          <input type="radio" name="report-result" value={item.value} checked={payload.result === item.value} onChange={() => { patch("result", item.value); onAcknowledgements({ ...acknowledgements, resultAcknowledged: true }); }} />
          <span className="rcf-choice-copy"><strong>{item.title}</strong></span>
        </label>)}
      </div>
      
    </fieldset>

    <details className="rcf-optional" open={notesOpen} onToggle={(event) => setNotesOpen(event.currentTarget.open)}>
      <summary>補充紀錄（選填）{payload.notes?.trim() && <span>已有內容</span>}</summary>
      <label htmlFor="rcf-notes">補充紀錄</label>
      <textarea id="rcf-notes" rows={3} maxLength={4000} value={payload.notes || ""} disabled={readOnly || busy || !active} onChange={(event) => patch("notes", event.target.value)} placeholder="補充本次處理的其他資訊" />
      {(payload.notes?.length||0)>4000&&<p className="rcf-error" role="alert">補充紀錄超過 4000 字，請精簡後確認。原始工作來源仍保留。</p>}
      <VoiceInput remaining={Math.max(0, 4000 - (payload.notes?.length ?? 0) - (payload.notes ? 1 : 0))} disabled={readOnly || busy || !active || (payload.notes?.length ?? 0) >= 4000} onText={(text) => addVoice("notes", text)} />
    </details>

    <details className="rcf-optional rcf-other"><summary>時間及診斷回饋（選填）{(payload.startedAt||payload.finishedAt||payload.downtimeMinutes!=null||payload.feedback)?" · 已有內容":""}</summary>
        <fieldset className="rcf-field" disabled={readOnly||busy||!active}>
          <legend>時間（台灣時間 UTC+8）</legend>
          <label htmlFor="rcf-start">實際開始</label><input id="rcf-start" type="datetime-local" step="1" value={taipeiInput(payload.startedAt)} onChange={event=>patch("startedAt",taipeiInstant(event.target.value))}/>
          <label htmlFor="rcf-finish">實際結束</label><input id="rcf-finish" type="datetime-local" step="1" value={taipeiInput(payload.finishedAt)} onChange={event=>patch("finishedAt",taipeiInstant(event.target.value))}/>
          {timeInvalid&&<p className="rcf-error" role="alert">實際結束不可早於開始。</p>}
          <label htmlFor="rcf-downtime">實際停機分鐘數</label><input id="rcf-downtime" type="number" min={0} max={2147483647} step={1} value={payload.downtimeMinutes??""} onChange={event=>patch("downtimeMinutes",event.target.value===""?null:event.target.valueAsNumber)}/>
          {downtimeInvalid&&<p className="rcf-error" role="alert">停機分鐘須為非負整數。</p>}
          {durationMismatch&&<p className="rcf-error" role="alert">停機分鐘數須與起訖差值一致（取完整分鐘）。</p>}
        </fieldset>
        <fieldset className="rcf-field" disabled={readOnly||busy||!active}>
          <legend>診斷建議是否有幫助</legend>
          <label htmlFor="rcf-helpful">回饋</label><select id="rcf-helpful" value={payload.feedback?.helpful===true?"yes":payload.feedback?.helpful===false?"no":""} onChange={event=>{const helpful=event.target.value===""?undefined:event.target.value==="yes";const comment=payload.feedback?.comment||"";patch("feedback",helpful===undefined&&!comment?null:{helpful,comment});}}><option value="">未評價</option><option value="yes">有幫助</option><option value="no">沒有幫助</option></select>
          <label htmlFor="rcf-feedback">回饋說明</label><textarea id="rcf-feedback" rows={2} maxLength={2000} value={payload.feedback?.comment||""} onChange={event=>{const comment=event.target.value,helpful=payload.feedback?.helpful;patch("feedback",helpful===undefined&&!comment?null:{helpful,comment});}}/>
        </fieldset>
    </details>

    {startedAt && <p className="rcf-started">維修開始 {timeLabel(startedAt)}</p>}
    {payload.result === "RESOLVED" && <p className="rcf-next-step">已排除只代表本次維修成果；設備狀態與交付會分開核對。</p>}
    {payload.result !== "RESOLVED" && <p className="rcf-next-step">此結果會保存本次處理嘗試，事件仍可繼續維修。</p>}
    {syncError && <p className="rcf-error" role="alert">{syncError}</p>}
    {!readOnly && <div className="rcf-submit-bar"><div><span className="rcf-sync" role="status">{syncLabel}</span>{missing && <span className="rcf-missing">請補上實際處理內容{causeMissing ? "與已確認原因" : ""}</span>}</div><div className="rcf-submit-actions"><span>確認即保存目前正文、原因及結果。</span><button className="button button-primary" type="submit" disabled={busy || missing || actionInvalid || timeInvalid || downtimeInvalid || durationMismatch || (payload.notes?.length||0)>4000 || submitDisabled}>{busy ? "正在保存…" : submitLabel}</button></div></div>}
  </form>;
}
