import assert from "node:assert/strict";
import test from "node:test";
import { extractExplicitCause, appendReportText, applyReportCandidate, reconcileReportSources, deriveReportCause } from "../src/lib/reportContent.ts";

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

test("新來源只帶入一次，已整理正文不被重建",()=>{
 const first={id:"a",kind:"NOTE",occurredAt:"2026-12-05T00:00:00Z",payload:{text:"已完成檢查"}};
 const second={id:"b",kind:"CHECK_RESULT",occurredAt:"2026-12-05T01:00:00Z",payload:{text:"檢查項目：軸承；結果：異常",note:"有異音"}};
 const third={id:"c",kind:"REPORT_REQUESTED",occurredAt:"2026-12-05T01:00:00Z",payload:{description:"現場有異音"}};
 const original={sourceActivityIds:["a"],actionTaken:"已完成軸承檢查並記錄",notes:""};
 const next=reconcileReportSources(original,[first,second,third]);
 assert.equal(next.actionTaken,"已完成軸承檢查並記錄\n檢查項目：軸承；結果：異常；有異音");
 assert.equal(next.notes,"現場觀察：現場有異音");
 assert.deepEqual(next.sourceActivityIds,["a","b","c"]);
 assert.equal(reconcileReportSources(next,[first,second,third]),next);
});
test("舊草稿原文已完整帶入可升級，摘要未能核對時不覆蓋",()=>{
 const source={id:"a",kind:"NOTE",occurredAt:"2026-12-05T00:00:00Z",payload:{text:"完成測試"}};
 const exact=reconcileReportSources({actionTaken:"完成測試"},[source],"2026-12-05T01:00:00Z");
 assert.deepEqual(exact.sourceActivityIds,["a"]);
 const old={actionTaken:"未完成測試"};
 assert.equal(reconcileReportSources(old,[source],"2026-12-05T01:00:00Z"),old);
});

test("原因隨實際正文自動更新，不需要重填；無證據不沿用舊原因", () => {
  const first = deriveReportCause({actionTaken:"檢查發現軸承卡死，已更換軸承。"});
  assert.equal(first.confirmedCause,"軸承卡死");
  assert.equal(first.causeStatus,"CONFIRMED");
  const next=applyReportCandidate(first,"檢查發現接頭鬆脫，已重新固定。");
  assert.equal(next.confirmedCause,"接頭鬆脫");
  assert.equal(applyReportCandidate(next,"已完成測試。").causeStatus,"UNCONFIRMED");
  assert.equal(extractExplicitCause("原因為軸承卡死。後續確認原因尚未查明。"),"");
});
