# SmartLine-Ops 第五階段靜態驗收報告

## 2026-12-05 合併前狀態（使用者授權整合 main，非驗收通過）

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

- 語音長連線安全及資源收尾：`f59815c`；帳號身分與請求錯誤：`3756728`；AI 草稿／交付指引及 CI 初始化：`f6bf102`；共用服務及 MCP UUID/權限版本：`8760054`；前端逾時／載入競態：`4b020aa`；隔離 CI Linux 文件目錄與 Maven 下載重試：`bf93649`。
- 全站表單設計集中：`af775c3`。正文衍生原因：`b39d9c5`。故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。
- 最新後端 CI：`MaintenanceConfirmationServiceTest.feedbackFailureRetryResumesExistingRecordWithoutReissuingCreate`（預期錯誤與實際 CONFLICT 不符）、`saveAttemptIntentPersistsUnknownResultAndKeepsIncidentInRepair`（CONFLICT）。目前不能將失敗判定為僅測試 fixture 問題。前端獨立 build/test 在該 verify job 未執行至該步驟；瀏覽器 job 已實際啟動 Compose 與 React。
- 真實隔離瀏覽器：種子產線／文件初始化、三角色登入與首頁、1440/1024/390 寬度的指定頁面渲染及無整頁水平溢位、使用者管理／文件搜尋、操作員報修與權限拒絕、工程師正文帶入與原因擷取、手機切換保留正文、無原因獨立輸入與重複確認按鈕，均有 PASS 紀錄。正式維修紀錄 POST confirm 等待回應 30 秒逾時，原因未定位；正式 MR 正文/原因一致性、事件狀態、紀錄詳情等後續斷言未執行，不標 PASS。262 為 log 中 PASS 檢查次數，非 262 個獨立功能。
- FUXA 初始化及實際運作依使用者要求 DEFERRED；真實 Gemini 回答／語音實機、主觀視覺比對、完整 30 題評估、正式 VPS 等未驗證。新 CI 的結果須依對應 SHA 查核，不能沿用舊版成功。此次整合授權不等於正式部署授權，不移除驗收或發布門檻。

---

## 歷史紀錄

日期：2026-12-05。分支 feature/maintenance-workflow-refinement。起點 7aa3fea，修正基準 2d4b376157467d53e439101f25985abbde54111d。本報告記錄已執行的部分靜態審查及實作，不是全站驗收合格聲明。

## 七維度結果

| 維度 | 判定 | 依據及缺口 |
|---|---|---|
| 需求完整性 | NOT VERIFIED | [需求追溯矩陣](REQUIREMENTS_TRACEABILITY.md) 共18個需求群組；尚欠部分模組完整核對 |
| 前端視覺 | NOT VERIFIED | 已檢視 token、共用元件及頁面；核准原圖未取得，未渲染 |
| UX | NOT VERIFIED | 已修正版本衝突、恢復、語音、知識版本入口；未完整逐項核對所有使用路徑 |
| 功能完整性 | NOT VERIFIED | 重點核對 MR、AI/MCP、監控、知識鏈；尚欠全部功能鏈 |
| 程式邏輯 | NOT VERIFIED | 修正下列競態、鎖、生命週期，不能排除未審查缺陷 |
| 異常處理 | NOT VERIFIED | 已處理部分提交、過期、停用及 run 切換；未完整核對全部失敗情境 |
| 架構合理性 | NOT VERIFIED | 延續原有架構、共用交易與元件；尚欠整體依賴審查 |

## 修正提交與複核證據

| Commit | 修正 |
|---|---|
| 2902e1a | 工作來源雙向集合核對、未完成提交阻擋、MR 版本遞增、草稿逾期恢復與鎖順序；避免聊天縮短草稿期限 |
| 0c0edbd | 來源重新核對、部分成功不提前清除本機資料、遠端 MR 鎖定與對話隔離 |
| 53b1d14 | 知識索引停用/版本競態、現行 run、設備控制共用鎖、警報歸屬、MCP 補充欄位、預覽情境與停機時間差 |
| d046faf | AI 讀取時草稿 ID/版本傳至 MCP 並在交易核對；非同步對話隔離及續作 |
| 3f445f0 | 知識新版上傳入口及共用語音逾時 |
| 2d4b376 | 人工確認授權五分鐘有效；遠端 MR 建立後保留尚未提交的本機文字 |

## 情境推演

- S01 完整異常至結案：部分主路徑已追蹤；FUXA/各角色端到端 NOT VERIFIED。
- S02 工作來源新增/已消耗：雙向集合檢查 PASS（靜態特定條件）。
- S03 MR 部分提交：已有紀錄的寫入保護、續作與交付門檻已強化；所有跨交易時序 NOT VERIFIED。
- S04 AI 與其他入口同時改稿：MCP 預期版本檢查 PASS（靜態特定條件）。
- S05 文件索引與停用/新版交錯：最終狀態及版本檢查 PASS（靜態特定條件）。
- S06 新 run 與控制未完成：新鮮度及設備鎖保護已實作；控制全路徑 NOT VERIFIED。
- S07 網路、語音、切換情境：部分錯誤及恢復路徑已修正；NOT VERIFIED。
- S08 三角色實際視覺、RWD、鍵盤與觸控：NOT VERIFIED。

## UX 依據

Ben Shneiderman 八大黃金法則（https://www.cs.umd.edu/users/ben/goldenrules.html）。Alan Dye 無等同八大法則的公開正式量表，沿用以人為中心、資訊層級、內容優先、情境連續、細節品質等維度，參考 Apple HIG（https://developer.apple.com/design/human-interface-guidelines/）。不模仿 Apple 外觀，不給無證據的整體分數。

## 限制及未完成

未完成全部頁面/方法逐行審查、FUXA/Node-RED、合成資料生成器及全部 P0/P1/P2 缺陷閉合。未執行測試、建置、Docker、瀏覽器、真實 Gemini/MCP/語音或 V14 migration；既有 Gemini CI 啟動問題不在本輪修正範圍。未修改 main 或部署正式環境。自動觸發 CI 不作本輪驗收證據。

第五階段整體：NOT VERIFIED；未達完整交付門檻。

## 補充複核：已定位的未通過項目

以下是靜態審查發現的具體缺口，而非僅缺少實測。保留原報告的整體 NOT VERIFIED 判定，但下列特定項目為 FAIL，不得將本輪六筆修正解讀成所有 P0/P1/P2 已關閉。

| ID | 分級 | 仍未通過的問題與證據 |
|---|---|---|
| O01 | P0 | 自然語言警報確認仍走 ChatService → McpWriteTools.confirmAlarmClear → AlarmClearService.confirm → IndustrialService.sendCommand；工作台則經 MaintenanceControlService.reserveConfirm/reserveOperation 寫入 CONTROL_ACTION。尚未完整共用同設備的持久化在途回執，可能使交付看不到另一入口的控制命令。須保留已確認的自然語言控制能力，從共用控制授權、回執與交易邊界修正。 |
| O02 | P1 | MaintenanceService.workspaceDraft/getDraft 依 owner 限制，而 createDraftRecordFromMcp 阻擋案件任何未完成正式紀錄；原草稿擁有者若停用／刪除，缺少已證實的有稽核接管或安全續作機制，可能卡住案件。不可直接移除 owner 授權。 |
| O03 | P1 | useReportDraft 在本頁收到 recordId 時已保留本機衝突文字，但正常恢復仍依 enabled、locked、draft.id。跨重載／後續新草稿時的舊本機未提交文字恢復入口未完整，不能聲稱所有離線內容均可取回。 |
| O04 | P2 | frontend/src/ui/primitives.css 等仍有歷史規則與後段覆蓋；tokens 已集中，但尚未證明所有頁面 cascade、尺寸及可操作區域一致。核准圖未取得、未渲染，視覺不能驗收通過。 |
| O05 | 既有排除事項 | Gemini CI 隔離環境初始化缺少設定（前次 browser-acceptance 失敗）；本輪未修 CI。AI 不可用時整站正常啟動的要求仍未證實。 |

另有 FUXA/Node-RED 全流程、合成資料生成及關聯、全 API/方法與 CSS 分支等未完成完整審查；不得宣稱 PASS。O01–O04 尚未達「所有 P0/P1/P2 修正並複核」門檻。

### 本輪工程決策
- 沿用原有架構、資料表、MCP、鎖及 UI 元件，不新增服務、框架或 migration。
- 確認 token 新增 300 秒期限；語音 ready timeout 為 15 秒；停機時間差以完整分鐘核對。舊未完成 token 需重新簽發，不沿用。
- 聊天更新草稿攜帶實際讀取的 ID 與版本；模型不得以更新版取代；尚未確認的案件關聯不自動覆寫其他案件草稿。
- 新版知識文件仍保留舊版本與引用，READY 不等同現行可檢索。實際索引及 MCP 參數序列化未執行驗證。

## 第二輪修正與靜態複核（2026-12-05）
本輪由 ae17d5a 起續作；程式碼基準 662edac。原報告保留歷史，不得將前段的 FAIL 解讀為本輪未實作，亦不得將本輪提交解讀為整站驗收 PASS。

| 項目 | 修正與靜態證據 | 本輪判定 |
|---|---|---|
| O01 | ChatService/McpWriteTools 的警報確認經 MaintenanceControlService.confirmChatAlarmClear；V15 持久化無案件控制回執；同設備 advisory lock 與 PENDING 檢查；預覽保存 occurrence、設備基準及 run；正式紀錄及交付檢查兩種回執。 | 已修正原本聊天入口繞過回執的缺口；完整異常時序未通過，見 O07。 |
| O02 | MaintenanceService.unavailableOwnerSubmission/recoverUnavailableOwnerSubmission、MaintenanceController、WorkspaceReportPage；原帳號停用、刪除或失去工程權限時由工程角色明確續作已持久化 MR；不轉讓草稿、不重建 MR、不修改原確認內容；V16 SUBMISSION_RECOVERED 歷程。 | 修正已實作；資料庫交易與所有版本變動時序尚未證實。 |
| O03 | LocalReportRecovery、workspaceOutbox、WorkspaceReportPage；依 userId/incidentId 讀取舊本機備份，即使原草稿鎖定或後端暫時不可用仍有唯讀入口；確認後才刪指定備份。 | 原缺少恢復入口已修正；IndexedDB 實際持久性及重新載入未執行驗證。 |
| O04 | tokens.css、primitives.css、reports.css、workspace.css、operations.css；整理共用焦點、字級、觸控高度與重複規則，按鈕基礎定義先於變體。 | 靜態修正已提交；完整 cascade、核准圖與實際 RWD 仍 NOT VERIFIED。 |
| O05 | OptionalGeminiEnvironment、spring.factories、ChatService、WorkspaceReportService；無 Gemini 金鑰時停用聊天模型自動配置，AI 失敗使用明確不可用回覆。未修改 CI workflow。 | 產品層修正已提交；啟動及無金鑰情境 NOT VERIFIED。 |

### 補充靜態資料核對
直接讀取 GitHub 版本的 JSON，不執行專案測試、生成器或服務：seed.json 為 2 產線、6 型號、6 設備、30 故障代碼、6 狀態、72 遙測、70 案件、100 警報、100 案件警報關聯、80 MR、120 MR 警報關聯、30 回饋、30 文件。核對 19 種非空 ID 關聯均無缺失、含 id 的資料集合無重複 ID。FUXA project 73 tags，tag mapping 6 設備，flow 15 節點且無不存在的 wire 目標，規格 12 情境。已閱讀 FUXA 生成、初始化與升級來源及合成資料生成/驗證器主要邏輯；實際初始化、生成可重現性、文件內容、工業端命令全路徑仍未實測。

### 仍未閉合的缺陷與驗收門檻
- O07（P0）：原有 refreshReceipt 僅處理 accepted 或 acceptanceUnknown 的 PENDING 回執；若 reservation 提交後、送出結果寫回前程序中斷，初始 PENDING 可能沒有任一旗標而無法自行收斂。另外未知送達時序不能僅由第一個新快照推斷命令已經結束。須有可證明的工業端命令冪等/終態或明確人工核對機制；不可為解除阻擋直接把未知命令標記成功。此處仍未通過。
- O08（P1）：MR 已寫入後、狀態轉換前若工作來源或案件版本變動，包含原確認者/接管者的續作路徑仍須完整核對如何拒絕過時成果且不造成案件永久阻擋。尚未完成所有並行時序。
- O09：全站各頁面與使用者路徑的核准視覺原圖未取得；靜態 CSS 不能證明像素、RWD、鍵盤及觸控結果。各角色完整流程與全部原始需求仍須逐項複核。

本輪新增 V15、V16，未改寫既有 migration，未執行 migration。未主動執行測試、建置、Docker、瀏覽器或正式部署，未修改 main、CI workflow。**第五階段總判定仍為 NOT VERIFIED / 未通過；不進入第六階段。** 原因不只是未執行動態驗證，也包含上述已定位的靜態缺口。

## 第三輪：依需求完整性優先順序複核（2026-12-05）
起點 b904fd8；本輪程式基準 6c83b68d23e6f6d53732fb9dfd70652e17118876。先以 PROJECT_HANDOFF §2、§5–17、§19、EXECUTION_CONTRACT 現行增量、UI_UX_SPEC 現行契約、REQUIREMENTS_TRACEABILITY R01–R18 為需求基準，再沿功能入口及後端業務規則複核。使用者明確暫不檢查 FUXA 初始化及實際運作；這些項目標記 DEFERRED（排除本輪），不是 PASS。仍不主動執行測試、建置、Docker、瀏覽器或 CI 修復，不部署、不修改 main。為修正 O07，必要地修改工業端控制契約的原始碼、生成器與既有 flow 的定向升級程式；未啟動或驗證 FUXA 初始化。

### 已知剩餘缺陷的修正及靜態複核
| 項目 | 原始碼證據與結果 |
|---|---|
| O07 控制回執中斷／未知終態 | 9119ce5：IndustrialService.reconcileCommand、MaintenanceControlService.refreshReceipt/updatePendingReceipt、AlarmClearService，industrial/fuxa/upgrade-control-receipts.cjs、flows.json、generate.mjs。工業端先將同命令 UUID、參數指紋及 APPLIED 回執與模擬狀態一起原子替換保存；重送同 ID 不再執行，異參數或已封存拒絕。RECONCILE_CONTROL 查到 APPLIED 或原子建立 SEALED；後者只表示拒絕遲到命令，不證明舊版命令從未執行。後端取得回執終態後，須等同一 current run、sequence 大於回執所載序號的有效快照；APPLIED 且預期效果符合才標記 OBSERVED；未知封存不冒充成功。若工業端不可用或舊版不支援，保持 PENDING。原缺陷的處理路徑已實作；靜態契約已複核，真實工業端與持久性驗證 DEFERRED。 |
| O08 正式 MR 保存與狀態轉換競態 | 40a750e：MaintenanceService.resolveAfterConfirmedRecord、hasCompletedRecordDisposition/hasDeferredResolution、MaintenanceConfirmationService、MaintenanceWorkflowService、WorkspaceReportPage/AssistantPage/ActivityTimeline。以案件列鎖核對 MR 同交易保存的版本收據與尚未核對工作來源。若版本或來源變更，保留原 MR 及回饋，保存 SUBMISSION_RECOVERED（statusOutcome REVIEW_REQUIRED），維持 IN_REPAIR；不以最新版本替代核對、不自動交付。完成舊 MR 的處置後可建立新一輪成果。已進 RESOLVED 後若有新工作來源，交付仍須拒絕並引導繼續維修。原缺陷針對性修正已實作，指定靜態守門條件已複核。 |
| 回執交易邊界與並行更新 | 6c83b68：案件交易中只在設備 advisory lock 下讀持久回執，不在案件寫入交易內呼叫工業 HTTP；非交易查詢可核對回執；回執 JSON compare-and-set 防止晚到的回覆覆蓋已更新終態。 |
| 確認完整 payload 與情境保留 | 6c83b68：WorkspaceReportPage.reviewedPayload 核對正文、原因、結果、補充、設備、事件、警報與工作來源 ID、起訖、停機時間及回饋；正式送出前再次比較伺服器內容和本頁內容。App.ReportRedirect 保留原查詢參數；WorkspacePage 提供返回原 AI 對話入口，AssistantPage 尋找本人原 session，必要時讀後續分頁，不誤開新對話。 |

工程決策：回執未知保留 15 秒正常送出窗口，之後只查詢／封存原命令 ID，不自動重新執行；新協定使用原工業 API、原持久狀態檔，不增加服務或 migration。回執不自動淘汰，避免封存 ID 被重送；模擬環境長期回執容量管理需後續評估。歷史已送命令若無工業端回執，只能標示未知；舊版部署須同步升級工業端才能核對新協定。既有 V1–V16 migration 未更改。

### 本輪驗收判定（依指定順序）
| 維度 | 判定 | 證據與限制 |
|---|---|---|
| 需求完整性 | PARTIAL / NOT VERIFIED | 原始與增量需求已納入 R01–R18；原先 O07/O08 及完整確認、AI 返回情境的實作缺口有修正；未完成每一條原始需求／全部角色與頁面的逐方法、逐分支閉環證明。 |
| 功能完整性 | PARTIAL / NOT VERIFIED | 共同控制回執、正式 MR 續作與重新核對、AI 入口返回已完成對應程式鏈；完整所有入口及舊資料遷移相容性未實證。 |
| 程式邏輯正確性 | PARTIAL / NOT VERIFIED | O07 的持久終態＋封存＋序號門檻；O08 的保存版本收據與新來源守門；回執 CAS、完整 payload 比對具靜態證據。不外推到所有其他程式路徑。 |
| 異常處理 | PARTIAL / NOT VERIFIED | 失聯未知保持 PENDING、封存拒絕晚到命令、過時成果保留不越權轉換；其他跨服務失敗與實際恢復未全部核對。 |
| 架構合理性 | PARTIAL / NOT VERIFIED | 保留既定架構、共用業務服務與設備級交易鎖；不增加容器、UI framework、資料庫或 migration；仍欠全站重複邏輯及安全邊界窮盡審查。 |

前端視覺、真實 UX、原核准圖比較仍無足夠證據；不得以 CSS 或連結修正宣稱畫面符合。FUXA 初始化/真實運作依本輪指令 DEFERRED。所有實際建置、測試、CI 修復、V14–V16 遷移、Gemini 真實整合、資源與正式部署本輪未執行。

**第五階段整體未通過。** O07/O08 的具體修正已提交，不能再把原本缺少實作的問題當作沒有修正；但尚無足夠證據關閉所有需求與驗收門檻，不標記為全案 PASS，也不進入第六階段。

## 第四輪：原始需求、工作來源及資料持久化（2026-12-05）

起點 2a9ab66，程式基準 2a8bc6e。依指定順序先核對 PROJECT_HANDOFF、EXECUTION_CONTRACT 及現行 UI_UX_SPEC，再追蹤 API、服務、資料約束及例外路徑。發現下列確切實作缺陷並修正，不以既有綠燈或靜態原型充當驗收。

| 缺陷 | 修正及可追溯證據 | 靜態複核範圍 |
| --- | --- | --- |
| R06 現場觀察來源不一致 | 0b8456c：MaintenanceService.reviewableReportSources 同時供草稿預填、MaintenanceController.workspace-report-sources、最終交易核對及未核對判斷；REPORT_REQUESTED 依既有 reportContent.ts 分流到補充而非維修正文。 | 同一非空來源集合及雙向核對已確認；真實提交未執行。 |
| R08 選填欄位無法手動修改 | 0b8456c、2a8bc6e：ReportConfirmForm 可編輯起訖、停機分鐘與診斷回饋；獨立選填區、台灣時間轉 UTC、共用 token 尺寸／焦點；保留原契約的完整分鐘差值驗證。 | 前後端欄位、限制與傳入既有 payload 已核對；畫面未渲染。 |
| R08/R13 不相關回饋被誤判為提交完成 | eeaaad0：MaintenanceService.feedbackIdForDraft 核對 MR、案件、原確認者、回饋內容及非獨立訊息關聯；新回饋採草稿衍生固定 UUID，兼容符合條件的舊資料；已確認草稿可只續作原回饋。 | 交易內寫入、歷史帳號關聯及確認狀態呼叫點已核對；舊資料實際續作未執行。 |
| R08 停機數值截斷／溢位 | eeaaad0、2a8bc6e：parseDowntimeMinutes 以精確整數轉換，拒絕負值、小數或溢位；確認起訖及停機差值；前端相同限制。 | 數值驗證與紀錄轉換已核對。 |
| R11 帳號重建或權限異動後舊授權仍可能使用 | 0b8456c：McpUserScopeRegistry scope/grant 綁帳號 UUID、角色、auth_version 及一次性參數；草稿 token 加 auth_version 驗證，舊短效 token 需重取。 | 指定帳號刪除重建、停用及權限版本 guard 已核對；全部越權競態未實測。 |
| R10 上傳成功後排程拒絕會刪原文件 | eeaaad0、2a8bc6e：KnowledgeService 在 DB 登記後保留檔案；派送失敗保留舊 READY 或標記 FAILED；SeedDataLoader 共用派送；KnowledgeIndexJob 完成釋放去重，啟動後恢復未完成索引。 | 登記、排程失敗、重啟恢復及單 JVM 同文件排程去重的程式路徑已核對；實際 DB／executor 未執行。 |
| R10 向量來源混用、模型缺引用 ID | eeaaad0：索引記錄實際設定 model/dimensions，檢索僅比對同 embedding model/dimensions；ChatService 傳入 chunk ID、document ID 及版本。 | 寫入參數、SQL 過濾及模型 context mapping 已核對；真實 embedding 未執行。 |
| R10 空白表格列及欄位錯位 | eeaaad0：DocumentExtractor 忽略空白列；XLSX 保留空欄位位置。 | PDF/DOCX/XLSX/TXT 入口與 locator 程式已核對；原檔解析未執行。 |

維持原有停機差值規則：第一筆提交曾改為各自驗證，重新對照 EXECUTION_CONTRACT §4 後在 2a8bc6e 恢復，不變更已確認需求。新增程式採既有服務、資料欄位、排程 executor，不新增 migration／服務；僅調整一處既有 seed test 的 constructor mock 以符合依賴，未執行測試。重啟索引恢復採單 JVM 去重，維持既有 MVP 執行架構。

### 範圍結論與仍需證據

- 需求追溯 R01–R18 已建立，第四輪針對 R06/R08/R10/R11/R13 缺陷逐項補正。查閱 workflow 的 request／pending report／accept／review／split／resume／delivery 授權及鎖定入口、DataValidator 的固定數量／FK／時間／歷史分布規則、正式 compose/nginx 的內網與 public 路由限制。此為指定原始碼證據，不代表所有路徑逐分支完成驗證。
- 未通過的證據門檻仍包含核准 Fluid Workspace 原圖與實際 React 畫面比對、三角色完整互動、實際 DB migration／MCP／Gemini 整合，以及未完成逐條閉環的靜態項目。FUXA 初始化及實際運作依使用者明示 DEFERRED，不列為本輪失敗理由。其他建置、測試、CI workflow 修復、Docker、瀏覽器、部署仍 NOT_RUN。
- 第五階段總判定：**NOT VERIFIED／未通過完整驗收**。本輪已定位缺陷有對應修正，但不能從局部程式證據推出全站 PASS。不進入第六階段。

## 第五輪續作：控制授權與歷史文件索引（2026-12-05）

程式修正基準 0572e90425b876b59e1b6facd2d19e0bb249e5cd。重新追蹤 R02、R05、R08、R10、R11、R14 的程式契約，確認上一輪仍有以下具體缺陷並修改原始碼：

| 缺陷 | 靜態修正證據 |
| --- | --- |
| 警報確認、復機在取得命令預留鎖前後存在狀態變更窗口 | MaintenanceControlService.reserveConfirm、reserveOperation：持案件鎖、設備級鎖、run 鎖再次檢查案件狀態、快照新鮮度、預覽範圍、關聯警報、復機條件。缺少 run 證據一律拒絕舊預覽。 |
| 同請求 ID 競態可能取回另一位操作者的回執 | confirmAlarmClear、restore：預留返回後再次核對回執原操作者及操作類型；警報確認另比對 previewId。 |
| 案件相關聊天控制未使用相同鎖定順序 | confirmChatAlarmClear：有指定案件時先鎖案件，再鎖設備與快照，重新核對可控制狀態及新警報。獨立無案件預覽仍保留。 |
| 私有 MCP 復機工具仍可直接送命令 | McpWriteTools.restoreEquipmentOperation：grant 同時綁定 incidentId、equipmentCode、clientRequestId，改用 MaintenanceControlService.restore 共用回執。舊工具參數需依新契約調整。 |
| 工業回覆未核對實際命令 ID | IndustrialService.sendCommand：接受回覆必須攜帶同一 commandId；不符則保留未知結果，由既有回執機制核對。 |
| 重建歷史 READY 文件可能暗中重新啟用舊版本；較晚失敗可能覆蓋已 READY 狀態 | KnowledgeService.index、markFailed：歷史 READY 僅重建自己的索引，不提升為現行版；INACTIVE 不再啟動索引；失敗不把已 READY 降為 FAILED。 |

已重新讀取提交後四個程式檔，確認上述實作存在；這是指定原始碼條件的複核，不是全站 PASS。自行採用的工程決策：拒絕無 run 證據的舊預覽、私有 MCP 復機改為明確案件及穩定請求 UUID、歷史 READY 不自動復用為 current。未改原有 V1–V16 migration、CI workflow、main，未執行建置或測試。FUXA 初始化及實際運作依指示 DEFERRED，不作未通過理由。

**第五階段整體仍為 NOT VERIFIED**。尚需完整需求逐條實作證據與全站靜態分支複核，核准視覺稿也尚未取得。不能以本輪提交代替完整驗收；不得進入第六階段。
