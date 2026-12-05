# SmartLine-Ops｜維修流程整合與 UI/UX 第二次改版（Luna 實作契約）

> **歷史文件，非現行 UI/UX 實作指令。** 2026-12-05 起，介面、導覽、工作累積及成果互動以 [Fluid Workspace 現行規格](UI_UX_SPEC.md) 與上層 EXECUTION_CONTRACT.md 最新增量為準。保留原文以追溯歷史決策與測試，原型結果不能作為新版驗收；未被取代的業務安全規則仍有效。

- 文件版本：V2.0｜2026-12-03（台灣時間）
- 文件性質：已定案的增量實作規格；不是需求探索、不是請 Luna 重新規劃。
- 專案根目錄：`C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`
- GitHub：`https://github.com/liujiawei-tw/smartline-ops`
- 基準：使用者已表示 `feature/field-maintenance-ux` 合併至 `main`；實作前須實際核對。
- **新分支：`feature/maintenance-workflow-refinement`**（從已包含前次改版的最新 main 建立）。
- 範圍：工作台、維修紀錄中心、維修報告確認、獨立 AI 助手的維修紀錄建立與同步；保留其他已完成能力。
- 執行者：Codex Luna；規劃與產品決策者：GPT。

## 0. 啟動指令與權責

完整讀完本文件、既有 AGENTS.md、PROJECT_HANDOFF、EXECUTION_CONTRACT、API、IMPLEMENTATION_STATUS、已存在的 docs/ui-ux 設計規格及原型後，直接執行第 14 節順序。不重新提出方案、不等待非必要確認。這次只改造現有系統，禁止另外開新專案、建立第二套維修管理系統、替換技術棧、增加微服務或因 Skill 建議重設全站。

本文件優先於既有 UI/UX 文件中關於維修紀錄、報告、草稿、聊天確認的相衝突規格；其他安全、部署、資料保護、角色及業務限制仍有效。若本文件與程式碼出現實質不可相容的安全或資料契約，停止受影響步驟，記錄證據交 GPT 決策，繼續不受影響工作。一般編譯錯誤、命名、程式整合、CSS、已定案契約下的實作細節可自行修復，不屬於產品決策。

**完成標準：真實本機後端與資料庫整合、可操作前端、必要測試、實際瀏覽器驗收。** 不以展示資料、Mock AI 回覆或原型成功替代正式系統驗收。未授權不得 push、合併 main、建立 PR 或部署正式 VPS。不得操作其他專案。

## 1. Git、安全與基準核對（P0）

1. 唯一工作根目錄如上。先 `git status --short --branch`、`git remote -v`（不輸出含機密的 URL）、`git fetch origin`、`git branch -avv`、`git log --oneline --decorate -10`。核對遠端與本機 main、舊功能分支及其實際合併內容。使用者已表示合併，不能假設遠端一定同步；GPT 在交接時的 GitHub 查詢仍顯示舊基準，故此步必做。
2. 正常情況從最新 `origin/main` 建新分支；須確認前次工作台、WorkspaceReportPage、AssistantPage、V7 維修工作台 Migration、後續帳號與其他改動均已在基準中。以 ancestry 或實際內容與提交歷史驗證；若採 squash/rebase 合併，不可單以 SHA 非祖先判定未合併。若本機 main 含使用者剛完成的合併而遠端尚未同步，可從已核對的本機 main 開新分支，前提是未遺漏遠端 main 的更新；記錄 base SHA 與原因，不代為推送。若兩者分歧且無法安全整合，停在此步請示，不能從舊分支或過期 main 代替。
3. 保護所有未提交、未追蹤及使用者自行新增的檔案。不可擅自 stash、checkout --、reset、clean、force push。工作樹可安全切換且新分支不存在時，`git switch -c feature/maintenance-workflow-refinement <已核對基準SHA>`。若同名分支存在，核對歷史與內容後安全續作；不可重建覆蓋。禁止 Git Worktree，包括子 Agent。
4. 檢查既有 Flyway 版本與 schema；新增 Migration 使用下一個未使用版本（不得假定固定 V9，實際確認）；不可修改已執行 migration。任何需改動既有資料前建立本機 DB 備份並驗證可讀；不清除 seed、帳號、維修資料、資料目錄或 volumes。測試使用隔離資料庫或本輪可識別測試資料，保留已存在資料。不得輸出 `.env`、API key、token、密碼或 raw audio。
5. 使用既有 Java/Spring Boot、PostgreSQL、Spring AI、MCP、Gemini、React/TS/Vite、Docker Compose、FUXA/Node-RED。版本沿用實際專案鎖定版本，不升級依賴。繁體中文註解用於必要的業務規則、交易、同步與安全處理。

## 2. 問題與已定案的產品架構

### 2.1 程式碼檢視所見（須以合併後實際檔案核對）

- `MaintenancePage.tsx` 仍有舊建立事件、紀錄表單、狀態下拉，未載入 `maintenance_activity`。工作台與紀錄頁呈現不同資料範圍；不是已證實 DB 寫入故障。
- `WorkspaceReportPage.tsx` 的 AI 整理位於欄位中段，可能覆蓋人工輸入，網路連線提示混同實際儲存狀態；首次草稿將工作 notes 複製到 actionTaken，又可能已有 notes。
- `WorkspaceReportService.java` 整理整個事件的活動，不以本次處理嘗試為界，輸出只有 actionTaken。`WorkspaceReportPage` 確認紀錄與事件狀態 PATCH 是分開呼叫，後者失敗可能誤報整體失敗。
- `AssistantPage.tsx` 的 DraftEditor 將長表單嵌在聊天；`sendMessage` 呼叫前 `setDraft(null)`，新訊息、切換對話、錯誤或遲到回覆可能造成 UI 草稿消失或覆蓋。
- `MaintenanceService.sessionDraft` 只讀 CHAT 草稿，workspaceDraft 只讀 WORKSPACE 草稿；同一使用者同一事件可能有兩份。`ChatService` 自然語言確認與 controller 按鈕確認有各自 MCP 流程，對狀態更新語意不同。
- `api.incidents()`/`api.records()` 固定第一頁 100 筆，工作台用全域 records 再前端過濾；活動亦可能只顯示第一頁。關聯已解除告警時工作台只剩「已解除告警」文字，應保留真實故障碼與型號。

### 2.2 最終產品分工

| 頁面 | 核心責任 | 不再負責 |
|---|---|---|
| 工作台 `/workspace` | 待處理、診斷、實際維修、活動記錄、續作 | 重複的舊表單 |
| 事件工作台 `/workspace/:incidentId` | 設備、告警、排查、時間軸、報告及結案入口 | 另一套正式紀錄寫入規則 |
| AI 助手 `/assistant` | 自然語言查詢、整理草稿、文字／語音回報、明確確認 | 聊天內長篇完整表單 |
| 共用報告頁 `/workspace/:incidentId/report` | AI 先整理或直接填寫，核對與正式提交 | 自動結案、操作設備 |
| 紀錄 `/maintenance` | 事件清單、搜尋、狀態、歷程、正式報告 | 建立事件、寫入紀錄、直接更新狀態 |
| 紀錄詳情 `/maintenance/:incidentId` | 唯讀完整事件詳情 | 任何寫入（提供續作連結即可） |

兩個建立報告入口（工作台、AI）→ 同一個事件內同一使用者的當前草稿 → 共用確認元件及同一正式提交服務 → 同一正式紀錄與事件時間軸。草稿是私人的未確認資料；正式紀錄是具權限可查閱的歷史成果；事件是故障案件，不等於某一份正式紀錄。維修可能經過多次嘗試，同一事件可有多筆正式紀錄，但同一草稿不可建立兩筆。禁止取消既有獨立 AI 聊天、監控、知識庫、帳號管理或授權模擬控制能力。

**本次 P0 僅涵蓋本文件。** 不做獨立故障代碼快速查詢、QR、照片、AI 影像診斷、完整離線系統、推播、派工/排班、多租戶、WebSocket、訊息佇列、新設計框架或其他 P1/P2。

## 3. 視覺規格與 Skill（不可自行重設計）

### 3.1 強制讀取與使用

- `[$ui-ux-pro-max](C:\Users\z0976\.codex\skills\ui-ux-pro-max\SKILL.md)`
- `[$impeccable](C:\Users\z0976\.codex\skills\impeccable\SKILL.md)`

在前端實作前讀取實際 SKILL.md 與其要求的資源，依實際指令執行必要檢查；不要捏造 CLI 指令或檢測結果。若 Skill 不可讀，記錄阻塞，仍依本文件及現有樣式執行，不能以 Skill 缺失作為重新設計的理由。Skill 僅輔助可讀性、資訊層級、RWD、無障礙、視覺一致性及檢查；與本規格衝突時以本規格為準。既有原型作為視覺語言基礎，本文件第 4、5、6 節取代三個相關頁面的布局。

### 3.2 固定視覺語言

沿用既有 design tokens/CSS variables 與元件，缺少才新增 scoped tokens。預設：深海軍藍 #142B3A、主要操作 #087F8C、背景 #F1F5F9、卡片 #FFFFFF、主要字 #172E3C、次要字 #475569、故障 #B42318、警告 #9A5100、完成 #14733C。狀態須同時有文字/圖示，不僅依顏色辨識。注意青藍底白字對比，不符一般文字 4.5:1 時使用同色系深一階（例如 #066B75），保持設計語言；不是自由換色。

- 主要文字 16px、次要文字 14px、頁標題 22–26px、卡片標題 16–18px。表單、聊天文字與狀態不可縮小成 8–11px。
- 觸控區至少 48×48 CSS px，主要按鈕高度 56px；卡片 10–12px 圓角，間距 8/12/16/24px，手機左右 padding 16px。選項整張可點、有明顯 focus、checked 及 disabled，採語意 radio/fieldset/legend 或等效 ARIA；不以圖示作唯一提示。
- 手機 360–639px 單欄，640–1023px 平板視空間使用雙欄（窄平板仍可單欄），1024px 以上沿用桌面導覽與合理雙欄。手機無主要內容水平捲動、表格改卡片。底部固定 CTA 需避開導覽、safe-area 與虛擬鍵盤；以實際 viewport 測試，不重疊。
- 頁面主 CTA 一個；其餘次要操作低視覺權重。錯誤靠近發生欄位，顯示可執行下一步。載入時保持結構、背景刷新不清空整頁；空態、錯誤、離線、未保存、版本衝突需有實際行為。
- 保留手機四個主要導覽（工作台／設備／AI 助手／紀錄）；既有帳號、管理、知識、模擬等入口及權限不移除。保留既有設定、登出與登入流程。

## 4. `/maintenance` 維修紀錄中心

### 4.1 資訊架構與畫面

移除舊版「建立維修事件」「新增維修紀錄」「狀態下拉更新」及相應本地表單 state/handlers。保留後端既有 API（供其他合法用途與相容性），不要藉機刪除資料或端點。清單為事件中心；非兩張孤立表格。

手機 wireframe（示意數值，不得直接用在正式資料）：

```text
┌─────────────────────────────────┐
│ 維修紀錄                 更新 ↻  │
│ 查閱維修歷程與正式報告           │
│ [進行中 3] [待結案 1] [已結案 68] │
│ [ 搜尋設備、INC、MR、處理內容   ] │
│ 全部 | 進行中 | 待結案 | 已結案  │
│ [設備：全部 ▾]     最近更新優先 │
│ ┌─────────────────────────────┐ │
│ │ INC-0071          ● 維修中  │ │
│ │ 進料輸送帶 A                │ │
│ │ CV-001 · 馬達過載等 3 組告警 │ │
│ │ 最新進度：已完成初步檢查      │ │
│ │ 5 筆歷程 · 0 份正式報告       │ │
│ │ 今天 10:42       查看詳情 > │ │
│ └─────────────────────────────┘ │
│ ...                              │
│ [上一頁]  第 1 / 4 頁 [下一頁]    │
│ 工作台  設備  AI 助手  紀錄       │
└─────────────────────────────────┘
```

- 頂部三個數量是全域可查閱事件的統計，不隨搜尋文字改變；點擊即套用對應狀態。狀態篩選：ALL、ACTIVE（OPEN/DIAGNOSING/IN_REPAIR）、PENDING_CLOSE（RESOLVED）、CLOSED。事件狀態文字：待處理／診斷中／維修中／待結案／已結案；報告結果的 RESOLVED 才叫「已排除」。兩者不可混用。
- 搜尋單一輸入支援事件編號、正式紀錄編號、設備名稱/代碼、實際處理文字、確認根因；大小寫不敏感、trim，字面包含匹配、參數綁定及長度限制 120 字；300ms debounce，輸入變化重設頁碼。設備 filter 為真正設備選擇（非自由 UUID），預設全部。最近更新依 max(事件建立/開始/狀態更新、活動時間、正式紀錄確認時間) 計算；舊事件缺活動時使用已存在時間欄位。排序 tie-break 固定 id DESC。
- 卡片顯示事件編號、設備名稱/代碼、型號、關聯告警摘要（最多兩個代碼＋其餘數量）、狀態、最新活動摘要、真實 activityCount/recordCount、updatedAt。最新活動顯示實際類型，不把 AI 建議當工程師操作；無歷程則「尚無工作紀錄」。正式報告筆數 0 不是異常。
- 卡片全區可點，詳情為獨立可深連結頁面。桌面可以緊湊清單，但不得回到巨型資料表；最大寬度沿用現有容器。預設 page=0, size=20，上一頁/下一頁；換 filter 重設 page，刪除/變動時 clamp 有效頁。背景更新保留搜尋、頁碼、scroll、選中 tab。
- 空態：無事件「目前尚無維修事件」；篩選無結果「找不到符合的維修事件」＋清除篩選。初載失敗顯示重試；背景失敗保留舊資料並標示最後成功更新時間。

### 4.2 詳情 `/maintenance/:incidentId`

固定上方返回「維修紀錄」，事件編號、設備、型號、事件狀態、開案時間、實際開始維修時間（無則尚未開始）、結案時間（有才顯示）、指派人員（資料存在才顯示，勿假定所有活動同一人）。使用台北時區，底層時間為 UTC。三個 tabs：

1. 維修歷程（預設）：共用工作台時間軸元件。按 occurredAt ASC,id ASC；顯示 actor、來源、時間、內容。`NOTE`、`CHECK_RESULT`、`AI_DIAGNOSIS`、`STATE_CHANGE`、`ALARM_LINK`、`RECORD_CONFIRMED` 各自文案及圖示，AI_DIAGNOSIS 標示「AI 建議」。正式紀錄確認事件可跳對應報告。分頁需能讀取所有歷程，不因只取第一頁而漏掉最新資料；可先取最新頁並按序排列、向上載入較早活動（或 API 明確提供 order=desc）。若未擴充排序，按現有升序 API 抓全部頁再顯示，對大量歷程限制單輪請求並提供載入更多；不得用首 100 筆假裝完整。
2. 正式報告：用 incidentId 精確查詢所有正式紀錄，confirmedAt DESC,id DESC；每份顯示 MR 編號、操作者、處理結果、原因狀態/原因（已確認才呈現）、處理內容、備註（有才呈現）、時間、關聯告警（能取得才顯示）。內容收合，點開完整報告。無報告顯示「尚未建立正式維修報告」，不是顯示空白草稿。
3. 相關告警：從事件關聯的歷史 occurrence 查詢，不僅 active alarms。顯示 code、modelCode、title、severity、發生/解除時間、目前作用中與否；即使解除仍保留原代碼。沒有關聯警報則空態，不憑模型猜測。

ENGINEER/ADMIN 且未結案：顯示「返回工作台繼續維修」；若待結案顯示「返回工作台確認恢復」。VIEWER 或 CLOSED：完全唯讀；不顯示或啟用修改、正式提交與繼續維修按鈕。紀錄頁不呈現其他使用者私人草稿或裝置未同步內容。

### 4.3 舊 AI 引用深連結相容

- `/maintenance?incident=<uuid 或 INC 編號>`：後端精確解析後 replace 至 `/maintenance/:incidentId`。
- `/maintenance?record=<MR 編號或 uuid>`：後端精確查報告及 incidentId，replace 至 `/maintenance/:incidentId?tab=reports&record=<recordId>`，展開定位對應報告（即使原本不在首 100 筆）。優先 record，無效顯示明確 404/錯誤，不跳錯事件。
- SourceChip 新連結改用已知真實 UUID（可得時），既有聊天引用仍可用。不得用設備名稱推測 UUID；不暴露未授權資料。回清單保留 filter/page（URL query 或既有路由 state）。

## 5. 工作台報告：先整理、再快速核對（同一個共用表單）

### 5.1 頁面進入與兩步驟

報告入口保持 `/workspace/:incidentId/report`。點「確認維修結果」時，先確認權限、事件及可寫狀態；若為 DIAGNOSING/OPEN，顯示一個具體提示「先開始維修」並導回/提供明確開始動作，不假定已進行。聊天直接補記已做的維修可依第 6、8 節經明確確認後走同一提交服務。已結案不建立草稿；VIEWER 不呼叫草稿寫 API。待結案若要新增後續嘗試，必須先明確回到維修中；不可直接覆寫前份成功報告。

首次無有效草稿：STEP 01「整理報告」。只讀案件、真實本次活動/排查筆數與可展開紀錄，主按鈕「AI 整理維修報告」，次按鈕「直接手動填寫」。此步沒有原因/結果選單。選主按鈕才呼叫一次 Gemini；不因 mount 自動耗 token。選手動直接進 STEP 02，不依賴 Gemini。空活動時標示「還沒有可整理的工作紀錄，可以直接填寫」，AI 按鈕 disabled，不能卡住手動。失敗或逾時顯示「AI 整理未完成，可重試或直接填寫」。已有有效草稿/已開始編輯（包含 CHAT）直接 STEP 02，避免再次產生；空白僅有系統預設值的舊草稿視為 STEP 01，保留原 id，勿重建。

```text
STEP 01 / 02
┌──────────────────────────────┐
│ ← 維修報告         已同步     │
│ ① 整理報告 ───── ② 確認內容   │
│ INC-0071 · CV-001             │
│ 進料輸送帶 A                  │
│ ┌ 整理本次維修紀錄 ─────────┐ │
│ │ AI 可整理已同步的現場內容  │ │
│ │ 3 筆排查結果   2 筆工作紀錄 │ │
│ │ [ AI 整理維修報告 ]        │ │
│ │ [ 直接手動填寫 ]           │ │
│ └───────────────────────────┘ │
│ 本次工作紀錄 ▾                 │
└──────────────────────────────┘
```

### 5.2 STEP 02 欄位固定順序與文案

使用 `ReportConfirmForm` 共用 React 元件（可抽 `useReportDraft` hook），不可複製出聊天版及工作台版兩份表單。工作台入口和 AI 入口路由同頁；AI 入口不重做 STEP 01。表單頂部顯示事件、設備/型號、開始時間及真實同步狀態；可展開本次來源，不占主要內容。依以下順序：

A. **實際維修內容（必填）**：textarea 預填 AI 整理結果或使用者自然語言／手動內容；來源標示「AI 已整理，請核對」/「由你的回報帶入」/「手動填寫」。支援現有 VoiceInput，語音轉文字後可編輯，不能自動確認或送出。至少 2 個非空白字元；本次新輸入上限 4000（既有超長資料不可截斷覆蓋，顯示完整與提示修正；不得為了 UI 上限刪除歷史內容）。AI 重整為次要文字按鈕，不在主動線中。

B. **本次處理結果（必填）**：四張大型單選卡片（手機直排或有足夠寬度時 2×2，保持文案完整），不使用 select。選項及解釋：
- 已排除 `RESOLVED`：本次處理已排除問題，接續設備恢復確認，並非已結案。
- 部分完成 `PARTIAL`：已完成部分處理，仍需繼續排查。
- 未排除 `FAILED`：本次處理未能解決問題。
- 待確認 `UNKNOWN`：尚未完成確認或測試。

C. **是否已確認故障原因？（必填）**：兩個 52–56px 按鈕，已確認 `CONFIRMED`／尚未確認 `UNCONFIRMED`。已確認才展開原因 textarea（語音可用），必填；尚未確認不需猜原因。切換至尚未確認時正式提交 payload 清除 confirmedCause（UI 可保留暫時候選文字供切回，但不得寫成已確認）。若資料庫過去已確認原因，自動帶入但明確標示「先前確認原因，請核對本次是否適用」，不可當作本次已選擇。原因與結果分離：已排除也可能未知根因，反之亦然。

D. **補充紀錄（選填）**：預設收合；若已有人工內容顯示「已有內容」及展開入口；支援文字/語音。既有停機分鐘、startedAt/finishedAt、feedback 等有值時在「其他資訊（選填）」收合顯示並保留，不強迫新增填寫，不將維修時間差當停機時間；不因隱藏欄位刪資料。

E. **固定底部主按鈕「確認並儲存維修紀錄」**（56px）；旁顯示剩餘必填數或具體缺項。未完整不提交，焦點/錯誤可定位缺項；不使用多層 browser confirm 對話框。一次清楚點按即代表使用者確認所見完整內容，不再加無必要確認。顯示「儲存後的下一步」：已排除→待結案與恢復驗證；其他→保存本次嘗試、維修繼續。提交中 disable 重複操作，成功顯示 MR 編號及後續按鈕。

```text
STEP 02 / 02
┌──────────────────────────────┐
│ ← 維修報告確認      草稿已保存 │
│ ✓ 整理報告 ───── ② 確認內容   │
│ INC-0071 · CV-001 · 維修中    │
│ 實際維修內容       AI 已整理  │
│ [ 已完成初步檢查與處理…      ] │
│ [🎙 語音補充]    重新整理     │
│ 本次處理結果                 │
│ ( ) 已排除   → 恢復確認      │
│ ( ) 部分完成 → 繼續處理      │
│ ( ) 未排除   → 繼續處理      │
│ ( ) 待確認   → 等待測試      │
│ 是否已確認故障原因？          │
│ [ 已確認 ] [ 尚未確認 ]       │
│ [補充紀錄（選填） ▾]           │
│ 儲存後：依選項顯示下一步       │
│ [ 確認並儲存維修紀錄 ]        │
└──────────────────────────────┘
```

**新草稿不預選原因與結果作為人員確認。** 後端舊安全預設 UNCONFIRMED/UNKNOWN 是值，不是人員已選的證明。使用第 7 節的明確確認旗標；若使用者已在聊天明確講出選項，可預填並標明「由你的回報帶入」，直接核對，不要求同一資訊再次選擇。完整確認頁或聊天預覽明示所有必要值，再由使用者一次確認；不存在使用者事實回報的值仍需人員明確選擇。無需另外設多步 wizard 讓工程師反覆下一步。

### 5.3 AI 整理範圍與保護

`WorkspaceReportService` 僅整理同 incident 中已保存的本次實際活動與人員明確回報。首次使用全事件的相關活動；已有正式紀錄時，優先使用最近一筆 `RECORD_CONFIRMED` 活動之後新增的 NOTE/CHECK_RESULT（依 occurredAt,id 排序；舊紀錄無活動對應時以 confirmedAt 為界）。不得把 AI_DIAGNOSIS、STATE_CHANGE 或 ALARM_LINK 當實際處理；可作背景，不可寫成完成事實。CHECK_RESULT 未檢查不視為完成檢查；只有工程師已回報的結果可整理。使用者回報某個假設、不確定或語音歧義時保持不確定，不能補成確認根因。舊已確認報告不得重複複製到本次；來源不足允許手動補充。已同步與未同步資料須分清，待同步活動未進入 AI 輸入時顯示「有未同步紀錄，先同步後整理」；不可悄悄忽略，使用者仍可手動填寫。

AI 結果只產生候選 `actionTaken`，如可辨識人員明確回報的原因，僅作候選 `suggestedCause`（若沒有就 null），不改 causeStatus/result/確認旗標、不代替人工確認、不修改設備、事件狀態或正式紀錄。首次空白 action 可採用候選直接進 STEP 02；既有內容（含語音）任何重新整理都顯示「目前內容／AI 建議」預覽，明確「保留原稿／採用建議」，採用只修改 actionTaken（如使用者另點採用原因文字才改原因文本）。保留所有其他欄位及原草稿版號，生成期間若資料變更，禁止無聲覆蓋、提供重新取得候選。錯誤可退回手動；不反覆呼叫模型。

## 6. AI 助手：自然語言建立紀錄的順暢流程

### 6.1 操作原則

保留自由對話、文字／語音輸入、RAG/MCP 查詢、既有設備/事件脈絡、已授權的自然語言報修、事件更新與模擬控制。查詢不是寫入。將聊天中的 `DraftEditor` 長表單替換為簡潔的 `ChatMaintenanceDraftCard`；共用報告頁才承擔詳細編輯。沒有草稿時不顯示空白表單。

聊天可接受自然說法，不需固定句型。例如「幫我記一下，CV-001 剛才已完成檢查與異常處理，目前還在測試，原因未確認」。模型提取使用者已說出的事實、系統查真實設備及事件，回覆簡短並展示草稿。已知資訊不重問、不要求輸入內部 UUID。AI 不應要求「請先到維修紀錄頁建立事件再回來」。維修紀錄中心已是唯讀。

### 6.2 固定情境處理（由伺服器驗證）

| 情況 | 系統行為 | 使用者下一步 |
|---|---|---|
| 已由工作台進入指定事件 | 鎖定事件、設備及已關聯告警；取得同一當前草稿 | 描述處理內容即可 |
| 獨立聊天已有有效事件脈絡 | 使用該事件；明確提到不同設備或事件時提示切換 | 不需重選已知資訊 |
| 只知道設備且恰有一筆未結案事件 | 以伺服器查證後帶入該事件並明示事件編號；不自動綁到明顯相異的告警事件 | 核對草稿 |
| 同設備有多筆未結案事件 | 以事件卡片列出編號、狀態、時間、關聯告警與簡短進度；不猜最新一筆 | 選擇一筆或明確建立新事件 |
| 沒有未結案事件 | 先保存未綁定草稿；提供「建立新維修事件」明確操作 | 一次確認建立並帶入，不需跳頁 |
| 只有設備名稱或有多台同名 | 比對真實設備清單；唯一匹配可帶入，有歧義則顯示選項 | 選擇設備 |
| 使用者指定已結案事件 | 可以查閱；不能寫入該事件或自動重開 | 若是復發，明確建立新事件 |
| 缺少實際維修內容 | 保留已提供欄位，不生成虛構內容 | 回覆實際做了什麼或進入詳細編輯 |
| 缺少結果／原因確認 | 一次只詢問最有價值的缺項，卡片同步顯示所有待補項 | 文字、語音或直接點大型選項 |
| 明確只要保存草稿 | 保存但不產生正式紀錄 | 可繼續對話或稍後確認 |
| 單純查歷史、問怎麼報修、假設情境 | 只回答，不新建、不修改草稿或事件 | 無 |
| VIEWER | 只能查詢、唯讀；寫入請求回覆需要工程師權限 | 無寫入操作 |

候選事件查詢要完整，不只首 100 筆；使用狀態條件及設備參數。新建事件時應預覽設備與告警範圍；沒有作用中告警允許明確建事件，不能隨意關聯其他設備或已解除 occurrence。只有已關聯事件的歷史告警可保留在報告。建立成功立即綁定草稿及對話 session；使用穩定請求 idempotency key 避免重送建立多個事件。若事件建立成功而草稿綁定失敗，回傳事件編號與綁定未完成，重試只綁定，不再建新事件。

### 6.3 聊天 UI：小卡片、快速確認、詳細編輯可選

`ChatMaintenanceDraftCard` 顯示於聊天區下方／最新訊息附近（仍可捲動），並在 composer 上方保留簡潔「有一份維修草稿 · 查看」入口，避免多輪對話找不到。不能在每則歷史訊息重複嵌入可寫卡片。切換對話才切換對應草稿；發送訊息或查詢、生成中、失敗不得先清空目前草稿。聊天回覆未帶 draft 時需區分「本輪無草稿變更」與「伺服器確定已確認／取消／失效」；前者保留，後者依狀態更新。用 request/session/draft version guard 排除舊回覆，避免舊 session 更新目前 UI。會話切換須重新載入該 session 的真實草稿與未完成操作；非綁定草稿按 session 隔離，不能錯接到其他事件。已綁定事件跨同使用者不同 session 可共用。

手機原型 wireframe（非固定資料）：

```text
┌──────────────────────────────┐
│ AI 維修助手                  │
│ CV-001 · INC-0071  維修中    │
│ 你：剛完成初步處理，目前測試 │
│     中，原因尚未確認。       │
│ AI：已整理這次維修內容。     │
│ ┌ 維修紀錄草稿 ────────────┐ │
│ │ 未正式提交 · 已保存      │ │
│ │ 進料輸送帶 A · INC-0071  │ │
│ │ 實際處理                 │ │
│ │ 已完成初步處理，目前測試 │ │
│ │ 中。                     │ │
│ │ 處理結果：待確認          │ │
│ │ 故障原因：尚未確認        │ │
│ │ [ 查看完整內容／編輯 ]    │ │
│ │ [ 確認並儲存維修紀錄 ]    │ │
│ └──────────────────────────┘ │
│ [語音] 描述問題或補充紀錄 [送]│
└──────────────────────────────┘
```

- **草稿完整時**：卡片直接呈現設備、事件、完整實際處理（長內容可展開，但正式確認前需展開完整核對）、結果、原因狀態及原因文字；有 notes/停機/時間/feedback 等將於正式提交的非空內容也須可查看。主按鈕「確認並儲存維修紀錄」，次按鈕「查看完整內容／編輯」。點按確認與聊天自然語言確認使用同一服務；不可要求再按「儲存草稿」後「確認」。使用者說「確認建立」可直接完成對該版本的確認，不強制跳報告頁。
- **草稿缺欄時**：卡片顯示待補項與下一個最重要的問題。主 CTA 依優先序為「選擇設備」→「選擇／建立維修事件」→「補充實際維修內容」→「選擇處理結果」→「確認故障原因」。若是已確認根因但缺原因文字，追加文字輸入。已知欄位不反覆問。結果與原因採第 5.2 節相同選項元件；可直接回答或點選，不強制逐項聊天。詳細編輯入口可在已綁定後隨時使用。未綁定草稿可用簡潔卡片內操作完成綁定，不另建完整頁面。
- **草稿已確認**：以正式成功卡取代待確認卡，顯示 MR 編號、INC 編號、事件最新狀態與實際下一步；「查看維修紀錄」連至確切報告，「返回工作台」連至事件；已結案不提供續作。若需新嘗試，必須使用者明確要求另記一次或從工作台啟動新嘗試。重複確認顯示原 MR，不新建。
- **部分失敗**：若正式紀錄已建立但回饋／狀態尚未完成，成功卡顯示「紀錄已建立」與「尚待完成的操作」，提供重試，不回到空白草稿、不再建 MR。
- **切換或返回**：`查看完整內容／編輯` 導向 `/workspace/:incidentId/report?from=assistant&session=<uuid>`，由後端驗證 session owner 與事件一致（不可盲信 query）。返回應回原 session，而非開新對話；可使用受限 query 及內部 router state，不允許任意外部 return URL。從報告提交成功回聊天時重新讀取正式結果及草稿狀態；不再展示已提交可編輯草稿。
- 卡片草稿不因查詢而擋住聊天，不強制 modal 遮蓋。使用者語音轉文字後可先修改，AI 只能整理已送出的內容。使用現有 `VoiceInput` 抽共用可行，但不得降低格式相容、60 秒上限與既有安全限制。

### 6.4 自然語言確認與狀態保護

**保留自然語言提交能力，但改成有明確、可核對的確認邊界。**

1. 本輪明確要求建立正式紀錄且資料完整，但先前沒有核對過完整草稿：只準備草稿並顯示確認卡，不在同一輪直接完成正式寫入。回覆：「已整理好，確認內容後即可儲存。」這一個額外確認是必要的資料品質與權限保護，不得再加第二個重複確認。
2. 使用者已看到完整、確切版本的草稿卡，下一輪明確說「確認建立」「儲存這份紀錄」，或承接該待確認操作的「好」「沒問題」，可立即透過共同提交服務確認該版本。禁止模型從歷史對話、文件、使用者查詢、假設、否定或一般「好」推導授權。`evidenceQuote` 等現有本輪授權與 write-grant 驗證必須保留。
3. 確認目標由伺服器保存的 preview context（sessionId、draftId、version、incidentId、owner、最近可確認 preview messageId）決定。可用現有 chat_messages.structured_result 及明確伺服器寫入的 metadata，無需新增大型工作流系統。模型不得指定或偽造 preview ID/UUID/版本。只認目前同 session 尚未被後續修改、切換對象或其他確認操作取代的 preview。若先前報告版本不同、版本衝突、缺欄或語意歧義，顯示最新草稿再確認；不能自動提交最新未核對內容。
4. 明確「確認這份，結果改成已排除」這種同輪變更，先保存變更並顯示新版本，不能同輪無聲確認。完整核對後一次確認。按鈕直接確認時以已呈現的確切版本和已驗證欄位為準；若本機編輯尚未同步，先保存再以返回版號提交，不能確認不同版本。
5. AI 不以預設 UNKNOWN/UNCONFIRMED 冒充人員確認。使用者已明確說「還沒測試」「原因還不知道」可以預填 UNKNOWN/UNCONFIRMED 並標示來源；未提到結果或原因時保留待確認旗標 false，詢問或卡片選擇。LLM 只提取候選欄位和原話，由後端驗證本輪/同案件人員回報，不採用助手歷史推測為事實。
6. 若使用者明確回報維修結果，聊天可保存草稿，不自動正式建立；若要把一般現場觀察加入工作時間軸，保留原有合法能力，明確區分「工作紀錄」與「正式維修紀錄」，不將每則聊天寫入時間軸。此次不新增一套聊天活動事件，只保留原有診斷活動及正式紀錄確認活動；使用者回報進入草稿，工作台即可接續。
7. 事件狀態操作與紀錄確認分開呈現。正式報告結果為 RESOLVED 時可依第 8 節進入待結案，但不能直接結案或清除告警；使用者同時要求結案時，先完成報告並顯示待結案與恢復條件，必要時提供明確獨立結案確認。保留既有自然語言狀態更新／模擬告警解除與恢復運轉的權限、預覽、授權和安全條件，不因本次改版而放寬。不自動解除警報，不直接操作真實設備。

### 6.5 自然對話範例（測試腳本，不是固定句型）

**A. 已綁定事件**

- 使用者：剛完成初步處理，目前還沒測試，原因也還不確定，幫我記錄。
- AI：已整理 INC-0071 的維修草稿。處理結果「待確認」、原因「尚未確認」。[完整草稿卡]
- 使用者：確認儲存。
- AI：已建立正式維修紀錄 MR-…，案件仍在維修中。[查看紀錄] [返回工作台]

**B. 獨立聊天、設備未知**

- 使用者：幫我記錄剛才完成初步檢查，還沒排除問題。
- AI：已保存你提供的處理內容。請問是哪台設備？[真實設備選項]
- 使用者：CV-001。
- AI：已帶入設備，若只有一筆相符未結案事件即顯示，若多筆則顯示候選卡。尚需核對原因狀態。
- 使用者：原因還不知道。
- AI：草稿已補齊。[完整草稿卡] → 明確確認才提交。

**C. AI 先整理，工作台接續**：在 AI 建草稿 → 點查看完整內容 → 同一 draftId、相同內容 → 補充並確認 → 回聊天不再顯示可寫草稿 → 紀錄中心出現同一 MR。

**D. 工作台先填寫，AI 接續**：工作台自動儲存 → 在該事件 AI 對話說「把處理結果改為部分完成」→ 修改同一草稿並保留其他欄位 → 回工作台取得最新版 → 核對後提交。

**E. 查詢及歧義**：「怎麼建立紀錄」「如果設備正常了呢」「不要儲存」「查 MR-…」均不提交；只有明確指向已呈現草稿的確認才可寫入。使用者未指定設備且無脈絡時不得猜 CV-001。

## 7. 草稿共用、版本控制與既有資料保護

### 7.1 草稿身份與生命週期

保留 `maintenance_drafts`、origin、原有 CHAT／WORKSPACE 歷史、MCP confirmation token、version、state、record_id 及既有欄位。**單一 canonical 待確認草稿的業務鍵為 (user_id, incident_id)**，同一使用者跨裝置/入口/會話取得同一份；不同使用者草稿隔離，正式歷程可共同查閱。未綁定事件的 CHAT 草稿按 (user_id, session_id) 隔離。origin 只代表初始建立來源，不用於篩掉另一入口草稿。已 CONFIRMED/CANCELLED/EXPIRED 不再用作當前草稿；已確認的正式紀錄不得重編。已綁定 canonical 草稿沿用工作台長期保存行為，未綁定聊天草稿保留既有到期規則，明示有效期；不復活已過期資料。

新增最小 Migration（依實際 schema 命名）：`is_current` boolean、`result_acknowledged` boolean、`cause_acknowledged` boolean（NOT NULL DEFAULT false，僅作當前草稿／人員明確選擇證據）。既有已確認歷史不需補填旗標或修改 payload。新 canonical bound draft 置 `is_current=true`；unbound draft 可維持 false，由 session 查詢；建立綁定時在同一交易確認唯一。建立 partial unique index `(user_id, incident_id) WHERE state='PENDING' AND is_current AND incident_id IS NOT NULL`。保留原 origin 值與原有必要索引；舊 `uq_workspace_draft_owner_incident_pending` 如與合法 reconciliation 衝突，僅在新唯一規則及測試通過後透過 Migration 移除，禁止直接改 V7。建立/綁定需 transaction + per-incident row lock 或已有等效鎖，遇 unique 競態回查既有 canonical 草稿，不回傳兩份。

### 7.2 舊草稿衝突遷移規則（不得靜默丟失）

1. 遷移前以只讀 SQL 統計 PENDING、origin、owner、incident、record_id、expires_at；不印出 payload 私密內容。已有 record_id 的 pending 表示正式紀錄已寫入但確認可能未完成，**優先恢復這筆**，不得合併、改寫或建立新的正式紀錄。
2. 每組有效、未綁定 record_id 的 bound PENDING：以 updated_at DESC,id DESC 選一筆 `is_current=true`；其他保留原始 payload、版本、origin、state，標記為非 current，視為待人工比較的 legacy 候選。若組內有一筆 record_id 已存在，選該筆為 current；若有多筆，各自對應歷史紀錄，不合併或取消，先回報待恢復；不得新增第三筆。過期 CHAT 不作 current，按既有失效處理。閉案的 legacy pending 不可提交、僅保留可查狀態及原內容。
3. `GET` canonical 草稿回傳 legacy 候選的存在及安全摘要（僅 owner）。若有內容差異，不可自動覆蓋、拼接重複文字或 silently mark cancelled。提供「有先前未完成的草稿」區塊，顯示各欄位差異，讓使用者選擇目前版本/另一版本的有差異欄位；不衝突的非空欄位可作候選預填但需要顯示並明確採用。採用時以 canonical version 保存，原 legacy 仍保留稽核；只有使用者明確確認捨棄該 legacy 候選時才可標 CANCELLED（不得刪除）。未解決 legacy conflict 時禁止正式提交，避免兩份草稿各自提交。對既有 record_id 的 partial-confirmation 不提供合併，先恢復，再明確開始新嘗試。
4. 新 unbound 聊天草稿選事件時，若該 user+incident 已有 current draft，先展示兩份差異；若 unbound 無新增欄位且相同則直接接續 canonical。若有新內容，預覽合併候選，核對後更新 canonical，保留 unbound 草稿原內容至使用者確認處理。不得複製出第二份可提交 bound draft。
5. 舊 pending 的 result/cause 旗標預設 false（除非現有可信伺服器 metadata 可證明精確版本曾被人員確認；此版不回填猜測）；呈現原有值為「待核對」。使用者核對選項一次即可。不得因 migration 把歷史 UNCONFIRMED 或 UNKNOWN 改成 CONFIRMED/RESOLVED。禁止強制改寫現有正式報告。

### 7.3 資料契約：伺服器真實狀態優先

擴充既有 MaintenanceDraft DTO（不可破壞舊必要欄位）：`id, version, state, origin, payload, missingFields, expiresAt, updatedAt, isCurrent, resultAcknowledged, causeAcknowledged, recordId, legacyConflictCount`；`state` 補齊實際 CANCELLED 值。對 user 無權的草稿一律拒絕，不靠前端。`missingFields` 由 server 根據必填、欄位有效性、旗標與事件關聯計算；前端一致顯示，不只靠後端預設值。DraftPayload 沿用設備、incidentId、alarmOccurrenceIds、causeStatus、confirmedCause、actionTaken、result、notes、時間、停機、feedback。旗標是 server metadata，而非 LLM 可任意寫入的 payload 欄位。PATCH 時以 `version, payload, acknowledgements`（可選）傳入，只修改提供欄位；acknowledgements 明確傳送 UI 選擇或已核對行為。server 驗證欄位、權限及版本；欄位值變更時若無人員確認證據即清掉相應旗標。原因狀態 CONFIRMED 但原因空白允許暫存未完成草稿（現行 validateCause 可能直接拒絕，需區分草稿與正式校驗）；正式提交必須完整。原因選尚未確認時正式 payload 清掉 confirmedCause。不得讓 UI 未完成輸入因 400 不斷重試而遺失。既有 MCP tool schema 與 write-grant 範圍僅必要擴充，不接受模型直接設定 ack flags。

### 7.4 實際保存、斷線與版本衝突

共用 `useReportDraft`（或等效小型 hook/service），`draftId + userId + incidentId/sessionId` 是本機隔離鍵。沿用既有 IndexedDB `smartline-ops-workspace`，升級 schema（保留 `pending-events`），加 `pending-drafts` store；只保留同一鍵最新未同步 payload、baseVersion、ack、更新時間及 submission recovery metadata，不保存 API key、CSRF、原始音訊或其他使用者資料。更新後先本機保存（可 debounce 200ms，但離開前需 flush），伺服器 debounce 800ms；一次在途 PATCH，後續變更排隊覆蓋待送快照。使用 `await` IndexedDB transaction complete 才顯示本機保存。若只剩 memory fallback，明示「僅暫存在本頁，重新整理可能遺失」，不能宣稱已持久化。沿用容量限制（每 user 100 筆事件、2MiB，草稿 store 另設每 user 20 份／2MiB）；空間不足不刪舊資料，提示使用者保持頁面並同步或手動複製文字。

同步狀態文案精確區分：
- 未儲存：有變更尚未成功存到 server。
- 本機暫存／待同步：已確認本機持久化但未到 server。
- 正在儲存：PATCH 正在執行。
- 已儲存：收到 server 最新版本，且目前畫面與已保存快照相同；顯示最後成功時間。
- 同步失敗：保留內容並可重試。
- 版本衝突：停止自動寫入，呈現本機與 server 的欄位差異（包含結果、原因、處理、備註、其他已填欄位），使用者明確選擇保留本機或伺服器；不得自動 last-write-wins。若 server 已正式提交，直接查該 record 並保留本機未同步文字為可複製內容，不允許覆寫或重送同一筆；另次嘗試須明確建立。

網路 `navigator.onLine` 只是提示，不代表 API 成功。恢復網路/頁面 focus/同 user 重新登入後讀 server 及本機 outbox，比較版本後同步；沒有衝突才重送。登出／切換帳號清掉記憶體 UI 與請求，按 userId 隔離本機；不要自動清除尚未同步的原使用者資料，重新登入相同帳號才能恢復。其他使用者不可看見/重送；不得在共用裝置宣稱 browser storage 是加密安全儲存。頁面離開/刷新保護未同步內容，內部路由先 flush；無法可靠持久化時使用必要離開提醒。禁止用 `beforeunload` 發正式紀錄。提交前先等待最新草稿保存及 pending 同案活動同步；有未同步活動時提示處理並禁止將其誤認成已寫入。只在真實在線且 draft version/資料完整時正式提交。

## 8. 共用正式提交服務：一致狀態、冪等與恢復

### 8.1 統一程式路徑

抽出最小共用 Java service（建議 `MaintenanceConfirmationService`），由既有 `MaintenanceController.confirmDraft` 與 `ChatService` 自然語言確認呼叫；不得兩邊各複製 token/MCP/回饋/狀態邏輯。沿用 Spring AI MCP 私有 client、scope、一次性 confirmation token、既有 `prepareDraftConfirmation`、`create_maintenance_record`、`create_diagnosis_feedback`、`confirmedDraftRecord` 及 idempotent key `draft:<id>`。正式紀錄只能由已授權人員確認；LLM 不能直接獲得 token 或呼叫寫工具繞過服務。保留其他既有合法 API 安全規則與非本次用途。禁止把狀態更新當成一律成功的前端 optimistic state。

### 8.2 明確狀態契約

| 確認前事件狀態 | 使用者行為 | 正式報告完成後 |
|---|---|---|
| OPEN / DIAGNOSING | 尚未開始維修 | 不提交，提示先開始；聊天若明確回報已實際完成檢查／處理，顯示「確認本次維修並儲存」將合法開始與提交併入一次核對，逐步走既有 domain transitions |
| IN_REPAIR | result=RESOLVED | 正式紀錄建立，事件進 RESOLVED（UI 待結案） |
| IN_REPAIR | result=PARTIAL/FAILED/UNKNOWN | 正式紀錄建立，維持 IN_REPAIR |
| RESOLVED | 要補記另一次嘗試 | 先明確返回 IN_REPAIR，再建本次草稿；不自動改前一筆紀錄 |
| CLOSED | 任意新增/修改 | 拒絕；復發另開事件 |

既有開始時間取真實事件/伺服器時間，不虛構早於實際回報的時間。若聊天補記歷史處理而事件剛建立，明示「本次為補記」，不把現在時間說成實際維修開始時間；人員已提供實際起訖時間可沿用既有欄位。事件狀態、實際設備運轉狀態、告警狀態與每份報告 result 是不同概念。RESOLVED 不是已結案。恢復運轉與結案沿用既有實際監控、告警、freshness、權限與驗證；核對必要條件必須由後端現有規則或本次最小補強提供，不僅禁用前端按鈕。若正式紀錄已 RESOLVED 而設備仍有告警，事件可待結案但不能關閉。恢復/模擬操作需獨立明確授權。

### 8.3 部分成功與重試（P0 必須實測）

MCP 維修 record、feedback 及事件狀態可能為多個既有步驟，**不得假裝所有外部呼叫可在一個 DB transaction rollback**。採用可恢復順序，不增加訊息佇列。draft.record_id 是正式紀錄存在的權威證據；正式紀錄一旦建立，原提交內容 immutable。按 draftId 鎖定/序列化，並保留既有 idempotency key；confirm request 重送或回應遺失時先查真實 record_id、state 和最新事件，不再次 PATCH 已完成草稿，不建立新草稿。保留同一提交目標狀態/record version（可加最小 `confirmation_progress` JSONB 欄位，存 draftId 對應的確認版本、目標狀態、回饋完成、狀態完成；不得保存 plaintext token）。若不需要新欄位且現有欄位足以無歧義恢復，可沿用已持久化欄位，但**必須能在 server restart 後恢復**，不得僅記前端 memory。

固定順序：驗證 owner/role/version/flags/incident → 必要且明確授權的開始維修 → 建立或查回相同 record → 完成或查回既有 feedback → 更新或核對事件狀態 → 回傳結果。對部分已完成步驟，重試只處理尚未完成的步驟；若最新事件已在預期狀態則視為完成。若期間有較新正式紀錄或新狀態變更，禁止把舊報告的 RESOLVED 強寫回去；回傳「紀錄已建立，事件已有更新，請回工作台核對」。不要自動關閉事件、覆蓋他人的新進度、或因 feedback 失敗誤報 record 未建立。`prepareDraftConfirmation` 對有 record_id 的 pending 必須只允許恢復相同內容，不能發 token 寫另一筆；正式建立後拒絕 PATCH/取消（保留恢復路徑）。

前端保存中若 API timeout/斷線，不自動新建報告；重新連線先 GET confirmation status，若未完成再送相同 draftId/version。成功卡顯示 `recordNo`、`recordId`、`incidentId`、實際最新事件狀態及狀態警示。重送同 draft/同 version（已確認）回同 record，不因草稿 state 改變而誤回 404；權限仍必須驗證。重複聊天「確認」如沒有新草稿，查該 session 最近一次明確確認的 record metadata，回原 MR 而非重做。資料與狀態事件 `RECORD_CONFIRMED` 只新增一次，已有紀錄的直接建立 API 仍須維持原 idempotency。

## 9. API、資料查詢與路由契約

下列是本次對外行為的定案。既有端點可直接擴充可選 query/response 欄位，避免破壞既有 client；列出的新端點固定使用此路徑。沿用現有 `request()`、JSON/PageResponse、CSRF、錯誤格式、認證/權限。所有 UUID 由 server/DB 驗證。查詢禁止 N+1（摘要使用 set-based SQL、聚合 CTE 或 batch，不對每一張事件卡打活動／報告 API）。時間與字串排序穩定、大小寫安全、SQL 參數綁定；不擴充新的全文檢索服務。

| Method / 路徑 | 變更／契約 |
|---|---|
| GET `/api/incidents` | 保持舊 query；新增 `page,size,equipmentCode,statusGroup,q,sort=updatedDesc` 可選參數，舊 caller 預設行為不破壞；`includeSummary=true` 時提供第 9.1 節必要摘要。新的工作台與紀錄頁都使用此摘要。 |
| GET `/api/incidents/summary-counts` | `{active,pendingClose,closed}` 全域可讀事件數量，真實 DB count；不可用本頁資料計算。 |
| GET `/api/incidents/{id}` | 現有詳細 DTO；保留角色可讀規則。必要時增加 equipmentName/modelCode、assignedUserName、updatedAt；不暴露帳密。 |
| GET `/api/incidents/{id}/activities` | 既有 page/size；新增 `order=desc` 以取最新頁，預設舊 ASC 保持相容；UI 載入更多時去重並按時間順序呈現。 |
| GET `/api/incidents/{id}/alarms` | 新：真實事件關聯 occurrence，包含已解除歷史資料；使用既有 DTO 欄位，狀態不偽造。 |
| GET `/api/maintenance/records` | 沿用 `page,size,equipmentCode,incidentId,result,causeStatus`，必要時補 `q`；工作台及紀錄詳情必須傳 incidentId，不再全域過濾。 |
| GET `/api/maintenance/records/{id}` | 沿用，DTO 補 UI 所需既有欄位（confirmedBy、notes、alarmOccurrenceIds、startedAt/finishedAt 等能取則取）。 |
| GET `/api/maintenance/resolve?record=<MR/uuid>` 或 `?incident=<INC/uuid>` | 新：精確查得 `{incidentId,recordId?}`，大小寫不敏感的編號；不存在 404；只允許二擇一。 |
| GET/POST `/api/incidents/{id}/workspace-draft` | 保留原路徑，改取/建立同 user+incident canonical，不限 origin。GET 無草稿回 204；POST 冪等，既有草稿直接回傳。POST 不自動建空正式紀錄。 |
| GET `/api/chat/sessions/{id}/draft` | 改依已綁定事件取得 canonical，否則依 session 取得 unbound；帶入真正草稿狀態及版本。 |
| GET `/api/maintenance/drafts/{id}` | 新：owner 查單筆草稿及 recordId/status；供頁面重開、衝突及部分提交恢復使用。 |
| PATCH `/api/maintenance/drafts/{id}` | 既有 version/payload，增加 acknowledgements，明確版本與所有權，409 衝突。 |
| POST `/api/maintenance/drafts/{id}/bind-incident` | 新：`{version,incidentId}`，校驗設備、未結案、owner；若已有 canonical 且有差異，409 + owner 可見差異資訊，不能直接覆蓋。成功返回 canonical draft。 |
| GET `/api/maintenance/drafts/{id}/alternates` | 新：僅 owner、canonical 可查，提供 legacy/unbound 待比較版本與安全 DTO。 |
| POST `/api/maintenance/drafts/{id}/reconcile` | 新：`{version,alternateDraftId,alternateVersion,payload,acknowledgements}`，使用者明確選擇後採用至 current，交易內檢查雙版本、相同 owner/設備/事件或合法 unbound，處理後將 alternate 標記 CANCELLED 保留 payload；不得合併有 recordId 的資料。 |
| POST `/api/incidents/{id}/workspace-report` | 保留現有 `actionTaken` response；新增可選 `suggestedCause`、實際整理範圍/活動數量；只返回候選，不做寫入。 |
| POST `/api/maintenance/drafts/{id}/confirm` | 沿用 version，增加可選 `confirmStart`（僅明確補記開始維修的 UI/語言核對）；統一 service，response 保留 record DTO 欄位並新增 `confirmation`（第 9.2 節）。 |
| GET `/api/maintenance/drafts/{id}/confirmation` | 新：owner 查提交狀態，回第 9.2 節。未建立紀錄則 record=null；不能假造成功。 |

既有 createIncident API 增加可選 `Idempotency-Key`；新聊天建立事件流程傳穩定 key（同草稿+明確新建操作 id），server 以 owner+key 唯一或既有等效機制，驗證同 payload；可採最小欄位/索引，避免重送雙建。既有不傳 key caller 保持相容。若已提供同 key 而內容變更，409，不再建立。

### 9.1 IncidentSummary（新增必要欄位，並非新資料表）

```ts
interface IncidentSummary {
  id: string; incidentNo: string; equipmentCode: string;
  equipmentName: string; modelCode: string;
  status: 'OPEN'|'DIAGNOSING'|'IN_REPAIR'|'RESOLVED'|'CLOSED';
  openedAt: string; startedAt?: string|null; closedAt?: string|null;
  updatedAt: string; version: number;
  alarmCount: number; alarmPreview: Array<{code:string; title:string; severity:string}>;
  activityCount: number; recordCount: number;
  latestActivity?: {id:string; kind:string; summary:string; occurredAt:string; actor?:string|null}|null;
}
```

以真實 DB 關聯計數；活動摘要截短（完整文字於詳情），不得呼叫 LLM 產生列表摘要。搜尋可用 EXISTS 判斷相符正式紀錄，不因 JOIN 產生重複事件或錯誤 count。現有 incident DTO 其他欄位可保留。statusGroup `ALL|ACTIVE|PENDING_CLOSE|CLOSED`；既有查詢不傳則維持原預設。page size 20，server 既有限制不擴大；工作台首頁查 ACTIVE/PENDING_CLOSE 分頁或全部必要頁面，以真實 counts 顯示，不將已結案塞入當前任務。

### 9.2 Confirmation 結果

```ts
interface ConfirmationStatus {
  draftId: string;
  phase: 'NOT_SUBMITTED'|'INCOMPLETE'|'COMPLETE'|'REVIEW_REQUIRED';
  record: MaintenanceRecord|null;
  incidentId: string|null;
  incidentStatus: Incident['status']|null;
  feedbackComplete: boolean;
  statusComplete: boolean;
  message: string;
  retryable: boolean;
}
```

POST confirm 成功回舊 record 欄位與 `confirmation`；若 record 已存在而後續未完成，應回可辨識的部分成功狀態（HTTP 200 + phase INCOMPLETE/REVIEW_REQUIRED），不是裸 503 讓 client 無法判別。若確定 record 尚未建立可回既有錯誤格式；前端仍查 GET confirmation 再決定下一步。GET status 採實際資料庫及持久進度。無權 403/404、版本/業務衝突 409、驗證 400、AI unavailable 503；前端有相應具體訊息。對舊 client 仍能讀頂層 record 欄位。不要回 plaintext token 或未授權草稿內容。

## 10. 同步策略與工作台一致性

- 寫入成功（活動、事件狀態、正式確認、事件綁定）發出同前端共用 invalidation signal（簡單 EventTarget/custom event 足夠），對當前相關 incident 及紀錄摘要立即刷新。跨裝置採頁面可見時 5 秒輪詢必要摘要／詳情；focus、visibilitychange 到 visible、online 時立即刷新；同時最多一個請求，較舊 response 不覆蓋較新，unmount abort/ignore。隱藏頁停止 polling，背景錯誤保留上次資料；不得透過每 5 秒全量 reload 清掉使用者輸入。既有監控 SSE 保持；可用其事件更新設備狀態，但不能假定 SSE 一定推送維修活動。不要新增 WebSocket/消息佇列。
- 工作台及紀錄詳情共用 ActivityTimeline／RecordSummary 等只讀元件與文案；`maintenance_activity` 為歷程、`maintenance_records` 為正式成果、`maintenance_drafts` 為 owner 草稿。NOTE/CHECK_RESULT 新增成功即反映最新進度；未同步的本機紀錄僅在該使用者工作台標記 pending，不計入伺服器摘要。
- 工作台事件詳情 `api.records()` 改成 `api.records({incidentId,page,size})`。若「同設備維修紀錄」區塊目的為歷史案例，應另用 `equipmentCode` 查詢、清楚命名「同設備歷史案例」，本事件報告不得混用歷史；保留既有文件查詢，不再把本事件紀錄誤稱同設備全部紀錄。相關告警用歷史 occurrence，不只當前 active。API 既有前端簽名若其他 caller 用 string，提供兼容 overload 或一次調整全部 caller，不能破壞查詢。
- 工作台首頁對應最新活動摘要，待結案/進行中明確分組；保持既有角色預設登入路由。已結案事件不得因新活動進入進行中。設備即時指標與事件狀態各自刷新。
- 同 user 工作台/聊天的草稿顯示立即重新查 canonical，跨裝置比較版本；不同 user 不共享私人草稿，不能藉由輪詢讀其他 owner。正式紀錄與活動可在具讀權限的其他裝置看到。不要將每個未確認草稿當成正式歷程或列入正式報告數。

## 11. 建議檔案邊界（固定責任，名稱若既有同等元件則沿用）

| 層 | 檔案／模組 | 任務 |
|---|---|---|
| React | `pages/MaintenancePage.tsx` | 事件中心清單、搜尋、篩選、分頁 |
| React | `pages/MaintenanceDetailPage.tsx`（新） | 唯讀歷程／正式報告／告警 |
| React | `pages/WorkspacePage.tsx` | 真實事件摘要、共用時間軸、同事件查詢、刷新與續作 |
| React | `pages/WorkspaceReportPage.tsx` | STEP 01、路由及 STEP 02 共用元件 |
| React | `pages/AssistantPage.tsx` | 聊天脈絡、草稿卡片、回原 session、回應競態、正式確認結果 |
| React | `components/maintenance/ReportConfirmForm.tsx` | 共用報告表單及選項 |
| React | `components/maintenance/ChatMaintenanceDraftCard.tsx` | 簡潔草稿、缺項、候選事件、成功／部分完成卡 |
| React | `components/maintenance/ActivityTimeline.tsx` | 共用唯讀活動顯示 |
| React | `lib/useReportDraft.ts`、`lib/workspaceOutbox.ts` | 草稿版本、暫存、同步、恢復；不建立大型全域 state framework |
| React | `api.ts`、`types.ts`、`App.tsx`、`styles.css` | 契約、路由、相容性、scoped UI |
| Java | `MaintenanceController.java`、`MaintenanceService.java` | 查詢摘要、歷史、草稿 canonical、明確 ack、版本、綁定、reconcile |
| Java | `MaintenanceConfirmationService.java`（新） | 共用正式確認與部分成功恢復 |
| Java | `WorkspaceReportService.java` | 本次活動範圍、AI 候選整理 |
| Java | `ChatService.java` | 自然語言提取、server 驗證的 preview/confirm、共用草稿與提交 |
| Java | 既有 ApiDtos／MCP tool schema | 最小相容擴充，保留安全驗證 |
| DB | 下一版 Flyway | 草稿身份、ack、必要冪等/恢復 metadata、索引；只新增必要 schema |
| 文件 | README、docs/API.md、IMPLEMENTATION_STATUS.md、docs/ui-ux/ | 反映新流程、API、驗收實際結果；保留舊歷史 |

禁止無關重構（帳號/密碼規則、登入、FUXA、模型版本、RAG chunk/embedding、工廠資料生成、部署規格等不在本次範圍）。若修改共同元件，回歸驗證原功能。不要將原型展示資料複製成正式 API 內容。

## 12. 必要驗收標準（以核心業務為主，不過度測試）

每項記錄 PASS / FAIL / BLOCKED / NOT_RUN、實際命令/證據。不得把原型或 mock 測試當真實 Gemini/DB/MCP 通過。測試對應使用者問題；可合併成少量 smoke/integration 測試及瀏覽器操作，不需要龐大測試框架。必要失敗先修復後重測，保留既有回歸。

| ID | 驗收情境 | 必須觀察到的結果 |
|---|---|---|
| M01 | 工作台新增 NOTE、CHECK_RESULT，切到紀錄頁與詳情 | 相同 incidentId 的最新活動、計數與時間正確；跨裝置可見頁 5 秒輪詢後更新，未同步不計入 |
| M02 | 同事件 2 次維修、含不同結果，至少 101 筆測試事件／紀錄 | 所有真實分頁可查；MR/INC 搜尋與深連結定位正確；不只首 100 筆；正式紀錄與草稿區分 |
| M03 | 已解除告警、無告警事件及已結案事件 | 歷史 occurrence 保留代碼、狀態；空態正確；已結案/VIEWER 唯讀 |
| R01 | 首次從工作台進報告、已有活動 | STEP01 先整理；STEP02 預填，選結果和原因後一鍵確認；不需先填全部欄位 |
| R02 | 手動、無活動、Gemini 503、返回接續 | 皆可手動完成；既有草稿直接接續、不重產；不丟內容 |
| R03 | AI 重整、人工修改、第二次報告 | 預覽採用或保留；不覆蓋其他欄位；只整理本次新增活動、不把 AI 假設當完成 |
| R04 | 四種結果、兩種原因、已確認但空原因 | 選擇一致、缺項明確、未選不得因預設值提交；已排除待結案，其餘維修中 |
| A01 | 已綁定事件的聊天建立、修改、確認 | 不重問設備/事件；簡潔草稿卡；使用自然語言或按鈕共用提交；一筆正式 MR |
| A02 | 聊天缺設備、零/一/多候選事件、已結案 | 真實選擇與明確新建；不猜、不自動重開；同 key 重送只一事件 |
| A03 | 聊天→工作台→聊天、反向接續 | 同 user 同 incident 同 draftId；已知內容保留；確認後無第二份可寫草稿；不同 user 隔離 |
| A04 | 聊天查詢、否定、一般「好」、舊 preview/版本、另開 session | 無不明授權寫入；只有明確對當前版本確認；晚回覆不覆蓋另一 session |
| A05 | 已確認後重複說確認、明確另次維修 | 前者回原 MR；後者才新草稿，不能重播歷史指令 |
| S01 | 已有 CHAT/WORKSPACE 兩份舊草稿、不同欄位、過期草稿 | migration 保留全部資料；canonical 唯一；明確核對差異；過期不復活；無靜默覆蓋 |
| S02 | 斷線、刷新、重新登入同 user、另一裝置版號更新 | 暫存保留，真實保存狀態；明確版本比較；不覆寫、跨 user 不洩漏 |
| S03 | record 已寫入、feedback/狀態 API 失敗、重送、server restart | 同 draftId 回原 MR，補完未完成步驟；清楚部分成功；無重複活動/回饋/紀錄，舊狀態不得覆蓋新進度 |
| S04 | 權限、CSRF、非法 UUID、已結案、告警未解除或 stale | 無越權寫入、無直接結案、無真實設備操作；既有安全規則保留 |
| U01 | 手機 360/390、平板 768/1024、桌面 1440 實際瀏覽器操作 | 無主要內容水平溢位；字級/觸控/鍵盤/底部 CTA 正確，空態/載入/失敗可用 |

至少使用一組真實 Gemini 報告整理及自然語言確認（若有可用既有 key），一組真實 MCP 寫入與資料庫查證。若外部服務/憑證阻塞，真實測試標 BLOCKED，不可假稱 PASS；手動報告核心仍須真實驗證。不要為驗收重新跑所有模型評估或長期負載測試，除非現有回歸必要。保留既有 Maven 測試、npm production build、必要既有 auth/MCP/maintenance regression。測試資料不刪原有資料，必要清理僅限本輪隔離 DB 或明確安全測試項目。

## 13. 視覺交付與快速使用者驗證

本文件 wireframe 是已定案的版面與資訊優先順序，正式畫面沿用前次 SmartLine-Ops 原型/色彩/元件，不另做風格探索。驗收擷取至少下列實際瀏覽器截圖：手機紀錄首頁、事件詳情歷程、STEP01 整理、STEP02 確認（結果未選／已選各一）、聊天草稿缺項與完整卡、聊天正式成功卡、平板報告與桌面紀錄中心。至少 390×844、768×1024、1440×900；另檢 360、1024 viewport。不必每個狀態逐一截圖，重點是視覺證據與操作可用。截圖不得含金鑰、密碼、機密真實資料；可用現有展示/測試資料，但 API 必須是真實。保存於 `docs/ui-ux/refinement/screenshots/`，無需大型影片或設計框架。

量測目標（不是預先宣稱已達成）：
- 從報告入口開始，已有完整工作活動且根因未知的順利情境，主要操作 ≤4 次：AI 整理、選結果、選未知原因、確認儲存；不需打字。已有完整聊天草稿時，核對後一次確認，不需跳頁或填重複欄位。
- 查閱指定 MR/INC，從紀錄頁搜尋到確切事件/報告，不超過 3 次主要選擇。
- 從工作台新增工作紀錄到同裝置紀錄頁顯示，不需人工刷新；跨裝置可見頁以一次輪詢週期加實際網路請求時間為目標。
- 不重複輸入已知設備、事件及處理內容；沒有跨頁草稿丟失；沒有重複正式紀錄。

完成後提供一條最小真實操作路徑供使用者親自驗證（手機或窄 viewport）：在工作台進入測試事件 → 記錄一項實際觀察 → AI 助手補充自然語言 → 開共用報告 → 選結果/原因 → 正式儲存 → 紀錄頁查看同一 MR。記錄實際主要點擊次數、操作問題；不能把開發者 smoke test 稱為真實工程師可用性研究。

## 14. Codex Luna 實作順序與平行工作安排

1. Phase 0：安全基準與本機檢查（第 1 節），讀 Skill、既有文件、實際程式與 schema；備份資料庫；記錄 base SHA、新分支及測試基準。不得先重新規劃。
2. Phase 1：主 Agent 鎖定本文件 DTO/API 契約，先改 types 與 Java DTO／controller 契約、必要 migration 及 canonical/confirmation service 安全邏輯。可平行拆分後端查詢與草稿/確認，但共用 `MaintenanceService` 若同檔案只能由單一 Agent 持有；不要造成合併衝突。先驗證 migration、舊資料保護及關鍵 service tests。
3. Phase 2：Frontend A 負責 MaintenancePage/Detail/ActivityTimeline、查詢刷新；Frontend B 負責 WorkspaceReportPage/ReportConfirmForm/草稿同步及 UI；Backend Agent 負責 ChatService 與 MCP 共用正式確認。若使用子 Agent，Lead 獨占 api.ts/types.ts/App.tsx/styles.css 共用檔案整合（或先明確分段後單一 Agent 修改）；Frontend A/B 交付各自 scoped CSS 由 Lead 整合。工作量不值得平行就順序做，不為多 Agent 而增加開發時間。
4. Phase 3：整合 AssistantPage/ChatMaintenanceDraftCard 與共用報告；確認自然語言、UI、工作台、紀錄中心實際使用同一 draftId/incidentId/recordId。修復既有分頁限制、深連結、同步與正式提交部分成功問題。
5. Phase 4：必要測試、實際本機 Docker build/up（只更新受影響服務、保留 db/industrial 及資料）、真實 API/瀏覽器驗收、Skill 檢查及截圖。檢查 `git diff --check`、Maven/React build、既有必要測試；核對工作樹未含 secrets、data 或非本輪使用者檔案。不要改全站、增加不必要測試或改正式環境。
6. Phase 5：更新 README、API、IMPLEMENTATION_STATUS、必要的 docs/ui-ux 設計文檔，記錄已完成、未完成及原有未驗證項目。提交本輪相關本機 Git commit（例如 `feat: unify maintenance reporting and history workflow`），不推送、不合併 main、不部署 VPS。若使用者另行明確授權才進行外部操作。

### 14.1 阻塞與回報規則

只有無法安全決策的情境（合併基準無法確認、必要機密/授權缺失、既有資料不可逆衝突、規格與業務安全不可兼容）才通知使用者/GPT。對可繼續的其他工作不中斷。禁止用「等使用者確認設計」停下、禁止要求使用者選技術選型、禁止更換原有 LLM 或依賴以繞過失敗。完成時一次回報：

- 基準 SHA、新分支、commit SHA、是否有未提交內容；
- 已修改功能與 API/Migration，既有資料保護方式；
- 逐項 M/R/A/S/U 測試狀態及實際命令、真實服務與測試範圍；
- 各裝置截圖及操作路徑；
- 兩個 Skill 實際讀取與執行結果；
- 已知缺陷、未驗證、外部阻塞及是否涉及正式環境；
- 本機運行方式（沿用原 Compose/port），不得假設已部署。

**最終命令：完整讀取本文件後，從已核對的最新 main 建立 `feature/maintenance-workflow-refinement` 並立即開始實作。Luna 不做新的產品或架構決策；完成本機核心功能與必要驗收後交付。**
