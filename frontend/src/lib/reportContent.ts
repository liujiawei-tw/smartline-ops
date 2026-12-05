import type { DraftPayload } from "../types";

// 退役獨立原因欄位；舊 DTO 保留相容，不再由正文推導。
export function extractExplicitCause(_text: string | undefined): string { return ""; }
export function deriveReportCause(payload: DraftPayload): DraftPayload {
  return payload.causeStatus === "UNCONFIRMED" && payload.confirmedCause === ""
    ? payload : { ...payload, causeStatus: "UNCONFIRMED", confirmedCause: "" };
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
