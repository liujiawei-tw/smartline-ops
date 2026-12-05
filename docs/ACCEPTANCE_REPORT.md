# SmartLine-Ops 第五階段靜態驗收報告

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
