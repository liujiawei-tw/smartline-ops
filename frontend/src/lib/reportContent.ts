import type { DraftPayload } from "../types";

// 只擷取工程師明確陳述的原因，不以換零件、設備恢復等事實反推根因。
export function extractExplicitCause(text: string | undefined): string {
  const candidates = (text || "").split(/[\n。！？；!?;]/u).map(line => {
    const value = line.trim();
    const match = value.match(/(?:已確認(?:的)?(?:故障)?原因(?:為|是|[:：])|(?:故障|異常|停機|主要)?原因(?:為|是|[:：])|根因(?:為|是|[:：])|確認(?:故障|異常|停機)(?:是|為)?(?:由於|因為|因))\s*(.+)$/u);
    if (!match || /可能|疑似|推測|懷疑|尚未|未確認|未能確認|沒有確認|無法確認|不確定|待確認|假設|排除不了|並非|不是/u.test(value)) return "";
    return match[1].split(/[，,]/u)[0].trim().slice(0, 4000);
  }).filter(Boolean);
  return [...new Set(candidates)].join("；").slice(0, 4000);
}

export function appendReportText(current: string | undefined, incoming: string) {
  const text = current || "";
  const value = incoming.trim();
  if (!value || text.split("\n").some(line => line.trim() === value)) return text;
  return text.trim() ? text + "\n" + value : value;
}

export function applyReportCandidate(payload: DraftPayload, actionTaken: string): DraftPayload {
  // 正文若移除原本自動擷取的原因，不能沿用該確認結果。
  const oldCause = extractExplicitCause(payload.actionTaken);
  return oldCause && payload.confirmedCause === oldCause && extractExplicitCause(actionTaken) !== oldCause
    ? { ...payload, actionTaken, causeStatus: "UNCONFIRMED", confirmedCause: "" }
    : { ...payload, actionTaken };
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
  return { ...payload, actionTaken: action, notes, ...(track ? { sourceActivityIds: [...ids] } : {}) };
}
