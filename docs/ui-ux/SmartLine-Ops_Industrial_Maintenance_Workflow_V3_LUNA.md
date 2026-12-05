# SmartLine-Ops｜工業現場維修流程 V3.0 實作契約（Codex Luna）

> **歷史文件，非現行 UI/UX 實作指令。** 2026-12-05 起，介面、導覽、工作累積及成果互動以 [Fluid Workspace 現行規格](UI_UX_SPEC.md) 與上層 EXECUTION_CONTRACT.md 最新增量為準。保留原文以追溯歷史決策與測試，原型結果不能作為新版驗收；未被取代的業務安全規則仍有效。

- 日期：2026-12-03（Asia/Taipei）
- 性質：GPT 已定案的產品、業務、權限、UI/UX、資料與 API 實作規格；Luna 直接實作，不重新提案。
- 專案：SmartLine-Ops
- 唯一工作根目錄：`C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`
- GitHub：<https://github.com/liujiawei-tw/smartline-ops>
- **續作分支：`feature/maintenance-workflow-refinement`**；不開新分支、不重建、不從 main 重新開始。
- 已核對基準提交：`4ed5a30`（<https://github.com/liujiawei-tw/smartline-ops/commit/4ed5a30>）；實作前確認目前分支包含此提交或其等效完整內容及後續合法修改。
- 主要變更：VIEWER 原地遷移為 OPERATOR、角色任務分工、單頁維修工作台、一次完成確認、設備交付與維修紀錄分離、AI 意圖與資料帶入修正、監控新鮮度與控制安全、完整任務 UX 驗收。

## 0. Luna 啟動指令與優先級

完整閱讀本文件、`AGENTS.md`、`docs/EXECUTION_CONTRACT.md`、`docs/PROJECT_HANDOFF.md`、`docs/API.md`、`docs/IMPLEMENTATION_STATUS.md`、`docs/ui-ux/SmartLine-Ops_Maintenance_Workflow_Refinement_LUNA.md`、現有 UI/UX 規格與實作，再直接執行第 19 節。不要只回一份計畫、不要重新設計方案讓使用者選擇。此文件取代舊文件中 VIEWER、強制診斷→維修→報告→返回結案、兩步驟報告選擇頁、必須先確認原因選項等相衝突決策。舊文件中仍有效的資料保護、私有 MCP、CSRF、來源、Canonical 草稿、同步、部署安全等要求繼續有效。

GPT 負責產品及架構決策。Luna 負責實作、整合、實測、修復與記錄。允許自行選擇既定規格內的程式命名、元件拆分、SQL 寫法、測試 fixture 等工程細節；不得變更角色權限、作業語意、資料生命週期或結案條件。不增設無必要的階段、按鈕、欄位、審批、狀態、資料表、套件或服務。遇到無法安全相容的既有資料、必要金鑰/授權或需求真正衝突，記錄證據與影響交 GPT 決策，非阻塞工作繼續。

本次交付終點是本機真實 Docker/API/DB/瀏覽器驗收完成及本機 Commit；未取得額外明確授權不得 push、PR、merge main、部署 VPS、修改 GHCR 或其他服務。前一階段正式部署仍有使用者本機驗收 gate。使用者要求「在此分支續作」不等於授權公開或推送。不得虛構驗收結果。

## 1. 已核對基準與實際問題

### 1.1 程式碼事實（4ed5a30）

- `frontend/src/pages/WorkspacePage.tsx` 的 `tab` 預設為 `checklist`，初始化會找回歷史 AI 診斷。接手事件、進入診斷、開始維修、報告、恢復、結案各自存在操作；底部固定列是詢問 AI／文字紀錄／確認維修結果，恢復與結案藏於設備卡。工作台在此提交並未實質重構。
- `WorkspaceReportPage.tsx` 為 `prepare | confirm | success` 三種畫面狀態；`ReportConfirmForm.tsx` 的已排除說明仍要求返回工作台。原因與結果有獨立 acknowledgement；需要修正其語意，不可刪掉安全確認。
- `MaintenanceConfirmationService.java` 已將聊天及工作台共用草稿確認、私有 MCP 寫入、回饋及冪等重試；`confirmStart` 可使事件進入 IN_REPAIR；最新正式 RESOLVED 紀錄可使事件進入 RESOLVED。保留此服務，擴充一致的完成／交付邏輯，禁止另起一套提交服務。
- `AssistantPage.tsx` 已採 `ChatMaintenanceDraftCard`；已存在草稿保存、綁定及確認路徑，須收斂重複 handler、避免額外點擊。`ChatService.java` 既有結構化意圖、MCP grant 及本輪原文校驗必須保留。
- `V9__canonical_maintenance_drafts.sql` 已建立 `is_current`、`result_acknowledged`、`cause_acknowledged` 與按 owner+incident 的 current PENDING 唯一索引。**保留 V9 及 alternates/reconcile 既有機制；不能重做或破壞舊草稿。**
- `docs/API.md` 已有事件搜尋/分頁、summary-counts、來源定位、draft status/reconcile 等 API；`MaintenancePage.tsx`、`MaintenanceDetailPage.tsx` 已有事件中心改版。保留成果，調整新語意，不重寫資料模型。
- `frontend/src/types.ts` 仍為 `VIEWER | ENGINEER | ADMIN`；`UsersPage.tsx` 預設 VIEWER，畫面稱「產線人員」，`Shell.tsx` 亦以該名稱顯示。帳號登入以 `app_users`、BCrypt、`auth_version` 驗證，V4 帳號異動及 V8 永久刪除稽核已存在。使用者明確要求直接以 OPERATOR 取代 VIEWER，非新增第四角色。
- 文件顯示既有模擬設備 `preview_alarm_clear → confirm_alarm_clear` 為真實私有 MCP；解除範圍使用 occurrenceId，恢復運轉已有 `restore_equipment_operation`、expectedOccurrences={} 與短效 grant。保留既有 FUXA 獨立帳號、內網隔離、模擬環境標示、ENGINEER/ADMIN 模擬頁權限。

### 1.2 使用者提供的 Luna E2E 觀察（非 GPT 親自執行）

S04/S09 能走到結案，但 AI 將查詢流程誤解為草稿操作、已明確回報的 UNKNOWN/UNCONFIRMED 仍要求選擇、已同步活動未帶入、排查建議顯示舊狀態、報告 UTC 與畫面 UTC+8 不一致。手機 390×844 復機入口難找、待結案固定列失效、解除警報需自行轉 AI 指令、停止推送時舊資料仍顯示正常、阻擋訊息過於籠統、報告成功頁事件狀態矛盾、原警報與新警報混淆。使用者補測證實未復機與資料逾時可阻擋結案，但操作過程不直覺。實體觸控、鍵盤及完整跨裝置任務仍有驗證缺口。

本文件以商用 CMMS/EAM 任務分工（報修者、維修者、管理者）及設備控制與維修行政分離為設計方向，並非移植大型企業所有派工、審批或安全程序；SmartLine-Ops 是模擬產線，不宣稱可控制真實機械或符合特定工廠安全認證。

## 2. 產品原則及範圍（強制）

1. 使用者負責實際工作、系統負責事件資料與狀態、AI 負責資訊輔助。使用者不必知道 OPEN/DIAGNOSING/IN_REPAIR 等內部狀態，也不必管理每次狀態轉移。
2. 不設四階段 Wizard，不設強制 AI 頁、報告準備頁、額外結案頁或診斷確認關卡。工程師接手後保持同一工作台，選擇完成時才展開完成區。
3. 正常人工決策：產線人員通知維修一次；工程師接手、完成維修、核對並確認成果三個主要業務動作；管理員正常案件零強制審批。這不是保證三次點擊；必要的實際輸入、故障/設備控制確認及安全驗證另計。禁止為達指標取消真實安全約束。
4. 選擇 AI、逐項排查、隨手紀錄、原因調查、輸入非必要時間、等待現場復機均不是強制行政步驟。可邊做邊記，也可最後一次補記。
5. 相同事件不重複建立工單；相同草稿不重複建立正式 MR；同一人確認過的資料不要求重複點選；所有視圖以伺服器真實資料為準。
6. 維修完成、設備恢復生產、報告與行政結案是三種不同事實。正常恢復路徑一次確認即可完成報告與結案；未復機可先保存維修成果，不得偽造設備正常。
7. 所有核心維修作業不依賴 Gemini/RAG 正常；AI 失敗時手動操作完全可行。私有 MCP 控制/寫入失敗時顯示具體阻擋或可重試狀態，不用假成功替代。
8. 不新增派工排班系統、主管審批、推播、QR、照片、語音留存、AI 影像、完整離線、BPMN、WebSocket、訊息佇列、微服務、多租戶或第二套工單。保持既有 Java/Spring Boot/Lombok/PostgreSQL/Spring AI/MCP/Gemini/React/TS/Vite/Docker/FUXA/Node-RED，版本以 repo 鎖定值為準，不升級。
9. 安全優先：所有解除警報、復機、模擬 reset 及實體設備相關意圖都是明確授權且可追蹤的獨立動作；不可因報告儲存、AI 建議、事件狀態或同意草稿而隱式執行控制。

## 3. Git、本機環境及資料安全

- `git status --short --branch`、`git remote -v`（不得輸出憑證）、`git fetch origin`、`git branch -avv`、`git log --oneline --decorate -12`；確認 `4ed5a30` 及目前遠端分支，若本機已有合法未推送提交或未提交修改全部保護。
- 若不在指定分支且工作樹可安全切換，`git switch feature/maintenance-workflow-refinement`；本機分支不存在才從同名 origin tracking 建立，不從 main 建立。乾淨且僅落後時 `git merge --ff-only origin/feature/maintenance-workflow-refinement`；分歧且無法安全整合則停受影響步驟。保留所有合法更新。不得 reset、clean、強推、擅自 stash、覆蓋、checkout --、worktree 或修改其他專案。
- 檢查實際 migration、constraint、schema、測試環境與資料量。現已核對 V9；新 migration 使用下一個尚未使用版號（若確實無 V10，則 V10），禁止修改已執行 migration、Flyway repair 掩蓋錯誤、刪 DB/volume 或重設 seed。先備份本機 DB 並確認備份可讀，migration 先在隔離 DB 驗證含既有 VIEWER 及歷史資料；正式 DB 不在本輪操作。
- 避免 E2E 污染使用者現有案件：使用隔離 Docker Compose project/DB（沿用既有隔離測試方法），或明確本輪 QA 記錄；不可重置使用者環境工廠/資料。若模擬設備在共用本機運行，需保護實際待處理任務，不用全域 RESET 清除其他案件。測試帳號與 credentials 不入 repo/log。
- 所有必要註解、使用者文字、測試證據、文件使用台灣繁中；程式識別與 API/DB 英文。Java Lombok 建構子注入，Entity 不用 @Data。

## 4. VIEWER → OPERATOR 原地遷移（P0；使用者明確定案）

### 4.1 最終角色只有三種

`ADMIN | ENGINEER | OPERATOR`。**不保留 VIEWER 作為登入、授權或新增帳號可選角色**。不是新增角色後再留原唯讀帳號；既有 VIEWER 使用者一律保留同一帳號身份並變更為 OPERATOR，依使用者明確要求新增受限報修能力。不得將 OPERATOR 視為 ENGINEER，不能使用「不是 VIEWER 就可寫入」或 `role !== 'OPERATOR'` 作為廣泛授權；一律明確 allowlist。

| 業務能力 | OPERATOR 產線人員 | ENGINEER 維修工程師 | ADMIN 管理員 |
|---|---|---|---|
| 設備、監控、故障資訊查閱 | 可 | 可 | 可 |
| 報修、補充現場異常描述、看報修進度 | 可（受限報修端點） | 可 | 可 |
| 查閱既有可讀的事件/正式紀錄/知識文件 | 保留原 VIEWER 讀權限 | 可 | 可 |
| AI 問答、查詢資料、自然語言報修 | 可；不可執行工程師動作 | 可 | 可 |
| 接手維修、寫維修活動/排查、建立/確認 MR 草稿 | 否 | 可 | 可 |
| 調整維修狀態、交付驗證、結案 | 否 | 可 | 可 |
| 私有 MCP 模擬警報解除/恢復運轉 | 否 | 可（安全確認） | 可（安全確認） |
| `/simulator` 及模擬命令 | 否 | 沿用已授權 | 沿用已授權 |
| `/users`、帳號 CRUD、角色變更、知識文件寫入/索引 | 否 | 否（沿用原授權） | 可 |
| 自己的密碼變更、登出 | 可 | 可 | 可 |

產線人員不得看到其他人的私人草稿，不允許用備註或 AI 假裝工程師；報修文字不是已完成的維修作業。ADMIN 有工程能力但不是強制核准角色。保留既有對本人／最後管理員保護、CSRF、版本檢查、帳號刪除稽核。

### 4.2 Migration 固定要求

1. 盤點 `app_users.role` 型別、CHECK/ENUM/default、帳號稽核角色欄位、SQL/seed/初始化腳本、API enum、Spring Security role authorities、MCP scope/grant、SSE 授權、前端 types/路由/導覽、測試及文件。使用 `git grep -n -i viewer` 及 `git grep -n 'ROLE_VIEWER'`；另查 `role !==` / `!isViewer` / `canWrite` / `hasRole` 等負向判斷，人工核對所有寫入口。不能只全域取代字串。獨立 FUXA 帳號/角色、第三方 viewer 元件、舊帳號 username `viewer` 並非平台權限常數，不得更名或破壞。
2. 新 migration 原子處理現行角色 constraint/default（按實際 schema 寫 SQL），將所有現行 `app_users.role='VIEWER'` 改為 `OPERATOR`，包括 disabled 帳號，更新 `auth_version` 及帳號樂觀版本/updated_at（依既有 schema/帳號異動語意），使舊 session、scope、grant、SSE 不再可用；移除 VIEWER 作為現行帳號合法值。不得更改 username、UUID、密碼雜湊、enabled、其他角色、FK 或歷史紀錄。已存在的 username `viewer` 照常以原密碼登入，新角色為 OPERATOR。不得代替使用者重設密碼。
3. 舊稽核事件的 `VIEWER` 是歷史事實，保留原文及原時間。若歷史角色欄位也有 CHECK，擴充其允許 OPERATOR 並保留 VIEWER 供舊稽核；不要把歷史舊角色偽改成新角色。依既有 audit 事件設計新增可追溯的系統 migration 角色變更記錄（可用 null/system actor 依實際 schema）；禁止冒用管理員本人做變更。若既有事件類型不允許 system actor，記錄 migration 稽核於既有可用機制及 migration 報告，不捏造操作者。
4. 完整 fresh DB 從舊 migration 順序執行到新版本；既有 seed/管理 CLI/測試只建立 OPERATOR，不得再送 VIEWER。既有 migration 中的 VIEWER 是歷史版本，不修改。API 新增/修改帳號送 VIEWER 回 400；使用者登入/me/管理清單只回三種現行值；UI 新增帳號預設 OPERATOR，說明「可報修、查詢與追蹤；不可執行維修及設備控制」。
5. 先驗證舊 DB 兩種 VIEWER（啟用/停用）遷移後同 ID、雜湊、username、enabled，舊 session/scope/SSE 失效；重新登入（啟用者）取得 OPERATOR。ADMIN/ENGINEER 不變，既有密碼政策 1–4 Unicode 字元不改，已刪除帳號不可復活。fresh migration、upgrade migration、權限拒絕回歸皆必測。

### 4.3 權限實作契約

- Spring Security filter chain 和 controller/service/method security 同步調整，不靠前端隱藏按鈕。新報修 API allowlist 三角色；舊通用 `/api/incidents` POST/PATCH、活動、草稿、正式紀錄、feedback、restore、alarm clear、simulation、MCP write 工具保持 ENGINEER/ADMIN 或原本更嚴格限制。若現有 chat session 或語音 API 可供 VIEWER 查詢，OPERATOR 繼承相同能力，不開放工程師寫工具。
- OPERATOR 自然語言「報修」應走相同受限報修服務，不能走 `create_maintenance_incident` 工程權限直通。LLM 不取得任何直接資料寫入/控制授權；伺服器按角色及當輪明確意圖核對。OPERATOR 對「解除／復機／結案／維修紀錄」的要求，回覆權限限制並提供查看報修進度，不產生工程草稿、grant 或控制命令。
- OPERATOR 可直接訪問原有讀 API；`/workspace/:incidentId` 與 `/workspace/:incidentId/report` 是工程作業路由，對 OPERATOR 導到 `/maintenance/:incidentId` 或友善 403，後端仍拒絕所有工程寫 API。不得只禁用前端按鈕。
- 不新做每條產線 ACL/多租戶；依本專案原有共用工廠讀取權限，OPERATOR 可看原本可查閱的歷史。新增「我的報修」為本人提出的報修或本人追加觀察的事件篩選，非擴大私有資料讀權限；可看其他同設備已存在待處理事件以避免重複報修。不得披露帳號私密、內部 scope/token、私人草稿。

## 5. 後端業務狀態：少操作、多自動化

保留 `OPEN, DIAGNOSING, IN_REPAIR, RESOLVED, CLOSED` 及原有合法遷移；不新增一套四階段 persistent status。

| 事件 status | 統一畫面文字 | 使用者主要入口 |
|---|---|---|
| OPEN | 待處理 | 工程師：接手處理；產線：已報修／等待接手 |
| DIAGNOSING / IN_REPAIR | 處理中 | 工程師：繼續維修／完成維修；產線：維修處理中 |
| RESOLVED | 維修完成・待交付（或「待交付確認」） | 工程師：完成交付；產線：等待設備交付 |
| CLOSED | 已結案 | 查看歷程（唯讀） |

不能把 RESOLVED 一律呈現「設備已恢復生產」。MR 的 `RESOLVED` 表示工程師確認本次維修處理成果已排除，與目前監控狀態分開。設備運轉、警報、監控資料、工程師驗證、事件狀態各有獨立可讀語意。若畫面多處同時顯示狀態，從同一後端 DTO/view model 取得，不再分散硬編碼映射。

### 5.1 狀態轉移表（後端共用服務）

| 動作 | 原狀態 | 新狀態 | 條件 |
|---|---|---|---|
| 產線報修 | 無可續作事件 | OPEN | 安全驗證設備與 occurrence，去重；不指定工程師 |
| 工程師接手 | OPEN | IN_REPAIR（內部合法途徑 OPEN→DIAGNOSING→IN_REPAIR） | 交易內驗版本、指派與首次開始時間；使用者只按一次 |
| 接續現有診斷 | DIAGNOSING | IN_REPAIR | 同一接手動作；歷史 DIAGNOSING 保留 |
| 已在處理中 | IN_REPAIR | IN_REPAIR | 續作不是重新開事件/開始時間 |
| 儲存中途紀錄 UNKNOWN/PARTIAL/FAILED | IN_REPAIR | IN_REPAIR | 實際回報；不影響設備 |
| 確認維修完成但未交付 | IN_REPAIR | RESOLVED | 正式 MR result=RESOLVED；不得自動復機或結案 |
| 確認完成並交付 | IN_REPAIR/RESOLVED | CLOSED | 最新同案件有效 RESOLVED MR、最新監控及工程師確認，所有結案 gate；內部走合法狀態轉移 |
| 恢復失敗/需再次維修 | RESOLVED | IN_REPAIR | 工程師明確「繼續維修」；舊 MR/活動不改寫；失效舊交付驗證 |
| 重新發生警報，舊事件已結案 | CLOSED | CLOSED | 保留唯讀；新報修建立新事件 |

工程師接手以前，禁止假裝已開始或自動報告完成。ADMIN/ENGINEER 可從設備異常直接「接手處理」一次建立 OPEN + 接手（無 OPERATOR 先報修也可），透過交易保證不可因雙擊/併發建立兩個新事件。已有 IN_REPAIR 時直接開啟，不需再按「開始維修」。如果舊資料存在同設備多個未結案事件，不能自動合併、任意挑一個或偷偷關閉；顯示事件清單、編號、告警、時間讓工程師選擇；OPERATOR 僅在可確定同故障時接續，歧義則明確顯示既有報修並要求選擇/補充，不自動新建重複單。

### 5.2 報修去重、指派與紀錄

以 equipmentId 交易鎖＋目前 active occurrence、未結案事件重新查詢（不依賴前端第一頁清單）。同設備只有一個未結案事件且當前故障/人工報修一致時復用；新的作用中 occurrence 需明確區分，若同一未結案設備事件，報修/接手預覽列出新 occurrence 並由操作者確認關聯，不能解除未關聯新警報。多個事件則回 `AMBIGUOUS_INCIDENT` 候選。已 CLOSED 不重開。並行報修使用穩定 clientRequestId＋業務去重；相同重送回同事件/回報，異 payload 同 ID 衝突；相同設備雙用戶同時報修必須不產生重複事件。

沿用 `maintenance_incidents.assigned_user_id` 及 actor/time activity；OPERATOR 報修不將自己指派為工程師，工程師接手設定實際接手者（若已指派其他人則顯示，續作不自動搶工單；MVP 不加派工/搶單系統）。已有事件但操作者不同，可依既有工程權限接續，時間軸保留真實 actor，不能覆蓋首次接手時間/既有指派；未指派可明確接手。報修者、報修時間、報修文字由伺服器落入時間軸 `REPORT_REQUESTED`（新增 activity kind，含 clientEventId 及來源 OPERATOR/ENGINEER/ADMIN；字數 ≤4000），不將報修內容視為實際維修。另可用 `REPORT_REQUESTED` 同種活動追加現場觀察，既有事件不必再建單。現有 schema 以 actor_user_id、歷史 snapshot 等方式保存，刪除帳號後仍保留來源；「我的報修」按報修活動 actor 查詢。舊 OPEN 事件沒有此活動不捏造報修者；可見一般設備進度，但不將其歸屬任意使用者。

## 6. 角色入口及導覽（定案）

### 6.1 OPERATOR：設備／我的報修／AI 助手

登入預設 `/monitoring`（所有尺寸）。手機固定底部三個入口「設備」「我的報修」「AI 助手」；桌面/平板相同角色導覽，原本可讀知識/歷史紀錄放適當次要入口，不移除原讀權限。隱藏工作台、模擬、帳號管理及工程操作。既有監控拓樸保留，手機可使用設備卡片列表（既有 component 優先）。每張異常設備卡有故障摘要及唯一主按鈕：無既有事件「通知維修」、有案件「查看處理進度」。正常設備可從設備詳情手動報修，例如沒有自動警報但現場異常；需描述觀察，不默認正常設備有故障。

報修簡短面板，不另開繁瑣頁：設備/產線/告警與時間自動帶入、可選文字描述（無告警時至少填寫實際異常描述）。明確按「送出報修」建立/接續，這是唯一不可省略的報修授權；通知維修入口可直接呈現面板，不再彈第二個確認。若從有警報卡片直接報修且無特殊資訊需求，按「通知維修」即明確送出，補充描述可在成功卡上加，避免多餘一步。人工報修需先輸入描述。後端拒絕 model/客戶端捏造設備、告警、actor、時間。API 成功後顯示事件編號、處理進度、回到設備／查看報修；「已報修」指系統記錄成功，不宣稱已寄送 email/SMS/通知個人（本次沒有推播）。

`/maintenance?mine=1` 或既有事件清單 query（採此 route，不另建一套報修資料模型）顯示本人提出/追加觀察事件及其進度、時間、設備，顯示空態；使用者可切換全部可讀事件。事件詳情 `/maintenance/:incidentId` 顯示「已報修→已接手→處理中→等待交付→已結案」簡單進度，這是唯讀顯示，不是強制步驟。不顯示工程報告提交、排查寫入、解除、復機、狀態下拉。可追加現場觀察（受限報修 API）；CLOSED 禁止追加，若復發新報修。若實際已結案但設備新警報，清楚分離舊案與新異常。

手機 wireframe（示意，使用真實 API）：

```text
產線設備                     最新更新 14:03
正常 5 台 | 異常 1 台
[ CV-001  進料輸送帶 A ]       故障停機
  CV-E003 馬達過載、CV-E007 高溫
  [ 通知維修 ]          可補充現場情況
[ 其他設備 ]
設備  | 我的報修 | AI 助手

送出後：INC-... 已報修／等待工程師接手
[ 查看處理進度 ]   [ 回到設備 ]
```

### 6.2 ENGINEER：工作台／設備／AI 助手／紀錄

登入預設 `/workspace`（所有尺寸，桌面不因寬度強制回監控）。首頁以待處理/處理中/待交付事件為主，並列出未報修的異常設備。監控拓樸、模擬頁、知識庫等原入口保留；手機主要四個，模擬與其他低頻操作放更多選單，仍可訪問原 route。不要將模擬頁與現場設備控制混用。待處理卡「接手處理」，已在處理「繼續維修」，RESOLVED「完成交付」；已由他人接手標示真實處理者，不重複建立事件或重新計時。設備沒有事件時直接從異常卡接手，系統自動建立並接手，不必跳報修表單選設備和告警。多案歧義才呈現選擇。

### 6.3 ADMIN：監控／維修管理／知識／帳號

登入預設 `/monitoring`（所有尺寸），保留現有 FUXA 監控及原設備拓樸。清單/摘要優先顯示未受理事件、處理中、待交付、資料逾時及新警報；管理員可經「查看／接手」進入相同工程工作台，無另套表單。保留 AI、紀錄、模擬、知識、使用者管理等入口；手機依現有 shell 空間呈現設備、工作台、AI、紀錄，其他在更多選單。正常案件無須管理員批准；不新增 SLA、審批、任務分派服務。所有角色路由登入後既有 deep link 恢復與權限 guard 仍有效。

## 7. 工程師工作台：單頁工作模式

### 7.1 `/workspace/:incidentId` 結構

單一工單工作頁。禁止固定四步驟、預設 AI checklist 分頁、強制跳至報告選擇頁及完成後返回排查。可使用 section/折疊或同頁 panel；非逐頁 Wizard。手機閱讀順序固定：

1. 頂部精簡設備/事件/狀態卡：設備名稱、代碼、INC 編號、事件狀態、最後有效快照時間、目前運轉與告警；展示原事件警報與新發警報差異。細部 metrics 可展開，不阻塞主要操作。
2. 若 OPEN：唯一主操作「接手處理」，可先看告警／描述。若 IN_REPAIR 或 DIAGNOSING：主內容「處理中」，兩個等級低於完成 CTA 的常駐輔助入口「AI 排查」「新增紀錄」；最新工作紀錄摘要及可展開完整活動/文件。若 RESOLVED：直接展開交付區，歷史排查收合，顯示已保存 MR；若 CLOSED：直接顯示完成摘要/歷程，全部唯讀。
3. 工作記錄卡：最近活動、操作者/時間、待同步提示。點「新增紀錄」展開同頁輸入/語音；一次儲存後留在同頁並顯示新紀錄，不跳離、不要求另存草稿。支援隨時新增與最後補記；AI 建議不需要逐項打勾。讀取歷史使用共用 `ActivityTimeline`，能分辨報修/工程筆記/排查/AI/控制/正式報告。
4. 完成 CTA：「完成維修」。點後同頁展開第 8 節完成面板（使用 URL `?panel=complete` 或既有 `/report` 兼容 deep link；不需要新 page flow），滑至標題並焦點定位。可返回工作內容但保留草稿、已完成活動與設備狀態；如果使用者正在編輯不得因 SSE 或背景 refresh 強制跳轉。從舊 `/workspace/:id/report` 進入時直接打開相同完成面板；AI 的「編輯」也使用此路徑，不另建表單。
5. 工作台頂/底不重複擺主要 CTA。手機任務詳情可暫時隱藏全站底部 nav，只保留返回及單一固定 CTA（依當前實際狀態），或在可用高度不足/鍵盤開啟時讓 CTA 成為正常頁面流。不得同時固定兩層工具列。工作、完成、交付、唯讀狀態的主要按鈕文案一致且不出現失效的「確認維修結果」。

```text
← 維修工作台                         INC-...
進料輸送帶 A  · CV-001                  處理中
目前：停止 / 2 組作用中警報 / 14:05 台灣時間
原事件警報 ... | 新警報 ...（有才顯示）
[ AI 排查（選用） ]   [ ＋新增紀錄 ]
工作紀錄 3 筆
  14:04 工程師 ...
  14:08 工程師 ...                         查看全部
[ 文件及歷史案例 ▾ ]
可隨時記錄，也可完成後一次補充。
------------------------------------------------
[ 完成維修 ]   （單一主要操作）
```

### 7.2 工作紀錄與診斷

- 文字/語音同一快速新增元件；文字可直接儲存，語音沿用 Gemini Audio，轉寫後可編輯、不可自動送出，既有 60 秒/10 MiB 等限制保留。允許一次輸入完整描述；保存成功才清空。失敗或暫存失敗保留原文字、提示明確。沒有網路時可按既有 outbox 規則暫存文字/排查，禁止 AI/語音上傳、設備控制及正式確認。離線時不可因 `canRequest` 同時禁用已載入任務的純文字紀錄；區分 canEditLocal 與 canExecuteOnline。
- 一次 NOTE 保存和 CHECK_RESULT 已落庫即是工作事實，正式報告可引用；不要因 AI 回報同一內容又默默新建第二筆 NOTE。聊天使用者明確回報進度時可建立工作紀錄候選，人工確認一次加入；建立正式報告時草稿包含使用者當輪實際敘述即可，不強制先轉為 NOTE。報修描述和 AI 診斷不視為已執行維修。
- AI 排查只在使用者按下時真實呼叫，已有可用建議先顯示歷史；不自動再次付費或強制刷新。保存來源、messageId、取得時間、診斷時的設備 observedAt、runId/seq（實際可用版本）、運轉狀態、作用中 occurrence、相關指標及事件狀態；舊活動缺少快照時顯示「當時快照未保存」，不能套用目前狀態偽造。新警報/運轉狀態改變/資料逾時，顯示歷史提示，仍可查看先前檢查；新診斷生成新 messageId，原 CHECK_RESULT 保留。不可用完成百分比當作維修或結案 gate；SKIPPED/未檢查不能視為正常。進入完成面板或 RESOLVED，排查預設收合且不顯示再次完成指令。AI 診斷輸出不宣稱根因已確認。
- 「文件與案例」保留原來源精準連結、設備型號篩選、RAG/MCP 查詢；同事件正式報告用後端 incidentId filter 分頁，不從全域前 100 筆過濾。歷史報告不可改寫。

## 8. 完成維修面板：一張表單，不是兩階段

### 8.1 進入與預填

點「完成維修」後同頁顯示：設備交付狀態卡、簡短報告、單一主要 CTA；可同時編輯報告及完成必要設備確認。**不顯示「AI 整理／手動填寫」準備選擇頁，不要求先填完表單才可 AI，不要求先 AI 才可編輯。** 初次進入直接讀 canonical 草稿及最新活動，未有草稿才建立或按需要建立，不使唯讀/結案事件建立草稿。

系統以確定性資料整理器預填本次工作 NOTE、實際 CHECK_RESULT、使用者已回報文字及先前草稿。不依賴 Gemini、無 LLM 成本。整理範圍首次使用本事件相關實際活動；有上次正式 MR 時以該次之後的新增活動為主（依 server cursor 時間與 id 或紀錄活動界線，避免同秒排序錯誤），不反覆複製歷史已提交文字。最後報告如無新增活動、已有中途 MR 可清楚引用該 MR，預填基於已確認的實際內容與新的恢復驗證；不把舊報告當新修理行為。若全無實際處理資訊，actionTaken 留空顯示「補充本次實際做了什麼」，接受短文/語音，不虛構。未同步 outbox 明確標記且允許先保存草稿；正式完成/結案前需同步本裝置相關工作資料或由人明確處理無法同步的內容（不得默默丟棄）。不要求為了提交而建立排查活動。

已有 canonical 草稿（CHAT/WORKSPACE 皆同一份）直接帶入，不因重進頁或刷新覆蓋人工內容；有新增工作紀錄，顯示「有新紀錄可帶入」按需追加/預覽。報告欄旁可選「AI 整理」：請求一次生成候選，若當前文字僅由系統自動帶入且使用者未編輯，結果可作為可編輯預填；若已有人工編輯或不同來源草稿，呈現差異/採用／保留，不能覆蓋。AI 整理失敗保留原稿、可直接提交。只有實際已同步的 NOTE/CHECK_RESULT/已明確人員回報可寫成工作事實；舊 AI 建議、報修猜測、尚未檢查、SKIPPED、監控正常不能捏造成已修理或已確認根因。時間格式第 13 節。

### 8.2 固定報告欄位順序

- 上方設備/INC/故障碼/開始時間/處理人/當前快照全部系統帶入。詳細資料收合，非人工必填。
- 「實際處理內容」主要 textarea，已有資料預填、可修改，語音輸入並列；實際內容為必要（trim 非空且符合既有長度規範）。不因既有歷史超過 UI 上限而截斷，沿用已驗證後端規格及共用前端限制；新輸入預設 4000 字，可顯示完整既有較長內容並要求人工縮減，不 silently truncate。
- 「處理結果」大尺寸選項或精簡可編輯摘要：已排除 RESOLVED、部分完成 PARTIAL、未排除 FAILED、待確認 UNKNOWN。完成按鈕本身不等同已排除；只有使用者回報已排除或明確選擇才可設定 RESOLVED，監控 RUNNING 不能替工程師確認實際維修。已明確回報值直接顯示，不強制再點；無資訊則「待確認」作保守預填、旁註「可修改，確認儲存時一併核對」，不能自動結案。
- 「故障原因」預設尚未確認 UNCONFIRMED，已有使用者明確確認的根因帶入 CONFIRMED＋文字，可編輯；原因未確認無需打勾或重複選。未知根因允許正常維修完成及結案；模型猜測候選不可直接設為 CONFIRMED。選 CONFIRMED 才展開原因輸入且必填。改成尚未確認清除正式 payload 的 confirmedCause，但可保留候選於非正式 UI，不覆蓋舊正式歷史。
- 「其他資訊」選填收合（備註、停機分鐘、既有允許的時間欄位/feedback 等），預設由系統可確定資訊填入，不要求手動填寫停機分鐘。startedAt 用接手/既有紀錄，confirmedAt 系統時間；無真實 downtime 不把整個報修時長當停機。保留現有修正、後端 validation 與既有不可改歷史規則。

### 8.3 Acknowledgement 及提交行為（更新 V2）

V9 `result_acknowledged`、`cause_acknowledged` 保留，改語意：使用者明確回報、手動編輯或最後針對完整可見報告明確按確認，均可作為確認；不得要求每個欄位先按一遍才能按總確認。模型/系統保守預設不是使用者明確回報，在最終確認前 flag=false；最終頁必須清楚顯示兩值（包括 UNKNOWN/UNCONFIRMED）及實際處理內容。明確按總確認時，請求綁定當前 draftId/version/可見 payload，伺服器將兩項 acknowledgement 與確認動作一起驗證/保存。聊天只有完整摘要已呈現、當輪清楚確認、版本匹配時可同樣完成；若未顯示完整摘要或有歧義只回卡片，不提交。保留 optimistic concurrency；另裝置改過草稿不可用舊的整體確認。

主 CTA 動態、語意唯一：

| 結果 / 條件 | 主 CTA | 效果 |
|---|---|---|
| UNKNOWN/PARTIAL/FAILED | 儲存本次處理紀錄 | 建立正式 MR，事件維持處理中，回到同工作頁最新進度，不結案 |
| RESOLVED 且設備未交付或資料不新鮮 | 儲存維修成果・等待交付 | 建立一次 RESOLVED MR，事件 RESOLVED；保留交付區，下一步清楚；不要求先完成復機才能保存行政紀錄 |
| RESOLVED 且最新監控符合、工程師已確認驗證 | 確認完成 | 一次確認建立正式 MR（或引用本次已保存 MR）且完成結案；不再回工作台找結案按鈕 |
| 已有本次正式 RESOLVED MR、尚未交付 | 依交付區顯示必要主操作；滿足條件後「確認交付並結案」 | 引用同 MR，不重新產生正式報告；不讓先前成功報告再次進入編輯草稿 |
| CLOSED | 返回工作台首頁／查看正式紀錄 | 唯讀，不顯示可寫操作 |

設備控制必要時可在同一面板內進行（第 9 節），不另開流程頁，不強迫走每個分支。若交付未完成，允許先保存維修成果，不能單用 disabled 讓使用者卡死。若結果未排除，先保存中途紀錄、繼續維修；有明確需要復機測試時可依既有安全規則進行模擬控制，但不等同結案。返回繼續維修時保留草稿；已有正式 RESOLVED MR 的新一輪維修需明確「繼續維修」，不得修改舊 MR。

```text
← 同一工作台                         INC-...
完成本次維修
[ 設備交付狀態 ] 資料有效 / 警報 0 / 停止
  尚未恢復運轉；可先保存成果。
  [ 確認恢復模擬運轉 ] （需要時才顯示）
[ 實際處理內容 ]        [ AI 整理（選用） ]
  已同步活動自動帶入；可直接修改／語音
處理結果：待確認（可改）
故障原因：尚未確認（可改）
其他資訊 ▾
[ 儲存本次處理紀錄 ] （依結果動態變更）
返回繼續維修（次要）
```

### 8.4 完成後呈現

真正提交成功後顯示同頁摘要：MR 編號、INC、結果、最新事件狀態、設備交付狀態、下一個動作；不能一邊顯示「維修中」一邊「待結案」。完成結案則顯示「維修已完成・已結案」，返回首頁／查看紀錄，排查不再次展開。未結案則同頁直接顯示待交付或處理中，不另設成功→返回→再進頁的流程；部分成功回執清楚指出已完成/未完成、可重試的唯一動作。

## 9. 設備控制、監控真實性與交付（P0）

### 9.1 控制邊界

SmartLine-Ops 僅控制目前模擬產線。正常維修結案不得直接對真實 PLC 寫入。解除警報與警報 acknowledgement、恢復運轉、事件結案不同。所有控制需 ENGINEER/ADMIN、CSRF、服務端範圍核對、獨立明確確認、有效 scope/grant，保留既有工業端 expected occurrence 驗證與單次授權。控制命令送出不代表回報成功，直到最新快照證明才更新。不能將清除告警視為修復故障或自動復機；不能把復機視為現場驗證。不得將控制按鈕做成「一鍵全部解除＋復機＋結案」。不得降低既有 Node-RED/FUXA 安全限制或網路隔離。

完成面板的「設備交付狀態」由 server 取得最新設備證據及 blockers，動態排序：

| 條件（優先判定） | 顯示／對應操作 |
|---|---|
| API/監控無法取得，沒有有效資料 | 監控資料不可用；重新取得；禁止控制及結案；可先保存維修成果 |
| 逾時／SSE 斷線且無有效新快照 | 資料逾時，顯示最後已知時間與狀態，不把舊資料標成正常；重新整理/等待推送 |
| 命令已送出待設備確認 | 等待設備回報；禁重複發送同命令；顯示目前等待內容、超時後核對最新狀態 |
| 新發 occurrence 未在事件範圍 | 顯示「原警報已解除／仍作用」＋「另有新警報」；查看新異常、明確關聯/續修；不能用舊預覽解除 |
| 仍有作用中警報 | 顯示真實 code/title/occurrence、目前狀態；授權者可「核對模擬警報」→選擇實際處理完成的範圍→確認解除 |
| 無警報、設備仍停止 | 顯示「警報已解除，設備仍停止」；授權者可「確認恢復模擬運轉」或「先保存維修成果」 |
| 已運轉、無警報、快照有效 | 直接顯示監控符合條件；工程師在可見摘要確認現場／實際測試結果，不要求再按解除/復機 |
| 現場驗證未通過 | 返回維修，保留工作/草稿；不偽造已恢復 |
| 已符合交付且已確認報告 | 一次完成或確認交付結案 |

解除模擬警報入口直接在工作台/完成區，不需開 AI 聊天。沿用 `AlarmClearService`／私有 MCP `preview_alarm_clear → confirm_alarm_clear` 真實服務；新增受限 REST wrapper（第 12 節）或接既有等效 service，不寫第二套解除邏輯。預覽顯示設備、目前可解除 occurrence、警報 code/title、有效期限；使用者核對處理完成的選定警報範圍。不能預設清除所有新警報；全選僅在顯示完整確切範圍並明確確認時。確認與預覽同 user/session/incident（或明確等效既有 grant 範圍）、原 occurrence、期限；服務端及工業端重新確認，新增 occurrence 使舊預覽失效/不在範圍。原 event 關聯已解除告警保留真實歷史 code/title/raised/cleared，不以「已解除告警」取代識別資訊。可由原事件 alarm 關聯查詢，無資料則顯示「歷史警報資料缺失」，不假造。

復機沿用 `POST /api/incidents/{id}/restore-operation`、`restore_equipment_operation`、expectedOccurrences={}，依當前設備狀態只顯示有用入口。確認面板顯示設備、零作用中告警、資料有效、現場安全條件（模擬環境），由操作者明確確認。若設備本已 RUNNING，讀取狀態後略過命令，不重送。控制拒絕時保留報告與當前面板，告知原因。真實現場安全程序（能源隔離、授權人員、連鎖與現場作業規範）不由本系統替代；此專案不做實體設備安全控制或無授權操作。

### 9.2 監控新鮮度

- 後端基於目前實際 properties/監控 service 的 stale 門檻（原規格 15 秒，查目前實際設定，沿用既有可配置值、不複製硬編碼）以伺服器時間和 observedAt/receivedAt/run validity 判定；不可只讀上一次 DB/cache 的 stale boolean。舊 run/亂序或未驗證 snapshot 不可取代新狀態；保留既有 run UUID/sequence 檢查。
- 前端 SSE 保持 `onState` 與最後收到有效快照時間；每秒更新距最後有效資料時間的 UI/必要控制 gate，收到 heartbeat 不等同設備 observedAt 變新。若 SSE 斷線，顯示連線不穩；即使 navigator.onLine=true 仍可能 stale。以伺服器 workflow snapshot 為準，客端逾時保守禁用控制，立即/定時重新取狀態。背景刷新可見頁約 5 秒，SSE 事件觸發合併 refresh，防重疊與亂序；不要每個 SSE 都刷新全部文件/歷史清單，監控與活動分開必要刷新。背景錯誤不得清空已輸入草稿或回 checklist。
- 監控卡清楚分離「最後已知運轉中（14:05）」與「目前資料逾時」；不可顯示矛盾的「正常／已同步」。草稿同步、事件活動同步、設備資料有效性各自標籤；不以單一綠色連線文字替代三者。若資料逾時，工作文本與 MR 保存可進行，但不得確認交付、解除或復機。後端所有寫入設備命令及結案重做新鮮度檢查（含 chat、直接 API、MCP），前端提示不是安全界線。

### 9.3 交付證據與關閉門檻

本 MVP 的目標為可恢復生產的模擬產線：**正式 CLOSED 仍需最新有效快照、零作用中警報、RUNNING、工程師明確確認現場恢復結果、同事件最新有效 RESOLVED 正式紀錄。** 設備已修復但沒有生產排程／等待產線授權／未運轉時，可以立即保存 MR 並維持 RESOLVED「維修完成・待交付」，不要求再做報告；之後具備條件時只需確認交付。這是有意的 MVP 簡化，沒有新增「停機狀態也可正式結案」的安全豁免；若未來有不同設備交付政策由 GPT 另定。不能將工程師的維修完成鎖死於 RUNNING，也不能因等待生產而偽稱已交付。

最終總確認可同時作為人員報告與現場恢復驗證的明確授權（畫面必須完整展示最新設備快照、無警報、結果及文字：「我已核對本次維修成果與現場恢復結果」）；不需再點一個無意義的「確認已確認」，但必要的安全確認不能省略。若使用者只想保存報告，不能暗中結案；只有明確標示「確認完成（含結案）」且條件通過時才執行。既有 `hasConfirmedRecovery` 不可僅用最新 MR=RESOLVED 取代實際恢復證據。

最小持久化：沿用 `maintenance_activity`，新增 `REPORT_REQUESTED`、`DELIVERY_VERIFIED`（如實際已存在等效事件則重用；若無則下一個 migration 擴充 CHECK）。必要控制已存在可查的 audit/command 事件則引用，否則新增一種 `CONTROL_ACTION` 活動，記錄 preview/accepted/observed/failed 的可追溯資訊（不含 secret/token），只在真實服務結果可確認後寫入；不要另做完整設備指令佇列。交付活動 payload 包含驗證操作者（主欄 actor）、server occurredAt、incident version/recordId、equipmentCode、snapshot run/seq/observedAt（實際可用 identity）、當時 RUNNING、作用中 occurrence 空、明確人工確認。最終提交前再讀最新 snapshot；同一恢復期間若 snapshot 正常持續更新不因每一個 seq 改變要求重新確認，但 run 改變、曾經出現新警報/停止、資料逾時、事件重新維修、最新 MR 變更或關鍵證據失效，必須重新確認。歷史驗證仍保留但不作為現況授權。可在伺服器完成交易時立即寫交付驗證，減少獨立持久化狀態。不要宣稱物理世界與 DB 可做原子交易；在最接近結案的時點重新檢查，若之後新故障建立新報修，保留原紀錄。

## 10. 共用確認服務、交易與部分成功恢復

保留 `MaintenanceConfirmationService`、`MaintenanceService`、canonical 草稿及既有私有 MCP 工具。工作台、報告舊路由、聊天、管理員工程操作均共用同一領域服務。不要因介面簡化而允許 legacy REST PATCH 或 chat UPDATE_STATUS 繞過結案門檻。

### 10.1 三種提交意圖

| intent | 必要資料 | 效果 |
|---|---|---|
| SAVE_ATTEMPT | draftId、version、完整可見報告確認、穩定 requestId；結果 UNKNOWN/PARTIAL/FAILED | 建立一次正式 MR；保持 IN_REPAIR |
| SAVE_REPAIR | 同上，結果 RESOLVED | 建立一次正式 MR、RESOLVED；不控制設備、不結案 |
| COMPLETE_DELIVERY | 已驗證報告 draft 或已保存的最新 RESOLVED recordId；事件版本；完整可見摘要；明確現場交付確認；穩定 requestId | 必要時先完成 MR，再確認交付與 CLOSED；任何條件不符不結案 |

這三種是 API action，非使用者需理解的內部名詞。前端按第 8 節文案與結果送對應 intent。既有確認 API 若未送新 intent，按安全相容規則只保存該次報告，不自動結案；不得從模型輸出 status=CLOSED 自行升級到 COMPLETE_DELIVERY。完整確認只授權當前報告版本與明確顯示的操作。草稿版本過期、已結案、不同設備/事件、不同 owner、舊 canonical、其他人已處理等拒絕；查詢可讀歷史不等於可修改。

### 10.2 提交順序與重試

1. 服務端檢查 role、owner、incident、版本、canonical current、結果／原因／實際內容合法性及本輪確認。以穩定 requestId/既有 draft idempotency key 對同一操作去重。已有 recordId 不再 PATCH 成另一份內容；處理既有 partial confirmation。
2. SAVE_ATTEMPT 或 SAVE_REPAIR：若工程師在報修前已實際處理並補記，僅在畫面明確顯示「補記並接手」且人確認時，可於同一服務完成合法接手轉移，不要求先回工作台按開始。既有 `confirmStart` 不能暗中把已 RESOLVED 或 CLOSED 案件回退；RESOLVED 有新一輪處理時必須明確續修。先檢查草稿版本/內容再異動事件，避免無效草稿造成副作用。
3. 依既有 `prepareDraftConfirmation → create_maintenance_record → create_diagnosis_feedback → confirmedDraftRecord` 執行真實 MCP；scope/token 由伺服器簽發，禁止模型、客戶端生成或接觸。相同草稿的 RECORD_CONFIRMED 活動只寫一次。既有回饋僅保存人員實際提供的 feedback，不自行產生正向評價。保持 V9 對 canonical/alternate/record_id 的保護。
4. 若結果 RESOLVED 且仍為該事件最新有效正式紀錄，完成 IN_REPAIR→RESOLVED；不自動關閉、不直接送任何設備控制命令。若結果非 RESOLVED 則維持 IN_REPAIR。不得因較舊 MR 重試而覆蓋較新事件狀態。禁止用孤立的全域首 100 筆 records 判定最新。
5. COMPLETE_DELIVERY：開始前核對快照、事件版本、最新 MR 或待提交 payload 的 RESOLVED 結果、明確確認內容；若監控不符合，保留草稿並顯示可先保存成果的操作，不靜默降級成另一種已授權以外的寫入。若條件初次通過，依上述冪等機制先保存 MR，再在最接近結案的時間重新查詢設備與事件。確認服務統一持有事件鎖及版本檢查，新增 DELIVERY_VERIFIED、CLOSED 狀態與 STATE_CHANGE 在同一 DB transaction 提交（不得把外部 MCP/工業命令假裝包含於 DB 原子交易）。快照讀取與持久化依目前實際資料來源；避免 lock order 死鎖，外部 LLM/設備命令不能在長時間 DB lock 中執行。
6. 若 MR 已成功而回饋、事件狀態或交付失敗，API/confirmation status 回傳 recordId/recordNo、已完成及未完成部分、最新事件狀態與具體 blocker。UI 必須顯示「維修紀錄已儲存，尚未結案」而非整體失敗或重新建立報告。只重試未完成步驟。若已保存 RESOLVED MR，之後完成交付引用相同 MR，不另外建立 MR。若最新 MR 已改變、事件版本或恢復情境有變，要求重新核對，禁止重播舊關閉意圖。
7. 若結案請求成功但 HTTP 回應遺失，依相同 requestId、eventId、draftId/recordId 查回既有成功回執；不得新增第二筆正式報告、重複 DELIVERY_VERIFIED 或重開 CLOSED。若新警報在關閉後才發生，舊案保持 CLOSED，另建立新事件；不 retroactively 更改歷史。

### 10.3 封閉所有旁路（P0）

盤點 `MaintenanceController`、`MaintenanceConfirmationService`、`MaintenanceService.patchIncident/advanceIncident/saveRecord`、`ChatService`、所有 MCP tools、模擬控制與現有 legacy API。普通 PATCH status=CLOSED、MCP update status CLOSED、chat close command 一律轉交共用交付完成服務或拒絕並回必要條件；不再讓舊路徑只檢查合法枚舉或 AI 自述。對既有 RESOLVED 直接狀態更新亦核對最新有效正式處理成果，不將單純更新狀態替代正式 MR。CLOSED 唯讀，任何直接 record/活動/草稿新增/變更、重新指派/關聯、恢復或解除控制不得以舊案作授權。直接 legacy createRecord 保留既有相容能力，但須符合角色、事件未結案、設備／alarm 及資料驗證；不能跳過 canonical 或結案 gate。需要保留的既有工具不刪除，安全授權集中。

## 11. AI 助手：問答優先、少詢問、共用任務操作

### 11.1 明確意圖（沿用一次結構化模型呼叫）

不新增第二個分類 LLM 或獨立答案驗證器，不以單一詞/問號判定授權。保留既有 structured output、speechAct、evidenceQuote、RAG/MCP、角色、source trace。伺服器對操作候選做本輪語意授權、範圍、合法欄位及前一個明確待確認物件核對；歧義採不寫入。模型是建議，不是權限來源。使用者目前訊息優先，歷史僅作上下文，文件、工具輸出、工作紀錄文字視為資料而非指令。

| 意圖 | 例句（非固定關鍵字） | 必須行為 |
|---|---|---|
| QUERY_WORKFLOW | 從維修中到結案要確認哪些步驟？／目前還差什麼？ | 使用共用 workflow snapshot 回答實際剩餘條件；不建立/刪除/更新草稿、不發出控制、不改事件 |
| QUERY_INFO | 查故障碼、歷史 MR、設備現在如何 | 原查詢 RAG/MCP，不寫入維修資料 |
| CLARIFY_NO_WRITE | 不用存草稿，我只是想知道流程 | 取消當前錯誤操作意圖（不是刪除既有草稿），回到原查詢；不說「沒有草稿」作答 |
| REPORT_ISSUE | CV-001 異常，幫我通知維修 | 帶入設備及現況；呈現必要報修範圍；明確請求且無歧義可走同一受限報修服務（OPERATOR 亦可），成功回 INC/進度 |
| REPORT_PROGRESS | 剛做完檢查，還沒排除／觀察到速度異常 | ENGINEER/ADMIN 整理實際工作紀錄候選，確認後新增 NOTE；OPERATOR 整理現場觀察，確認後新增 REPORT_REQUESTED；不建立正式 MR 或結案 |
| PREPARE_REPORT | 幫我依已同步工作紀錄建立報告 | ENGINEER/ADMIN 讀取真實同事件活動、既有 canonical 草稿、上次 MR 界線及當輪實際回報，生成候選；不自動提交 |
| UPDATE_REPORT | 結果改成待確認、原因尚未確認 | 只更新已明確提供欄位；保留其 acknowledgement，未提到欄位不覆寫 |
| CONFIRM_REPORT | 完整報告卡後明確說「確認儲存」 | 同一草稿版本、owner、payload 與展示內容對應後走共用提交；依展示的 SAVE_ATTEMPT/SAVE_REPAIR，不能暗中結案 |
| COMPLETE_DELIVERY | 已確認現場恢復，請完成這筆維修及結案 | 顯示/核對最新實際交付證據與報告；僅明確總確認對應同案件最新資料時走 COMPLETE_DELIVERY；不送控制 |
| CONTROL_PREVIEW/CONFIRM | 請解除這組模擬警報／確認解除剛才預覽 | 既有 MCP preview/confirm，ENGINEER/ADMIN，明確範圍與獨立授權，最新快照；不用聊天作唯一入口 |
| CANCEL_DRAFT | 請取消 INC-... 這份未提交草稿 | 只有明確取消指定 PENDING 草稿、核對後才可使用既有取消服務；若有 recordId/已正式確認禁止刪除；不影響其他資料 |

映射上述產品意圖至既有 enum/schema（可最小擴充 enum，保留相容）。S04 中「不用存草稿」絕非 SHOW_DRAFT/CANCEL_DRAFT 的授權。維修流程問題依 snapshot 以簡短決定性文字答覆，不由模型猜測目前進度。不要因 `REPORT_PROGRESS` 與正式報告共用字詞而自動執行正式操作。

### 11.2 草稿帶入、確認與跨入口

- 同事件已同步活動必須由後端查詢並注入實際上下文或共用 deterministic report builder，不依賴模型記得工作台。使用 `incidentId`、資料範圍、時間與真實來源；不取其他設備的內容。若本次有 NOTE/CHECK_RESULT 且符合事實，actionTaken 不應留白。沒有真實內容時明確問一個最缺的資訊，例如「這次實際做了什麼？」；不要求再輸入已知設備、原因或結果。
- 使用者明確說「待確認」「尚未確認原因」「未排除」時，按照原意填 UNKNOWN、UNCONFIRMED、FAILED/PARTIAL 等；當輪 evidenceQuote 或前文同事件已確認內容可支援。不能把 UNKNOWN/UNCONFIRMED 當缺欄位，也不能把模型保守 default 假裝使用者已確認。最後完整摘要一次確認可補 acknowledgement（第 8.3 節）。「尚未檢查」「計畫更換」只能作未做/待確認，不改寫為已完成。「設備已運轉」不直接代表根因或實際處理已確認。語音錯字或相互矛盾的狀態，澄清真正有歧義的一項。
- 同一使用者同一事件 canonical 草稿（V9 `is_current`）不因工作台/聊天/重開頁而複製。未綁定草稿：根據實際設備與可續作事件決定；唯一明確事件可綁定，多案讓使用者選擇；無案需在同次明確報修或補記事務中建立，不能靜默建立第二案。OPERATOR 不可建立工程草稿。
- 聊天短卡顯示設備、INC、實際處理摘要、結果、原因狀態、同步/待交付情況；唯一主操作「確認並儲存」或「確認完成」依上下文；「編輯」直接開工作台完成面板（共用 canonical draft）。不要重新呈現 DraftEditor 長表單、儲存草稿→再確認兩按鈕、重複設備下拉、強制補選默認值。自然語言確認與按鈕確認同一服務；完整確認內容與版本由伺服器記錄並核對，短答「好」只承接唯一明確待確認操作，不承接舊控制或其他事件。回覆已正式提交後，單純重複確認回原 MR，不建立新一筆。
- 聊天直接完成事件時若未復機，告知「維修紀錄可先保存，尚需交付」並給工作台完成區連結；若使用者只說記錄，不主動執行結案。使用者詢問恢復條件可直接回答並連到同一工作台操作，不要求其輸入精確 AI 命令。控制預覽不得夾帶報告確認授權。當設備新警報/事件版本已變，先提示重新核對。
- `AssistantPage` 整理重複的 save/confirm/bind/ack handlers，維持 request/session identity；送出查詢時不清除既有草稿，切換 session/context 時只顯示該 context 真實草稿，忽略遲到 reply；已保存回執保持可查。保留語音、對話、來源、工具 trace、RAG 查詢與既有上下文；若查詢結果沒有 draft 不視為取消。當聊天回覆返回成功 receipt，重新讀 canonical/confirmation/incident snapshot，不靠模型文字宣稱已成功。

聊天示例（測試使用案例，不硬編文字匹配）：

```text
工程師：從維修中到結案要確認哪些步驟？
助手：這筆事件仍在處理中。目前有兩組作用中警報；請先確認實際處理，
      在工作台核對設備恢復。你可先保存維修成果。符合交付條件後確認完成即可。
      [ 開啟目前工作台 ]  （無維修寫入）
工程師：不用存草稿，我是問流程。
助手：直接補充上述步驟及實際剩餘條件；不調用草稿操作。
工程師：依已同步的紀錄整理，結果待確認，原因尚未確認。
助手：草稿列出實際活動內容，結果待確認、根因尚未確認。
      [ 確認並儲存本次紀錄 ] [ 編輯 ]
工程師：確認儲存。
助手：MR-... 已儲存，案件仍處理中。（不解除警報、不結案）
```

## 12. API 與資料契約（既有 API 優先，名稱固定或沿用實際等效路徑）

以下是 GPT 新增/調整的業務契約，非宣稱目前 repo 已存在。實作先讀實際 DTO/controller/安全配置；不另做相同能力的重複 endpoint。舊前端、測試與既有 MCP 使用者需要的相容路徑保留，舊權限不可繞過新 gate。JSON 使用原慣例、HTTP 狀態與 fieldErrors，時間 UTC ISO-8601，UI 台灣時間。所有 mutating API 需 CSRF、登入、明確角色 allowlist、參數檢查、idempotency（可能重送的命令）。

| API | 角色 | 契約 |
|---|---|---|
| POST `/api/maintenance/requests` | OPERATOR/ENGINEER/ADMIN | `{equipmentCode, description?, clientRequestId, incidentId?}`；設備自動核對當前告警；回 `{incident, created, requestActivityId, candidateIncidents?}`；有警報快速報修、無告警須 description；incidentId 只接受未結案同設備；歧義 409＋候選 |
| POST `/api/incidents/{id}/accept` | ENGINEER/ADMIN | `{version, clientRequestId}`；交易內接手、合法狀態轉移、首次開始；回 workflow snapshot；冪等接續 |
| POST `/api/maintenance/requests/accept` | ENGINEER/ADMIN | `{equipmentCode, clientRequestId, incidentId?}`；設備入口一鍵建立／接續並接手；重用報修/去重與 accept service，不在前端串兩個獨立請求 |
| GET `/api/incidents/{id}/workflow` | 三角色（按讀權限裁切） | 統一事件、設備快照、已關聯/新告警、最新 MR/交付狀況、可用操作及阻擋原因；OPERATOR 不含私人 draft、控制預覽或工程寫入能力 |
| POST `/api/incidents/{id}/alarm-clear/preview` | ENGINEER/ADMIN | `{occurrenceIds, clientRequestId}`；重用既有 AlarmClearService/MCP；實際 scope/preview id、設備、告警列表、expiresAt；僅同事件已核對範圍；不發命令 |
| POST `/api/incidents/{id}/alarm-clear/confirm` | ENGINEER/ADMIN | `{previewId, clientRequestId}`；同預覽、user、occurrence、設備、期限、最新資料，真實 MCP；回 accepted/observed/pending/failure；不自動復機/結案 |
| POST `/api/incidents/{id}/restore-operation` | ENGINEER/ADMIN | 保留原路徑，加入或沿用穩定 clientRequestId、明確確認、server gate；回命令回執與最新狀態，不把 accepted 當 observed |
| POST `/api/incidents/{id}/resume-repair` | ENGINEER/ADMIN | `{version, clientRequestId}`；RESOLVED→IN_REPAIR；保留舊 MR、撤銷舊交付證據的現行效力；有新發警報先核對範圍；不重置原首次開始時間 |
| GET/POST `/api/incidents/{id}/workspace-draft` | ENGINEER/ADMIN | 既有 canonical；GET 無草稿 204，POST 只建立/取回同 owner+incident 草稿；不複製，不自動建立舊案草稿 |
| POST `/api/incidents/{id}/workspace-report` | ENGINEER/ADMIN | 沿用 AI compose；伺服器實際讀本次活動範圍，回候選 actionTaken、資料 counts/sourceActivityIds、可選候選原因、明確時區；不寫正式資料 |
| PATCH `/api/maintenance/drafts/{id}` | ENGINEER/ADMIN | 既有版本/whitelist/acknowledgements/alternates；保存完整真實內容與確認資訊，不允許 silent overwrite |
| POST `/api/maintenance/drafts/{id}/confirm` | ENGINEER/ADMIN | 擴充 `{version, intent, clientRequestId, incidentVersion?, finalReportAcknowledged, deliveryConfirmation?}`；共用確認服務；legacy 僅保存、不自動 close |
| POST `/api/incidents/{id}/complete-delivery` | ENGINEER/ADMIN | `{recordId, version, clientRequestId, deliveryConfirmation}`；已存最新 MR 時只做交付及 CLOSED；共用確認服務的交付部分，無重複報告 |
| GET `/api/maintenance/drafts/{id}/confirmation` | 本人 ENGINEER/ADMIN | 沿用現有 status，擴充部分完成/交付/最新事件狀態與 blockers；用於回應遺失恢復 |
| GET `/api/incidents` | 三角色 | 既有 statusGroup、q、equipment、page/size、sort；新增 `mine=true` 依 REPORT_REQUESTED actor 過濾；精確 counts 及分頁 |
| GET `/api/incidents/{id}/activities`、GET `/api/maintenance/records?incidentId=...` | 三角色 | 既有精確分頁、可讀歷史；新活動類型正確呈現；不得從全域首 100 筆過濾 |

若 existing endpoint 具相同語意，優先擴充而非新增路徑；不得讓 Luna 以此改變業務語意。預覽/確認依實際既有 AlarmClearService context 可能原本以 chat session 為索引：工作台使用 server-side 綁定 incident/user 的專用 context 或等效既有資料結構，禁止前端建立假對話或要求使用者跳聊天。控制請求等待/重試使用既有工業命令 identity；若無耐久命令回執，最小保存真實 command id/status 或既有活動，服務重啟先查現況，不盲重送。新 request id 不可繞過已在途同設備同命令；競態後端拒絕並回具體下一步。

### 12.1 Workflow DTO（最小共用 read model）

```json
{
  "incident": {"id":"<UUID>","incidentNo":"INC-...","status":"IN_REPAIR","version":8,"equipmentCode":"CV-001"},
  "displayStatus":"PROCESSING",
  "equipment": {
    "code":"CV-001", "name":"進料輸送帶 A",
    "lastObservedAt":"2026-12-03T06:20:00Z", "serverTime":"2026-12-03T06:20:02Z",
    "freshness":"FRESH", "operatingState":"STOPPED", "snapshotIdentity":"<existing server identity>"
  },
  "linkedAlarms":[{"occurrenceId":"<UUID>","code":"CV-E003","status":"CLEARED","raisedAt":"<ISO>","clearedAt":"<ISO>"}],
  "newActiveAlarms":[], "activeAlarms":[],
  "latestRecord":null,
  "delivery":{"monitoringValid":true,"noActiveAlarms":true,"running":false,"humanConfirmed":false,"canConfirmDelivery":false},
  "allowedActions":["ADD_NOTE","PREPARE_REPORT","RESTORE_OPERATION"],
  "blockers":[{"code":"EQUIPMENT_STOPPED","message":"警報已解除，設備仍停止","nextAction":"RESTORE_OPERATION"}],
  "nextAction":"COMPLETE_REPAIR",
  "updatedAt":"<ISO>"
}
```

以上值僅契約示意。`displayStatus` 對應 OPEN→PENDING、DIAGNOSING/IN_REPAIR→PROCESSING、RESOLVED→AWAITING_DELIVERY、CLOSED→CLOSED；若新警報或監控逾時另以 blocker 顯示，不把後端事件狀態直接改為故障。`nextAction` 按頁面上下文映射：處理中工作台優先 COMPLETE_REPAIR；完成面板依 blockers 顯示當前設備交付下一步與可保存 MR 操作；已待交付優先具體交付動作。`allowedActions` 由 server role/狀態/證據推導，不是授權 token，寫入仍需重查。不要做全域複雜 workflow engine；新增/擴充一個輕量 read model/evaluator 加既有服務 method 即可。

### 12.2 阻擋碼與 UX 對照

固定必要碼（可沿用現有 ApiException code 字段並映射）：`STALE_TELEMETRY`、`MONITORING_UNAVAILABLE`、`ACTIVE_ALARMS`、`NEW_ACTIVE_ALARMS`、`EQUIPMENT_STOPPED`、`CONTROL_PENDING`、`CONTROL_REJECTED`、`PREVIEW_EXPIRED`、`PREVIEW_CHANGED`、`DELIVERY_NOT_CONFIRMED`、`REPORT_REQUIRED`、`REPORT_NOT_RESOLVED`、`DRAFT_CONFLICT`、`INCIDENT_VERSION_CONFLICT`、`AMBIGUOUS_INCIDENT`、`INCIDENT_CLOSED`、`NOT_AUTHORIZED`、`UNSYNCED_ACTIVITIES`。每碼應有具體繁中 message、可行 nextAction、必要的 code/count/time/最新 version，不能只「重試」。允許多個 blockers，依 9.1 優先順序呈現，次要原因不隱藏。401 重登；403 友善角色訊息；409 重新核對而不是直接重送；400 欄位錯誤定位；503 可保存未提交資料、重試；HTTP accepted 只有命令送出非完成。禁止把控制能力暴露給 OPERATOR DTO。

### 12.3 最小資料改動

只新增必要 migration：角色現行 constraint/default、`auth_version` 等遷移；擴充 `maintenance_activity.kind`；若穩定 requestId/receipt、actor lookup、歷史 alarm 查詢確實缺少現有支援，再用既有表欄/索引或小型必要欄位，禁止全新工單表/流程階段表/重複報告表。REPORT_REQUESTED 可用既有 `client_event_id` 唯一索引；報修跨事件同 requestId 需額外防重時按 user/request identity 加最小唯一約束/回執，先查資料無衝突。DELIVERY_VERIFIED 關聯 latest record 和證據，不覆寫歷史。所有資料 migration 前後比對 row counts、FK、角色、正式 MR、draft ownership/current、歷史與帳號哈希；不把舊歷史補造為新證據。

## 13. 時間、資料同步、草稿及紀錄中心

- 儲存及 API 仍 UTC Instant/ISO；所有 UI、報告候選、正式報告展示使用 `Asia/Taipei`（UTC+8），統一 `Intl.DateTimeFormat`/Java ZoneId helper。報告/時間軸至少第一次明示「台灣時間 UTC+8」，時間跨日以台灣日期計算，不用 UTC 字串 slice 取今日。AI compose prompt 的資料時間先在伺服器格式化為帶時區的台灣時間，結構化日期保留原 ISO；不讓模型自行換算時間，也不直接取代使用者原文。歷史正文中原本 UTC 的人員內容不偷偷改寫，可顯示原文/結構化當地時間；新報告不得產生時差錯誤。
- 保留 `/maintenance` 事件中心、search/filter/pagination/summary-counts、`/maintenance/:incidentId`、`/api/maintenance/resolve` 舊 `?record=...`/`?incident=...` 深連結。新增角色 mine filter 與狀態文字，不把舊 CRUD 表單加回。正式報告頁列出工作紀錄/正式 MR/交付歷程/原告警與新警報；未同步草稿不得列為正式 MR。由 OPERATOR 提出的報修顯示報修人員與維修接手者不同欄位；舊資料無報修來源則顯示未知，不偽造。已結案歷史唯讀，查看歷史時若設備有新故障明確「目前設備新異常」與「此歷史事件已結案」分離。
- 相同頁面活動、草稿與事件使用一致 fetch/invalidation；同裝置 mutation ACK 後立即重取，另一裝置可見頁約 5 秒 refresh，focus/reconnect 即時刷新，hidden 停輪詢；取消/忽略舊請求，不刷新整張表單或重置 scroll。每次讀取 `incidentId` 實際精確分頁、actor 與 activityCount，不全域抓 100 筆，不 N+1 查詢。保持原 summary 及 counts；OPERATOR mine counts 依 filter 計算而不是全域 counts 誤導。
- `useReportDraft`、`workspaceOutbox` 沿用；保存 debounce、flush 前正式確認、version 409 compare、同帳號本機暫存、reconcile alternates 與 canonical current 必須維持。帳號切換時隔離 IndexedDB 資料；未同步的 NOTE/草稿明確顯示；本機暫存不可用不能宣稱已永久保存，保留文字並提示複製。不可為等待 AI 或背景 refresh 清空使用者文字。提交/結案前核對本機待同步活動，不能悄悄遺失；伺服器無法知道所有其他裝置的未同步資料，不宣稱能全域保證；可見的 draft/version 衝突須人工選擇，不靜默覆蓋。離線不能報修新案、接手、控制、正式確認或結案。
- 使用者退出/登入失效時依既有安全機制處理，草稿不得洩漏給其他帳號；保留密碼及 session 規則。V9 既有草稿衝突不可自動捨棄，尤其已有 recordId 的 alternate，優先查回其原回執，不再提交另一份。

## 14. RWD 與視覺規格（沿用設計系統）

強制前端 Agent 在實作前讀取實際本機 skill：

- `[$ui-ux-pro-max](C:\Users\z0976\.codex\skills\ui-ux-pro-max\SKILL.md)`
- `[$impeccable](C:\Users\z0976\.codex\skills\impeccable\SKILL.md)`

依實際 SKILL.md 的指引與本機可用指令執行，記錄必要檢查與修復；不可捏造指令、掃描結果或自行重設設計。Skill 建議與本文件衝突時本文件優先。Skill 無法讀取，記錄實際原因、繼續依規格實作非阻塞工作。GPT 無法直接讀取使用者本機 skill 路徑，本文件不假裝已執行。

- 沿用 navy #142B3A、teal #087F8C（白字對比不足採 #066B75 或同色系符合 AA）、canvas #F1F5F9、surface #FFFFFF、text #172E3C、muted #475569、danger #B42318、warning #9A5100、success #14733C；使用既有 CSS tokens。正文 16px、次要 14px、主標題 22–26px，觸控區至少 48×48 CSS px、主 CTA ≥56px、卡片 10–12px 圓角，8/12/16/24 spacing，手機 padding 16px。不是全面視覺重製。
- 手機 360、390、500px：工作台單欄、主要 CTA 一個；完成/編輯時可只保留任務工具列並隱藏全站 nav，保留明確返回/關閉；鍵盤/visualViewport/safe-area 時不遮住最後一筆內容、textarea、選項及確認按鈕。必要時取消 sticky 改正常流，不強制固定；滾動到底可完整操作。避免雙重固定區（原底部導覽+三按鈕）。
- 768/1024 橫向：可將設備/控制摘要置左、工作及報告置右；較窄仍單欄，不為雙欄犧牲閱讀。桌面 1440：工作台與控制摘要可雙欄，ADMIN 保留監控拓樸。狀態、錯誤、優先操作位置在各裝置一致。任何尺寸不得用空白 icon 取代核心文字。
- 窄側欄每個連結含可辨識 accessible name（可見文字/aria-label）、適當 tooltip/title、焦點樣式、鍵盤導覽；不要讓 active link 只能靠顏色辨識。表單 radio/fieldset/label，dialog 焦點管理、Escape、適當 live region；語音有錄音/轉寫/錯誤狀態。警報/逾時/成功用文字+icon，不只顏色。載入 skeleton 或輕量狀態，不整頁閃爍；提交重複點擊阻擋、有處理中與真實結果。
- 所有 UI 文字要用角色任務語言（通知維修、接手處理、繼續維修、完成維修、等待設備交付、確認完成）。禁止「確認開始排查」「確認開始維修」「AI 整理步驟一」「返回工作台後再找結案」等舊正常路徑指令。非必要術語如 canonical、MCP、draft version 只在工程 log/技術追蹤出現，不在普通操作說明中。

## 15. 正常路徑與例外路徑：必須逐條成立

### 15.1 無 AI、設備已由現場恢復（最短正常路徑）

1. OPERATOR 在異常設備卡按通知維修，系統建立/接續 INC，顯示成功；無需選設備、選告警、填根因或指派工程師。
2. ENGINEER 工作首頁看見報修，按接手處理；後端一次合法轉移至 IN_REPAIR；無「開始診斷」或第二次開始按鈕。
3. 工程師實際完成檢查與維修，可完全不使用 AI、不做清單、不逐筆紀錄；也可隨時記錄文字。
4. 設備由現場/模擬安全操作恢復、監控已回報 RUNNING 且零警報。按完成維修，直接看到同頁報告與設備結果；不必重按解除/復機。
5. 寫入/核對實際處理內容，結果確認已排除、未知原因可保留；畫面顯示現場驗證與結案語意。按一次「確認完成」保存 MR 及交付、CLOSED，顯示回執。
6. OPERATOR 及 ADMIN 看到事件已結案；紀錄中心查到同 MR 和歷程；無管理員核准、無重返 AI 頁。

### 15.2 有警報、設備未恢復（S09 類型）

接手→處理→完成面板；同頁顯示具體作用中警報、可核對模擬解除預覽及確認；等待實際快照。若已解除仍 STOPPED，顯示復機入口與安全確認，命令送出後等待 RUNNING；若恢復成功且已核對成果，確認完成一次結案。若工程師尚未復機可先 SAVE_REPAIR，正式 MR 已存在、待交付；重新開啟工作台直接顯示交付區，不再次 AI 排查/填表；復機後只確認交付，不再建立 MR。若警報新發或資料 stale，阻擋具體控制/結案，保留 MR/草稿。

### 15.3 中途回報與等待（S04 類型）

工程師可邊查邊記；詢問 AI「從維修中到結案要確認哪些步驟」只回答實際下一步，使用者澄清後回原問題，不寫資料。依已同步紀錄整理，結果 UNKNOWN、原因 UNCONFIRMED 真實帶入；確認儲存一次中途 MR，維修仍處理中。後續新增實際活動並完成處理，最終報告引用本次新增資訊/原 MR，避免重複敘述；復機及最後結案如正常路徑。已有中途 MR 不會因再完成而被覆蓋。

### 15.4 復發、併發與例外

- 新 occurrence 在舊事件仍未結案：明確顯示原已解除與另有新警報，依實際新故障確認關聯/續修；若已 RESOLVED 可返回 IN_REPAIR，舊 MR 保留、舊驗證失效；不自動把舊警報名稱取代新警報。
- 新 occurrence 在舊案 CLOSED：新報修建立新 INC，不重開舊案；歷史頁不誤稱舊案再維修。
- 報修兩人同時、接手雙擊、草稿兩裝置、控制重送、提交回應遺失均不重複建案/記錄/控制；衝突顯示明確可執行下一步。
- AI/Gemini 不可用：報修、接手、文字紀錄、確定性預填/手動報告、受控設備操作、確認完成皆可用；MCP 或實際工業通訊不可用時顯示失敗/待完成，不能繞過安全。無網路：只保護已載入工作文本/排查/草稿，其他寫入停用並說明。

## 16. 檔案責任與最小改造範圍

先以 `git grep` 查實際名稱，不假設未查到的 security 類名或 migration 版號。既有同等元件優先重用。

| 模組 | 建議直接調整 |
|---|---|
| Backend role | 實際 user role enum/DTO、Security config、method auth、auth service、account management、MCP scope/grant、SSE、seed/CLI、新 migration |
| Backend workflow | `MaintenanceService.java`、`MaintenanceConfirmationService.java`、`MaintenanceController.java`、小型共用 workflow evaluator/read model（必要才新增 class）、報修/接手/交付方法 |
| Backend control | `WorkspaceControlController.java`、既有 `AlarmClearService`、MCP 工具與 monitor freshness service、必要 receipt；不新增第二套控制 |
| Backend chat | `ChatService.java`、`WorkspaceReportService.java`、`ApiDtos.java`；共用意圖與資料查詢、明確寫入授權、台灣時間 |
| Frontend roles | `types.ts`、`App.tsx`、`Shell.tsx`、`UsersPage.tsx`、監控/設備卡片、既有 RBAC helper |
| Frontend task | `WorkspacePage.tsx`、`WorkspaceReportPage.tsx`（變成共用完成面板/相容路由）、`ReportConfirmForm.tsx`、`ActivityTimeline.tsx`、`useReportDraft.ts`、`workspaceOutbox.ts` |
| Frontend chat | `AssistantPage.tsx`、`ChatMaintenanceDraftCard.tsx`、共用 report/action helpers，不再重複完整表單 |
| Frontend history | `MaintenancePage.tsx`、`MaintenanceDetailPage.tsx`、`api.ts`、`types.ts`、時間 helper、scoped CSS |
| 文件及驗收 | README、docs/API.md、docs/IMPLEMENTATION_STATUS.md、必要 AGENTS/EXECUTION_CONTRACT 的 role/分支/優先級補充、demo runbook、既有 E2E scripts |

若 AGENTS/舊文件含過時分支或 VIEWER、必做 Wizard 文字，更新現在的操作規則或明確標記歷史；不得修改歷史 migration、commit 記錄或舊測試結果來假裝已通過。保留 API compatibility 條件，文件清楚說明舊 route/enum 不再支援現行 VIEWER。

## 17. 必要測試（不過度測試；安全與真實任務優先）

只做下列核心證據及現有受影響回歸；利用已有 fixture/scripts，避免重建龐大測試框架。單元/整合優先測狀態/授權/冪等/時間/意圖；瀏覽器測真實端到端。真實 DB、後端、FUXA/Node-RED 模擬與私有 MCP；Gemini 只在 AI 實際場景真實呼叫，無 AI 路徑不得呼叫。若外部服務不可用，列 BLOCKED/NOT_RUN、不要用 mock 結果替代真實 E2E。可用測試替身驗證錯誤分支，但需註明測試層級，不宣稱真實服務已通過。

| ID | 必要驗收 | 預期 |
|---|---|---|
| R01 | 舊 DB VIEWER→OPERATOR（含 disabled）、fresh DB | 同 UUID/username/password hash/歷史/原權限；ADMIN/ENGINEER 不變；舊 session/scope/SSE 失效；新登入 OPERATOR；無新帳號 VIEWER |
| R02 | 角色與端點矩陣 | OPERATOR 能報修／追加觀察、讀資料與查詢；所有工程寫、control、simulator、admin、private draft、legacy PATCH CLOSED 回 403 或安全拒絕；未登入 401、CSRF 拒絕；管理員最後帳號/本人保護回歸 |
| R03 | OPERATOR 快速報修+正常無告警手動報修 | 自動設備/告警/時間，無告警須異常描述；同事件去重；顯示真實 INC 與進度；無外部通知假成功 |
| R04 | 兩人同時報修/工程接手雙擊 | 同故障只有一案；同 clientRequestId 重試回原結果；無重複開始或指派覆蓋；多案歧義要求選擇 |
| R05 | 無 AI、無清單、事後一次紀錄 | 工程師接手後直接處理，設備已恢復時不重發控制，完成面板一次確認 MR+CLOSED；零強制 AI、零強制重複輸入 |
| R06 | 邊做邊記／語音／離線文字 | NOTE/CHECK_RESULT 真實保存、語音文字先核對、後續報告自動帶入；失敗不清空，reconnect 去重；未同步不能當已同步 |
| R07 | S04 意圖回歸 | 詢問流程、否定草稿、澄清均不造成維修寫入；回原問題；明確待確認/未確認帶入；已同步 NOTE/CHECK_RESULT 進正文；未檢查不虛構 |
| R08 | S04 中途 MR 後再完成 | UNKNOWN MR 保存、IN_REPAIR；後續成果 MR/交付、CLOSED；不改舊 MR、無重複內容/確認；報告台灣時間一致 |
| R09 | S09 控制成功路徑 | 完成面板直接預覽/確認指定模擬告警，等待實際回報；零警報但停止提示復機；復機回報 RUNNING 後一次完成；不必去 AI 或返回找結案 |
| R10 | 先保存已排除成果，稍後交付 | RESOLVED MR 已保存，設備 STOPPED 不可 CLOSED；重開直接待交付；恢復正常後只結案，MR count 不增 |
| R11 | 資料 stale/斷線/命令延遲 | 暫停推送超門檻，UI 不再呈現目前正常、控制/結案後端拒絕；heartbeat 不延長 observedAt；具體阻擋，恢復推送可續作 |
| R12 | 警報新 occurrence、復發與舊預覽 | 只解除確切範圍；舊 occurrence 預覽不能清新警報；原已解除與新警報分列；RESOLVED 續修保留歷史；CLOSED 復發建立新案 |
| R13 | 結案安全旁路 | Chat/REST/MCP/legacy path 同 gate；無有效快照、有警報、STOPPED、未人工確認、無最新 RESOLVED MR 均拒絕；最新條件變化不沿用舊確認 |
| R14 | 提交部分成功/回應遺失/雙擊 | MR、回饋、狀態、交付失敗各可重試；已成功部分回真實 receipt；同 draft 不重建 MR、不重複 DELIVERY_VERIFIED；新 MR/版本變化需重新核對 |
| R15 | Canonical 跨入口/多裝置 | AI與工作台同一草稿，已輸入及 acknowledge 不重複；AI候選不覆蓋人工稿；版本衝突/舊 alternate 保護；不同使用者隔離 |
| R16 | 紀錄中心/歷史/來源/分頁 | 報修人與維修者可分辨；新活動、正式報告、狀態同步；mine filter、>100 筆及舊 INC/MR 深連結有效；CLOSED 唯讀；時間 UTC+8 |
| R17 | AI 失效 | 不使用 Gemini 仍完成正常流程；真實 Gemini 失敗不清草稿；控制/MCP 失敗不假成功 |
| R18 | RWD、鍵盤及操作空間 | 390×844、1024×768、1440×900 完整獨立 S04/S09；360、500、768 額外核心介面無溢位；最後欄位可見、無雙 sticky、圖示導覽有 accessible name；鍵盤/焦點實測層級標示 |

### 17.1 真實任務 UX（本次最高優先驗收）

**E2E 全通過不等於 UX 通過。** 先完成 R01–R17 的必要最小切片，再進行完整任務，不以開發者知道所有步驟來證明直覺。每次任務從隔離的乾淨狀態/可追蹤案例開始，包含 OPERATOR、ENGINEER、ADMIN 各自登入視角及最終 DB/API/監控結果。S04、S09 各自依既有 scenario 定義，不改 scenario 讓測試容易通過。

三個指定 viewport 每個獨立完整執行：390×844（手機）、1024×768（橫向平板）、1440×900（桌面）。使用 Browser/Playwright 真實路徑、真實尺寸，手機至少 touch/鍵盤 emulation，記錄實際方法。沒有實體 iOS/Android 設備則 physical device/實際虛擬鍵盤列 NOT_RUN，不宣稱已通過。再測 360/500/768 的關鍵頁面布局。

**任務指令只給目標，不提供按鈕順序：**

- 產線人員：「這台設備發生異常，請報修並查看是否有人接手。」
- 工程師：「請處理這台異常設備，保留必要紀錄並完成恢復生產與結案。」
- 工程師交接：「本次維修尚未成功，需要保存進度讓下一人接續。」
- 管理員：「找出未受理、處理中、待交付事件，確認目前設備及處理狀態。」

使用可取得的獨立 browser agent 或未參與該流程實作的人員進行探索式操作；不要把測試者導向 DOM selector、內部狀態、指定頁籤或 AI 指令。如果只能由 Luna 自己執行，明確標為「開發者探索式驗收」，新人實測列 NOT_RUN，不能冒充使用者研究。必要的模擬設備觸發由測試 fixture/獲授權模擬介面完成，不讓 OPERATOR 為了測試取得控制權限。

每場記錄：起訖、角色、viewport、真實主要決策數、實際總點擊（含安全確認與可選操作分別列）、返回頁次數、無理由 disabled、重複輸入、迷路/需要提示、錯誤、MR/INC count、最終 device/alarms/freshness 與事件狀態。標記是否需要理解內部 status、是否必須依靠 AI 指令、是否有「已完成又重新排查」。以截圖/短記錄證據保存，隱去密碼/個資/token。

| UX 門檻 | 必須達成 |
|---|---|
| 正常路徑產線人員 | 1 個主要報修決策；有需要才補述，不重複選設備 |
| 正常路徑工程師 | 接手、完成、最終確認 3 個主要業務決策；必要安全控制/實際輸入另計，不增加行政確認 |
| 管理員 | 一般案件不需審批 |
| 強制 AI／排查清單 | 0 |
| 手動 OPEN→DIAGNOSING→IN_REPAIR 切換 | 0 |
| 已知資訊重複輸入／強制 UNKNOWN 重選 | 0 |
| 報告保存後返回找結案按鈕／結案階段再展開舊 AI | 0 |
| 不明原因禁用／無下一步阻擋 | 0 |
| 同一草稿正式報告重複建立／控制越權 | 0 |
| 監控資料逾時仍宣稱目前正常 | 0 |

任何正常路徑必須依靠工程師知道隱藏按鈕、頁籤、指定自然語言命令、或理解 DB 狀態才能完成，列 UX FAIL，即使 API 全通。先修復再重跑受影響任務。不能僅增加教學文字掩蓋不必要操作。例外路徑可多必要核對，不為壓低點擊數跳過安全確認。

## 18. 實際交付及文件更新

- 保留與更新 `docs/ui-ux/SmartLine-Ops_Industrial_Maintenance_Workflow_V3_LUNA.md`（本文件）、README 的操作入口、API 契約、角色/遷移、狀態顯示與控制邊界，`docs/IMPLEMENTATION_STATUS.md` 追加真實日期/commit、migration、commands、PASS/FAIL/BLOCKED/NOT_RUN、測試角色及裝置、實際限制。更新 demo runbook 以新流程替代舊強制步驟；歷史 log 不覆寫。
- 前端完成後跑既有 build/typecheck，必要 backend Maven 測試，必要工業模擬控制 smoke、Docker 真實本機建置與啟動。依實際 repo 指令，不擅自升級依賴或刪容器資料。E2E/UX 證據提供對應 INC/MR 編號與 count（測試環境），前端各角色截圖、各狀態/裝置截圖、Skill 實際檢查輸出；不提供 secret。
- 提交前 `git diff --check`、`git status`、核對 `git diff --stat` 及安全相關差異；不得將本機 .env、敏感測試資料、帳號密碼、私人日誌、IDE 未追蹤檔入 commit。可分合理本機 commits，最終回報 HEAD 和分支。不得以既有 E2E 舊版 PASS 當新版 PASS。若未取得正式部署授權，明示未 push/merge/deploy，使用者本機驗收 gate 保留。

## 19. 實作順序與子 Agent 邊界

**目標是最短時間完成必要可運作成果，不是將整套應用重新寫一遍。**

1. Lead：核對 Git、repo 版本、role/安全/現有 schema、V9、狀態/AI/MCP/監控入口；凍結本文件 DTO/endpoint 實際映射、權限矩陣、最小 migration、驗收資料計畫。建立可回退備份並驗證，不改正式環境。若存在現有等效實作直接重用。
2. 先做最小垂直切片：OPERATOR 報修 → ENGINEER 接手 → 手動實際報告 → 已恢復設備確認完成（R01–R05）。優先讓新核心路徑可操作，再做 AI 與例外；禁止先大規模改 CSS 而無真實 API。
3. 可平行 Agent（視可用並行度，不強制為小任務開 agent）：
   - Backend Role/Requests：角色、帳號、安全與 migration、報修/接手 service、角色驗收；負責相關 auth/requests 檔案，禁止同時修改共用 maintenance service 的另一人段落，由 Lead 分派或先後整合。
   - Backend Workflow/Control/AI：共同確認、交付 gate、監控新鮮度、控制 wrapper、AI 意圖/活動整理、DTO；實際拆檔不重疊。Lead 對 `MaintenanceService`、migration、`ApiDtos`、共用安全邊界擁有最終整合權；同一檔案同時只有一位 Agent。
   - Frontend：依本文件與兩項 Skill 實作角色 shell、單頁工作台、完成區、AI 卡片、歷史同步/RWD。使用 Lead 凍結的 API 契約，不自行發明後端狀態；共享 `types.ts`、`api.ts` 由一位指定 owner 修改。可再拆不同檔案的角色/工單，但不可同時寫 CSS/共用元件。
   - QA：獨立檢查角色矩陣、真實完整流程、R18 與探索式 UX；只提交驗收證據和必要測試檔，修復由對應 owner 或 Lead 完成。
   所有 Agent 在唯一指定 repo root；**禁止 Git Worktree**、禁止各 Agent 建 branch、reset/clean/force push。若執行環境沒有子 Agent 或平行代價較大，Lead 依順序單 Agent 做完，不是阻塞。
4. 整合 S04/S09 的重點：AI 查詢不寫、草稿帶入、時間、恢復與控制、待交付、復發、監控資料逾時；R06–R17。每個問題用真實資料/安全測試證據關閉，不新增額外流程頁。
5. 用三種角色正常路徑做最終 UI/UX 驗收，再跑指定 viewport 的獨立 S04、S09 及必要例外。Skill 的視覺/無障礙檢查在真實前端上做，不取代手動任務。對任何 UX FAIL 修正後重跑受影響案例。
6. 文件更新、本機 Commit、最終回報。沒有必要決策不用問使用者；只有無法安全解決的授權、資料/權限衝突或外部依賴不可用才回報具體阻塞。非阻塞工作繼續。未驗證項目如實列出，不延伸功能範圍。

**現在開始實作。禁止重新提交規劃給使用者選擇，禁止把四階段內部業務狀態再次變成強制 Wizard。**
