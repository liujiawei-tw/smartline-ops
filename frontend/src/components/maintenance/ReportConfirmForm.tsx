import { useEffect, useState, type FormEvent } from "react";
import { VoiceInput } from "../VoiceInput";
import { timeLabel } from "../../lib/presentation";
import type { DraftPayload } from "../../types";
import type { DraftAcknowledgements } from "../../lib/useReportDraft";
import "./report-confirm-form.css";

type Props = {
  payload: DraftPayload;
  acknowledgements: DraftAcknowledgements;
  actionSource: "AI 已整理，請核對" | "由你的回報帶入" | "手動填寫";
  suggestedCause?: string | null;
  previousCause?: string | null;
  startedAt?: string | null;
  readOnly: boolean;
  busy: boolean;
  onChange: (payload: DraftPayload) => void;
  onAcknowledgements: (next: DraftAcknowledgements) => void;
  onSubmit: (event: FormEvent<HTMLFormElement>) => void;
  syncLabel: string;
  submitLabel?: string;
  syncError?: string;
};

const results = [
  { value: "RESOLVED", title: "已排除", detail: "本次處理已排除問題，接續設備恢復確認；事件尚未結案。" },
  { value: "PARTIAL", title: "部分完成", detail: "已完成部分處理，仍需繼續排查。" },
  { value: "FAILED", title: "未排除", detail: "本次處理未能解決問題。" },
  { value: "UNKNOWN", title: "待確認", detail: "尚未完成確認或測試。" },
] as const;

export function ReportConfirmForm({ payload, acknowledgements, actionSource, suggestedCause, previousCause, startedAt, readOnly, busy, onChange, onAcknowledgements, onSubmit, syncLabel, submitLabel = "確認並儲存維修紀錄", syncError }: Props) {
  const [notesOpen, setNotesOpen] = useState(Boolean(payload.notes?.trim()));
  useEffect(() => { if (payload.notes?.trim()) setNotesOpen(true); }, [payload.notes]);
  const actionLength = payload.actionTaken?.length ?? 0;
  const causeLength = payload.confirmedCause?.length ?? 0;
  const actionInvalid = actionLength > 0 && actionLength < 2 || actionLength > 4000;
  const causeMissing = payload.causeStatus === "CONFIRMED" && !payload.confirmedCause?.trim();
  const actionMissing = actionLength < 2 || !payload.actionTaken?.trim();
  const missing = [actionMissing, !acknowledgements.resultAcknowledged, !acknowledgements.causeAcknowledged, causeMissing].filter(Boolean).length;
  const readOnlyReason = readOnly ? "此事件目前唯讀，請返回工作台查看狀態。" : "";
  const addVoice = (key: "actionTaken" | "confirmedCause" | "notes", text: string) => {
    onChange({ ...payload, [key]: payload[key]?.trim() ? `${payload[key]}\n${text}` : text });
  };
  const patch = <K extends keyof DraftPayload>(key: K, value: DraftPayload[K]) => onChange({ ...payload, [key]: value });

  return <form className="report-confirm-form" onSubmit={onSubmit}>
    {readOnlyReason && <p className="rcf-readonly" role="status">{readOnlyReason}</p>}
    <section className="rcf-field" aria-labelledby="rcf-action-title">
      <div className="rcf-field-heading"><label id="rcf-action-title" htmlFor="rcf-action">實際維修內容 <span aria-hidden="true">*</span></label><span className="rcf-source">{actionSource}</span></div>
      <textarea id="rcf-action" rows={5} value={payload.actionTaken || ""} disabled={readOnly || busy} aria-describedby="rcf-action-help rcf-action-error" onChange={(event) => patch("actionTaken", event.target.value)} placeholder="描述本次實際完成的檢查或處理" />
      <div className="rcf-field-foot"><span id="rcf-action-help">至少 2 個字，最多 4000 字。只記錄本次實際完成的內容。</span><span>{actionLength} 字</span></div>
      {actionInvalid && <p className="rcf-error" id="rcf-action-error">{actionLength > 4000 ? "內容超過 4000 字，請修正後再儲存。" : "請至少輸入 2 個字。"}</p>}
      <VoiceInput remaining={Math.max(0, 4000 - actionLength - (actionLength ? 1 : 0))} disabled={readOnly || busy || actionLength >= 4000} onText={(text) => addVoice("actionTaken", text)} />
    </section>

    <fieldset className="rcf-field rcf-result" disabled={readOnly || busy}>
      <legend>本次處理結果 <span aria-hidden="true">*</span></legend>
      <p>請依本次檢查與處理結果選擇；事件狀態會另外核對。</p>
      <div className="rcf-result-options">
        {results.map((item) => <label className={`rcf-choice${acknowledgements.resultAcknowledged && payload.result === item.value ? " is-selected" : ""}`} key={item.value}>
          <input type="radio" name="report-result" value={item.value} checked={acknowledgements.resultAcknowledged && payload.result === item.value} onChange={() => { patch("result", item.value); onAcknowledgements({ ...acknowledgements, resultAcknowledged: true }); }} />
          <span className="rcf-choice-copy"><strong>{item.title}</strong><small>{item.detail}</small></span>
        </label>)}
      </div>
      {!acknowledgements.resultAcknowledged && <p className="rcf-pending">尚未選擇處理結果</p>}
    </fieldset>

    <fieldset className="rcf-field rcf-cause" disabled={readOnly || busy}>
      <legend>是否已確認故障原因？ <span aria-hidden="true">*</span></legend>
      <div className="rcf-cause-options">
        <button type="button" aria-pressed={acknowledgements.causeAcknowledged && payload.causeStatus === "CONFIRMED"} className={acknowledgements.causeAcknowledged && payload.causeStatus === "CONFIRMED" ? "is-selected" : ""} onClick={() => { onChange({ ...payload, causeStatus: "CONFIRMED" }); onAcknowledgements({ ...acknowledgements, causeAcknowledged: true }); }}>已確認</button>
        <button type="button" aria-pressed={acknowledgements.causeAcknowledged && payload.causeStatus === "UNCONFIRMED"} className={acknowledgements.causeAcknowledged && payload.causeStatus === "UNCONFIRMED" ? "is-selected" : ""} onClick={() => { onChange({ ...payload, causeStatus: "UNCONFIRMED", confirmedCause: "" }); onAcknowledgements({ ...acknowledgements, causeAcknowledged: true }); }}>尚未確認</button>
      </div>
      {!acknowledgements.causeAcknowledged && <p className="rcf-pending">尚未選擇原因確認狀態</p>}
      {acknowledgements.causeAcknowledged && payload.causeStatus === "CONFIRMED" && <div className="rcf-confirmed-cause">
        {previousCause && <p className="rcf-info">先前確認原因：{previousCause}。請核對本次是否適用。</p>}
        {suggestedCause && !payload.confirmedCause?.trim() && <div className="rcf-suggestion"><span>AI 整理候選：{suggestedCause}</span><button type="button" onClick={() => patch("confirmedCause", suggestedCause)}>填入原因文字</button></div>}
        <label htmlFor="rcf-cause-text">工程師確認的原因</label>
        <textarea id="rcf-cause-text" rows={3} value={payload.confirmedCause || ""} disabled={readOnly || busy} onChange={(event) => patch("confirmedCause", event.target.value)} placeholder="填寫已核實的故障原因" />
        <span className="rcf-field-foot">{causeLength} 字</span>
        <VoiceInput remaining={Math.max(0, 4000 - causeLength - (causeLength ? 1 : 0))} disabled={readOnly || busy || causeLength >= 4000} onText={(text) => addVoice("confirmedCause", text)} />
        {causeMissing && <p className="rcf-error">原因已選為確認，請填寫原因內容。</p>}
      </div>}
    </fieldset>

    <details className="rcf-optional" open={notesOpen} onToggle={(event) => setNotesOpen(event.currentTarget.open)}>
      <summary>補充紀錄（選填）{payload.notes?.trim() && <span>已有內容</span>}</summary>
      <label htmlFor="rcf-notes">補充紀錄</label>
      <textarea id="rcf-notes" rows={3} value={payload.notes || ""} disabled={readOnly || busy} onChange={(event) => patch("notes", event.target.value)} placeholder="補充本次處理的其他資訊" />
      <VoiceInput remaining={Math.max(0, 4000 - (payload.notes?.length ?? 0))} disabled={readOnly || busy || (payload.notes?.length ?? 0) >= 4000} onText={(text) => addVoice("notes", text)} />
      {(payload.startedAt || payload.finishedAt || payload.downtimeMinutes != null || payload.feedback) && <details className="rcf-other"><summary>其他資訊（選填）</summary><dl>
        {payload.startedAt && <div><dt>實際開始</dt><dd>{timeLabel(payload.startedAt)}</dd></div>}{payload.finishedAt && <div><dt>實際結束</dt><dd>{timeLabel(payload.finishedAt)}</dd></div>}{payload.downtimeMinutes != null && <div><dt>停機時間</dt><dd>{payload.downtimeMinutes} 分鐘</dd></div>}{payload.feedback && <div><dt>回饋</dt><dd>{typeof payload.feedback === "string" ? payload.feedback : JSON.stringify(payload.feedback)}</dd></div>}
      </dl></details>}
    </details>

    {startedAt && <p className="rcf-started">維修開始 {timeLabel(startedAt)}</p>}
    {payload.result === "RESOLVED" && acknowledgements.resultAcknowledged && <p className="rcf-next-step">儲存後：事件進入待結案，返回工作台核對設備恢復與作用中警報。</p>}
    {acknowledgements.resultAcknowledged && payload.result !== "RESOLVED" && <p className="rcf-next-step">儲存後：保存本次處理嘗試，維修可繼續。</p>}
    {syncError && <p className="rcf-error" role="alert">{syncError}</p>}
    {!readOnly && <div className="rcf-submit-bar"><div><span className="rcf-sync" role="status">{syncLabel}</span>{missing > 0 && <span className="rcf-missing">尚缺 {missing} 項必填內容</span>}</div><button className="button button-primary" type="submit" disabled={busy || missing > 0 || actionInvalid}>{busy ? "正在儲存…" : submitLabel}</button></div>}
  </form>;
}
