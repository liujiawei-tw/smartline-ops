import { useEffect, useState } from "react";
import { Link } from "react-router";
import type { Incident, MaintenanceConfirmation, MaintenanceDraft, MaintenanceDraftAlternate, MaintenanceRecord } from "../../types";

type Props = {
  draft: MaintenanceDraft;
  equipmentCode?: string | null;
  equipmentName?: string | null;
  incident?: Pick<Incident, "id" | "incidentNo" | "status"> | null;
  confirmation?: MaintenanceConfirmation | null;
  missingFields?: string[];
  busy?: boolean;
  canWrite: boolean;
  editHref: string;
  onReview?: () => void;
  onConfirm?: () => void;
  onResult?: (result: "RESOLVED" | "PARTIAL" | "FAILED" | "UNKNOWN") => void;
  onCauseStatus?: (status: "CONFIRMED" | "UNCONFIRMED") => void;
  onRecover?: () => void;
  alternates?: MaintenanceDraftAlternate[];
  onReconcile?: (alternate: MaintenanceDraftAlternate, payload: MaintenanceDraft["payload"]) => void;
};

const resultLabels = { RESOLVED: "已排除", PARTIAL: "部分完成", FAILED: "未排除", UNKNOWN: "待確認" } as const;

export function ChatMaintenanceDraftCard({ draft, equipmentCode, equipmentName, incident, confirmation, missingFields = draft.missingFields, busy = false, canWrite, editHref, onReview, onConfirm, onResult, onCauseStatus, onRecover, alternates = [], onReconcile }: Props) {
  const record = confirmation?.record;
  if (record || draft.state === "CONFIRMED") return <ConfirmedCard record={record} incident={incident} confirmation={confirmation} editHref={editHref} onRecover={onRecover} busy={busy} />;
  const payload = draft.payload;
  const statusText = confirmation?.phase === "INCOMPLETE" || confirmation?.phase === "REVIEW_REQUIRED" ? "正式紀錄已建立，尚有操作待完成" : draft.state === "EXPIRED" ? "草稿已逾期" : "未正式提交";
  const missingLabels = missingFields.map(fieldLabel);
  const isComplete = missingFields.length === 0;
  const isExpandedPreview = isComplete;

  return <article className="chat-maintenance-draft-card" aria-label="維修紀錄草稿">
    <header className="cmdc-header"><div><h3>維修紀錄草稿</h3><span>{statusText} · {draft.updatedAt ? `更新於 ${shortDate(draft.updatedAt)}` : `版本 ${draft.version}`}</span></div><span className={`cmdc-state ${isComplete ? "is-ready" : "is-pending"}`}>{isComplete ? "待確認" : `待補 ${missingFields.length} 項`}</span></header>
    <div className="cmdc-context"><strong>{equipmentName ? `${equipmentName} · ` : ""}{equipmentCode || "尚未選擇設備"}</strong>{incident && <span>{incident.incidentNo} · {incidentStatus(incident.status)}</span>}</div>
    {isExpandedPreview ? <div className="cmdc-content">
      <section><span>實際處理</span><p>{payload.actionTaken}</p></section>
      <div className="cmdc-facts"><span>處理結果：{resultLabels[payload.result || "UNKNOWN"]}</span><span>故障原因：{payload.causeStatus === "CONFIRMED" ? payload.confirmedCause || "待填寫原因" : "尚未確認"}</span></div>
      {(payload.notes || payload.downtimeMinutes != null || payload.startedAt || payload.finishedAt || payload.feedback) && <details><summary>查看其他提交內容</summary><p>{payload.notes || ""}</p>{payload.downtimeMinutes != null && <p>停機 {payload.downtimeMinutes} 分鐘</p>}{payload.feedback && <p>{typeof payload.feedback === "string" ? payload.feedback : payload.feedback.comment || "診斷回饋"}</p>}</details>}
    </div> : <div className="cmdc-incomplete">
      <p>{missingLabels.length ? `下一步：${missingLabels[0]}` : "請補齊必要內容。"}</p>
      {(missingFields.includes("result") || missingFields.includes("RESULT")) && <fieldset><legend>本次處理結果</legend><div className="cmdc-quick-options">{(Object.keys(resultLabels) as Array<keyof typeof resultLabels>).map((value) => <button type="button" key={value} disabled={!canWrite || busy} aria-pressed={false} onClick={() => onResult?.(value)}>{resultLabels[value]}</button>)}</div></fieldset>}
      {(missingFields.includes("causeStatus") || missingFields.includes("CAUSE_STATUS")) && <fieldset><legend>故障原因確認</legend><div className="cmdc-quick-options"><button type="button" disabled={!canWrite || busy} onClick={() => onCauseStatus?.("UNCONFIRMED")}>尚未確認</button><button type="button" disabled={!canWrite || busy} onClick={() => onCauseStatus?.("CONFIRMED")}>已確認</button></div></fieldset>}
      <ul>{missingLabels.map((label) => <li key={label}>{label}</li>)}</ul>
    </div>}
    {draft.legacyConflictCount ? <LegacyDraftCompare draft={draft} alternates={alternates} busy={busy} onReconcile={onReconcile} /> : null}
    {confirmation?.message && <p className="cmdc-message" role="status">{confirmation.message}</p>}
    <footer className="cmdc-actions">{onReview?<button type="button" className="button button-primary" disabled={busy} onClick={onReview}>核對維修成果</button>:<Link className="button button-primary" to={editHref}>前往維修成果核對</Link>}{!onReview&&isComplete&&canWrite&&!draft.legacyConflictCount&&onConfirm&&<details><summary>在此確認（選用）</summary><button className="button button-secondary" type="button" disabled={busy||draft.state!=="PENDING"} onClick={onConfirm}>{busy?"正在儲存…":"確認並儲存維修紀錄"}</button></details>}</footer>
  </article>;
}

const compareFields = ["actionTaken", "result", "causeStatus", "confirmedCause", "notes", "startedAt", "finishedAt", "downtimeMinutes", "feedback", "alarmOccurrenceIds"] as const;
function LegacyDraftCompare({ draft, alternates, busy, onReconcile }: { draft: MaintenanceDraft; alternates: MaintenanceDraftAlternate[]; busy: boolean; onReconcile?: Props["onReconcile"] }) {
  const [candidateId, setCandidateId] = useState("");
  const [selected, setSelected] = useState(draft.payload);
  const alternate = alternates.find((item) => item.id === candidateId);
  useEffect(() => { setSelected(draft.payload); }, [draft.id, draft.version]);
  return <section className="cmdc-conflict" aria-label="比較舊草稿">
    <h4>有先前未完成的草稿</h4>
    {!alternates.length ? <p>目前沒有可合併的舊草稿；若待比較版本已建立正式紀錄，請先恢復該紀錄。</p> : <>
      <label>選擇要比較的草稿<select value={candidateId} onChange={(event) => setCandidateId(event.target.value)}><option value="">請選擇</option>{alternates.map((item) => <option key={item.id} value={item.id}>{item.origin === "CHAT" ? "AI 助手" : "工作台"} · {shortDate(item.updatedAt)}{item.recordId ? " · 已有正式紀錄，需先恢復" : ""}</option>)}</select></label>
      {alternate && <>
        {alternate.recordId ? <p>此版本已有正式維修紀錄，不能合併或再次提交；請先使用恢復流程。</p> : <>
          <div className="cmdc-diff-list">{compareFields.map((field) => {
            const oldValue = alternate.payload[field];
            const currentValue = selected[field];
            if (JSON.stringify(oldValue ?? null) === JSON.stringify(currentValue ?? null)) return null;
            return <div key={field}><strong>{fieldLabel(field)}</strong><p>目前：{displayValue(currentValue)}</p><p>舊版：{displayValue(oldValue)}</p><button type="button" className="button button-secondary" disabled={busy} onClick={() => setSelected((value) => ({ ...value, [field]: oldValue }))}>採用舊版欄位</button></div>;
          })}</div>
          <button type="button" className="button button-secondary" disabled={busy} onClick={() => onReconcile?.(alternate, selected)}>套用已選欄位並保留舊版</button>
        </>}
      </>}
    </>}
  </section>;
}

function displayValue(value: unknown) { return value == null || value === "" ? "（空白）" : typeof value === "string" ? value : JSON.stringify(value); }

function ConfirmedCard({ record, incident, confirmation, editHref, onRecover, busy }: { record?: MaintenanceRecord | null; incident?: Props["incident"]; confirmation?: MaintenanceConfirmation | null; editHref: string; onRecover?: () => void; busy: boolean }) {
  const incomplete = confirmation?.phase === "INCOMPLETE" || confirmation?.phase === "REVIEW_REQUIRED";
  return <article className="chat-maintenance-draft-card is-confirmed" aria-label="正式維修紀錄結果"><header className="cmdc-header"><div><h3>{incomplete ? "紀錄已建立" : "正式維修紀錄"}</h3><span>{record?.recordNo || "已確認"} · {incident?.incidentNo || "維修事件"}</span></div><span className="cmdc-state is-ready">已保存</span></header><div className="cmdc-confirmed-copy"><p>事件目前狀態：{incident ? incidentStatus(confirmation?.incidentStatus || incident.status) : confirmation?.incidentStatus ? incidentStatus(confirmation.incidentStatus) : "請返回工作台核對"}</p><p>{confirmation?.message || (record?.result === "RESOLVED" ? "請返回工作台核對設備恢復與警報，再確認結案。" : "本次處理已記錄，維修可依事件狀態繼續。")}</p></div><footer className="cmdc-actions">{incomplete && confirmation?.retryable && onRecover && <button type="button" className="button button-secondary" disabled={busy} onClick={onRecover}>{busy ? "正在恢復…" : "重試未完成步驟"}</button>}{record && <Link className="button button-primary" to={`/maintenance/${record.incidentId}?tab=reports&record=${encodeURIComponent(record.id)}`}>查看維修紀錄 {record.recordNo}</Link>}<Link className="button button-secondary" to={incident?.id ? `/workspace/${incident.id}` : editHref}>返回工作台</Link></footer></article>;
}

function fieldLabel(value: string) {
  const key = value.toLowerCase();
  return ({ equipmentcode: "選擇設備", incidentid: "選擇或建立維修事件", actiontaken: "補充實際維修內容", result: "選擇處理結果", causestatus: "確認故障原因狀態", confirmedcause: "補充已確認的原因", notes: "查看補充紀錄" } as Record<string, string>)[key] || value;
}
function incidentStatus(status: Incident["status"]) { return ({ OPEN: "待處理", DIAGNOSING: "處理中", IN_REPAIR: "處理中", RESOLVED: "維修完成・待交付", CLOSED: "已結案" })[status]; }
function shortDate(value: string) { return new Intl.DateTimeFormat("zh-TW", { timeZone: "Asia/Taipei", month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" }).format(new Date(value)); }
