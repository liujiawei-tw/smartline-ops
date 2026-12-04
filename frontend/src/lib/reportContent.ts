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
