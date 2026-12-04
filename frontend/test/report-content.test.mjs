import assert from "node:assert/strict";
import test from "node:test";
import { extractExplicitCause, appendReportText, applyReportCandidate } from "../src/lib/reportContent.ts";

test("擷取明確根因，不把推測或復機成功當成已確認原因", () => {
  assert.equal(extractExplicitCause("確認馬達過載原因為軸承卡死。已更換軸承。"), "軸承卡死");
  for (const text of ["疑似原因為軸承磨損。", "未能確認原因為軸承卡死。", "更換軸承後運轉正常。", "故障原因不是軸承卡死。"]) assert.equal(extractExplicitCause(text), "");
});
test("採用候選只替換正文，原有結果與補充資料不遺失", () => {
  const draft = { actionTaken: "確認原因為軸承卡死。", confirmedCause: "軸承卡死", causeStatus: "CONFIRMED", result: "PARTIAL", notes: "待測試" };
  const next = applyReportCandidate(draft, "確認原因為軸承卡死。已更換軸承。");
  assert.equal(next.actionTaken, "確認原因為軸承卡死。已更換軸承。");
  assert.equal(next.confirmedCause, "軸承卡死");
  assert.equal(next.result, "PARTIAL");
  assert.equal(next.notes, "待測試");
  const changed = applyReportCandidate(draft, "原因不是軸承卡死。");
  assert.equal(changed.causeStatus, "UNCONFIRMED");
  assert.equal(changed.confirmedCause, "");
  assert.equal(draft.actionTaken, "確認原因為軸承卡死。");
});
test("重送同一行不重複累積", () => {
  assert.equal(appendReportText("已檢查設備", "已檢查設備"), "已檢查設備");
  assert.equal(appendReportText("已檢查設備", "已更換軸承"), "已檢查設備\n已更換軸承");
});
