# SmartLine-Ops — Fluid Workspace｜現行 UI/UX 與驗收契約

## 現場 UX 最新規格（2026-12-05）
本分支依 docs/ui-ux/FIELD_UX_REDESIGN_PLAN.md 執行；新維修不再使用獨立故障原因／已核實原因或原因衍生與確認；舊相容欄位保留，歷史不回寫。AI 整理直接更新同一正文並可復原。完成維修及設備交付就地引導，文字、語音可獨立使用。使用者最新要求只做必要靜態檢查與編譯，不做截圖、錄影、操作計時、逐案例結果表、瀏覽器 E2E 或第五階段驗收；不部署、不改 main。此段優先於舊原因、AI 候選與本輪驗收規定。


日期：2026-12-05（Asia/Taipei）。來源分支：`feature/maintenance-workflow-refinement`，整合目標 `main`。程式基準：`b39d9c5`。本文件取代舊 UI/UX V1、V2、V3 中與介面及互動相關的內容；舊版 prototype.html、design-tokens.json、screenshots 與測試紀錄僅為歷史參考，不是現行視覺權威。使用者核准的 Fluid Workspace 示意圖為最低視覺目標；此文件不能宣稱實際畫面已達成該目標。

## 1. 已確認產品決策

- 情境式導覽：日常頁面淺色工作區與精簡深色側欄；進入案件後使用專注工作空間，保留返回工作入口。
- 持續累積、最後核對：現場紀錄是主要工作，維修成果不是另一份必須重新敘述的表單。AI 選用、原因由正文衍生、正式資料由後端驗證。
- 允許重建前端架構及必要 API 契約；保留既有業務、權限、安全與資料。以實際操作成本與任務結果評估設計，不以新增功能數量衡量。
- 不另加 UI framework、微服務、3D 模型或新資料庫；延續 React/TypeScript/CSS/SVG 與原本後端。禁止用假 API、固定示意資料或靜態原型冒充成品。

## 2. 三角色資訊架構

| 角色 | 預設入口 | 首要任務 | 現行布局 |
| --- | --- | --- | --- |
| ADMIN | /overview | 掌握哪台設備異常、在哪裡、有無負責人 | 即時產線畫布、選取設備的 inspector、例外清單、待接手／待交付入口；維修管理另有清單 |
| ENGINEER | /workspace | 接手、處理、記錄、核對成果 | 我的工作；案件內設備與工作區並列、可收合右側 AI；手機工作／設備／AI／成果 |
| OPERATOR | /monitoring | 辨識設備、通知維修、查看進度 | 異常優先的設備清單、可查看正常設備與回報、我的報修及選用 AI |

共用登入、設備明細、獨立 AI、維修歷史及知識；使用者管理限 ADMIN，模擬控制限工程角色。權限以後端為準。既有設備多警報及待核對回報不可因視覺重構而消失。正常設備仍能回報異常；多個候選事件不要求操作員判斷技術歸屬。

## 3. 現行視覺系統

以精密工業、霧面不透明背景、清楚資訊層級為主。減少同等權重的卡片，保留必要操作區域、狀態與分隔線。設備 SVG 表達設備類型，不冒充實際位置、故障點或真實三維模型。顏色必須搭配文字或圖示，過時資料不得呈現為正常。

實際 token 來源為 `frontend/src/ui/tokens.css`（不是舊 design-tokens.json）：

| 元素 | 現行值 |
| --- | --- |
| 背景／表面 | #F1F3F5／#FFFFFF |
| 石墨／側欄選取 | #172C34／#315059 |
| 主操作／選取背景 | #087C78／#E4F2F0 |
| 故障／警告／正常 | #D13B36／#A65F08／#19734C |
| 文字次階／分隔線 | #596C79／#DCE3E8 |
| 字體 | Noto Sans TC、Microsoft JhengHei、系統字型 |
| 圓角 | 表面 16px、控制元件 10px |
| 手機主要操作高度 | 工程／操作角色 56px；ADMIN token 52px |

實際值與示意設計目標如有落差，須於真實視覺驗收確認並修正，不能以文件變更掩蓋落差。窄畫面避免導覽、鍵盤及固定工具列遮擋輸入／提交；支援 reduced motion。

## 4. 核心互動契約

ADMIN：選取設備原地查看設備與相關案件；需細節才進入設備明細或維修案件。資料不可用時顯示未知，不得用最後已知數據宣稱正常。

ENGINEER：案件為操作情境。設備區顯示最新狀態、量測、多警報與安全控制；工作區累積實際文字／語音與時間軸；右側情境 AI 可收合並保留會話。手機工具列是檢視切換，不是固定維修階段。核對成果前嘗試保存尚未送出的工作文字，失敗時不可假稱成功。保持同一案件上下文、草稿及原文。

成果：實際維修內容在補充紀錄之前。建立草稿時預填本輪 NOTE/CHECK_RESULT；現場回報保留為觀察資料。AI 整理只使用目前正文，候選可取消或採用替換正文；不擅自新增事實。故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。保存結果依 SAVE_ATTEMPT／SAVE_REPAIR／COMPLETE_DELIVERY；已有 RESOLVED 正式紀錄時只核對交付，不重填。後端驗證角色、草稿／案件版本、冪等、控制回執、新鮮度與警報條件。原始紀錄、歷史 MR 與資料庫 migration 保留。

OPERATOR：報修結果以伺服器成功回應及後續真實進度為準；不先顯示成功。已有未結案事件可查看進度或補充觀察，歸屬不明由工程角色處理。禁止工程控制、正式報告確認及結案。

## 5. 程式架構索引

- `App.tsx`、`lib/navigation.ts`、`components/Shell.tsx`：lazy routes、角色首頁、情境導覽。
- `pages/MonitoringPage.tsx`、`components/equipment/DeviceGlyph.tsx`、`pages/EquipmentPage.tsx`：工廠畫布、設備檢視及現場報修。
- `pages/WorkspaceHomePage.tsx`、`pages/WorkspacePage.tsx`、`components/equipment/WorkspaceEquipmentReadout.tsx`：任務清單、同案件設備與工作、控制與即時量測。
- `pages/WorkspaceReportPage.tsx`、`components/maintenance/ReportConfirmForm.tsx`、`lib/reportContent.ts`、`lib/useReportDraft.ts`、`lib/workspaceOutbox.ts`：正文、原因擷取、草稿版本與本機同步。
- `pages/AssistantPage.tsx`、`components/maintenance/ContextAssistantPanel.tsx`、`components/VoiceInput.tsx`：AI 對話、情境面板及語音。獨立 AI 與案件情境共用既有能力。
- `frontend/src/ui/`：tokens、shell、primitives、operations、workspace、reports、assistant 等按功能域管理。避免新增全站覆蓋層造成多重樣式權威。
- `MaintenanceController`、`MaintenanceService`、`WorkspaceReportService`、`MaintenanceConfirmationService`：正式維修、目前正文整理、草稿確認。舊直接正式紀錄 POST 與專用服務已清除；讀取及其他共用業務 API 保留。

## 6. 驗收門檻（非已完成聲明）

| 門檻 | 必驗內容 |
| --- | --- |
| Visual Fidelity | 真實 React 登入後，與使用者核准示意圖比較資訊層級、比例、配色、間距、觸控及布局 |
| Human-Centered UX | OPERATOR 報修、ENGINEER 不離開案件即可工作及核對、ADMIN 快速辨識異常與負責人 |
| Logic Integrity | 權限、資料新鮮度、異常分流、控制回執、結果與交付、報告替換與正式 MR 一致 |
| Context Continuity | 切換工作／設備／AI／成果及收合時保持編輯與情境；離線、重送、版本衝突有正確結果 |
| Real Interaction | 真實 API/DB、角色登入及 390×844、1024×768、1440×900，補查 360/500/768 寬度、鍵盤、語音及無水平溢位 |

5 秒內找到設備並報修、10 秒內掌握管理異常為設計目標，不是實測成績。完整操作見 [DEMO_RUNBOOK.md](../DEMO_RUNBOOK.md)。

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

真實介面、實機及完整閉環的現行結果見 [IMPLEMENTATION_STATUS.md](../IMPLEMENTATION_STATUS.md)。舊 HTML 原型驗收不能替代本版。

## 7. 全站剩餘頁面（2026-12-05 更新）
登入以品牌與表單為核心；設備明細合併設備、目前案件、警報與量測；我的報修以進度與責任人為主，歷史搜尋以表格及正式成果為主。知識庫先搜尋文件、管理功能按需展開，支援整庫篩選與分頁；帳號管理的重設密碼及永久刪除收進編輯情境，保留必要確認；模擬以情境或設備為主，命令受理與實際快照分離。AI 對話歷史與設備情境可收合，案件成果回到同一核對區。真實瀏覽器自動驗收及截圖由 CI browser-acceptance 提供；沒有取得驗收證據不得標記通過。

## 共用表單元件規格（2026-12-05）

全站表單由 `frontend/src/ui/tokens.css` 與 `frontend/src/ui/controls.css` 定義共同視覺，`styles.css` 使用 app cascade layer 管理頁面版型；頁面不得另造控制項配色、字級、圓角或焦點樣式。輸入框、textarea、select、搜尋、檔案上傳及勾選元件沿 Fluid Workspace 配色，控制項圓角 10px、手機文字 16px，支援 disabled、readonly、focus、invalid、hover；實際畫面保真度仍需核對。
