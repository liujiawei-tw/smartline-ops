import type { DraftPayload } from "../types";

// 原因僅從目前實際維修正文擷取；不從處置結果、歷史原因或 AI 推測反推。
const explicitCause = /(?:已核實(?:的)?(?:故障)?原因|已確認(?:的)?(?:故障)?原因|(?:故障|異常|停機|主要)?原因|根因)(?:為|是|[:：]|在於)\s*(.+)$|(?:故障|異常|停機)(?:是|為)?(?:由於|因為|因)\s*(.+)$/u;
const observedCause = /^(?:(?:經|現場|實際|拆機|拆解|檢查|檢測|排查|拆檢|測試|後|已|確認|核實)\s*)*(?:發現|查出|查明|檢出|確認|核實)\s*(.+)$/u;
const defect = /(?:卡死|卡住|磨損|斷裂|破裂|破損|鬆脫|鬆動|接觸不良|短路|斷路|漏油|漏氣|堵塞|阻塞|燒毀|燒壞|失效|損壞|故障|過載|散熱不良|供電不足|偏移|變形|缺油|積碳|異物|過熱|皮帶斷掉|線路脫落)(?:所致|造成)?$/u;
const uncertain = /可能|疑似|推測|懷疑|尚未|未確認|未能確認|未查明|沒有確認|無法確認|不確定|待確認|假設|排除不了|並非|不是|未發現|沒有發現|未見|無異常|未損壞|沒有損壞|建議|應檢查|請檢查|若|如果/u;
export function extractExplicitCause(text: string | undefined): string {
  const candidates: string[] = [];
  for (const line of (text || "").split(/[\n。！？；!?;，,]/u)) {
    const value = line.trim();
    if (!value) continue;
    if (uncertain.test(value)) {
      if (/原因|根因|不是|並非|未確認|無法確認|未查明/u.test(value)) candidates.length = 0;
      continue;
    }
    const explicit = value.match(explicitCause);
    const observed = value.match(observedCause);
    const candidate = (explicit?.[1] || explicit?.[2] || (observed && defect.test(observed[1].trim()) ? observed[1] : "")).trim();
    if (candidate && !candidates.includes(candidate)) candidates.push(candidate);
  }
  return candidates.join("；").slice(0, 4000);
}
export function deriveReportCause(payload: DraftPayload): DraftPayload {
  const confirmedCause = extractExplicitCause(payload.actionTaken);
  const causeStatus = confirmedCause ? "CONFIRMED" : "UNCONFIRMED";
  return payload.causeStatus === causeStatus && payload.confirmedCause === confirmedCause
    ? payload : { ...payload, causeStatus, confirmedCause };
}

export function appendReportText(current: string | undefined, incoming: string) {
  const text = current || "";
  const value = incoming.trim();
  if (!value || text.split("\n").some(line => line.trim() === value)) return text;
  return text.trim() ? text + "\n" + value : value;
}

export function applyReportCandidate(payload: DraftPayload, actionTaken: string): DraftPayload {
  return deriveReportCause({ ...payload, actionTaken });
}

// 每一筆來源只帶入一次；人工整理過的正文不被重建。
export type ReportSource = { id: string; kind: string; occurredAt: string; payload: Record<string, unknown> };
export function reportSourceText(source: ReportSource): string {
  const value = source.payload || {};
  const main = typeof value.text === "string" ? value.text : typeof value.description === "string" ? value.description : "";
  const note = source.kind === "CHECK_RESULT" && typeof value.note === "string" ? value.note.trim() : "";
  const text = [main.trim(), note].filter(Boolean).join("；");
  return text && source.kind === "REPORT_REQUESTED" ? "現場觀察：" + text : text;
}
export function containsReportSourceText(body: string, text: string): boolean {
  return ("\n"+body.trim()+"\n").includes("\n"+text.trim()+"\n");
}
export function reconcileReportSources(payload: DraftPayload, sources: ReportSource[], legacyCutoff?: string): DraftPayload {
  const ids = new Set(payload.sourceActivityIds || []);
  let action = payload.actionTaken || "", notes = payload.notes || "";
  let legacyUntracked = false;
  for (const source of sources) {
    if (ids.has(source.id)) continue;
    const text = reportSourceText(source);
    if (!text) continue;
    const observation = source.kind === "REPORT_REQUESTED";
    const body = observation ? notes : action;
    // 舊草稿不含追蹤 ID 時，先前已可能被人工摘要的內容不自動覆蓋；介面另列待核對來源。
    if (containsReportSourceText(body,text)) { ids.add(source.id); continue; }
    if (payload.sourceActivityIds === undefined && legacyCutoff && Date.parse(source.occurredAt) <= Date.parse(legacyCutoff)) {legacyUntracked=true;continue;}
    if (observation) notes = appendReportText(notes, text); else action = appendReportText(action, text);
    ids.add(source.id);
  }
  const track = payload.sourceActivityIds !== undefined || !legacyUntracked;
  if (action === (payload.actionTaken || "") && notes === (payload.notes || "") && (!track || (payload.sourceActivityIds !== undefined && ids.size === payload.sourceActivityIds.length))) return payload;
  // 舊草稿如無不明來源即可升級追蹤；有疑義時保留舊正文，避免重複帶入。
  return deriveReportCause({ ...payload, actionTaken: action, notes, ...(track ? { sourceActivityIds: [...ids] } : {}) });
}
