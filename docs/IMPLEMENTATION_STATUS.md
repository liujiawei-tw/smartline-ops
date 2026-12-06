# SmartLine-Ops｜實作狀態與驗收紀錄

## 2026-12-05 LLM 主導 RAG／MCP 查詢改版
保留既有 quickRead() 精確唯讀路徑；其餘自然語言查詢由 Gemini 自主選工具及參數，經 JSON TOOL_CALL 有界迴圈執行真實私有 MCP tools/list/call 或本地 search_knowledge；移除固定預取及一般 Java 文字分類。新增 list_maintenance_records、list_alarm_history、get_maintenance_workflow，擴充 list_maintenance_incidents 分頁/總數/條件，修正相似案例 query 搜尋。原 REST 回覆、寫入授權、正式確認、安全及 UI 不變。僅必要靜態與編譯檢查；未做真實模型及 API 運行驗證。詳細規格：[LLM_DRIVEN_MCP_REDESIGN.md](LLM_DRIVEN_MCP_REDESIGN.md)。


## 現場 UX 最新規格（2026-12-05）
本分支依 docs/ui-ux/FIELD_UX_REDESIGN_PLAN.md 執行；新維修不再使用獨立故障原因／已核實原因或原因衍生與確認；舊相容欄位保留，歷史不回寫。AI 整理直接更新同一正文並可復原。完成維修及設備交付就地引導，文字、語音可獨立使用。使用者最新要求只做必要靜態檢查與編譯，不做截圖、錄影、操作計時、逐案例結果表、瀏覽器 E2E 或第五階段驗收；不部署、不改 main。此段優先於舊原因、AI 候選與本輪驗收規定。


## 2026-12-05 合併前狀態（使用者授權整合 main，非驗收通過）

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

- 語音長連線安全及資源收尾：`f59815c`；帳號身分與請求錯誤：`3756728`；AI 草稿／交付指引及 CI 初始化：`f6bf102`；共用服務及 MCP UUID/權限版本：`8760054`；前端逾時／載入競態：`4b020aa`；隔離 CI Linux 文件目錄與 Maven 下載重試：`bf93649`。
- 全站表單設計集中：`af775c3`。正文衍生原因：`b39d9c5`。故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。
- 最新後端 CI：`MaintenanceConfirmationServiceTest.feedbackFailureRetryResumesExistingRecordWithoutReissuingCreate`（預期錯誤與實際 CONFLICT 不符）、`saveAttemptIntentPersistsUnknownResultAndKeepsIncidentInRepair`（CONFLICT）。目前不能將失敗判定為僅測試 fixture 問題。前端獨立 build/test 在該 verify job 未執行至該步驟；瀏覽器 job 已實際啟動 Compose 與 React。
- 真實隔離瀏覽器：種子產線／文件初始化、三角色登入與首頁、1440/1024/390 寬度的指定頁面渲染及無整頁水平溢位、使用者管理／文件搜尋、操作員報修與權限拒絕、工程師正文帶入與原因擷取、手機切換保留正文、無原因獨立輸入與重複確認按鈕，均有 PASS 紀錄。正式維修紀錄 POST confirm 等待回應 30 秒逾時，原因未定位；正式 MR 正文/原因一致性、事件狀態、紀錄詳情等後續斷言未執行，不標 PASS。262 為 log 中 PASS 檢查次數，非 262 個獨立功能。
- FUXA 初始化及實際運作依使用者要求 DEFERRED；真實 Gemini 回答／語音實機、主觀視覺比對、完整 30 題評估、正式 VPS 等未驗證。新 CI 的結果須依對應 SHA 查核，不能沿用舊版成功。此次整合授權不等於正式部署授權，不移除驗收或發布門檻。

---

## 歷史紀錄

## 2026-12-03 維修流程精修（maintenance-workflow-refinement）

- 依完整工作單 `docs/ui-ux/SmartLine-Ops_Maintenance_Workflow_Refinement_LUNA.md` 實作；基準 main/HEAD `1a5caeeb62b56c43a64a51dfb1c0c1e949b876a3`，分支 `feature/maintenance-workflow-refinement`。未使用 Git Worktree；工作單由使用者提供，保留為未追蹤檔案。
- 前端：完成維修事件中心、摘要計數與篩選、事件詳情／活動時間軸、STEP01 整理與 STEP02 確認、聊天草稿卡及明確欄位 ack、草稿版本同步與 IndexedDB outbox、legacy 草稿差異確認／恢復，以及各頁面路由與真實 API 接線。介面沿用既有 SmartLine 樣式與繁體中文。
- 後端：完成事件搜尋／摘要／解析、事件關聯告警與活動分頁、正式紀錄搜尋、canonical 草稿／版本 ack／綁定／舊稿 reconcile、workspace 報告候選及共享可恢復確認 service。確認沿既有 MCP 與 Idempotency 路徑；不自動結案或清除告警。新增 V9 migration。
- PASS：`npm run build`（Vite 8.4.1，721 modules；保留既有 EquipmentPage >500 kB chunk 提醒）；`impeccable detect` 對本次 UI 目標無問題輸出；`git diff --check`。Docker backend package/build PASS（Java 21 / Spring Boot 4.2.0，50 main + 22 test source 編譯，Docker build 明確 `Tests are skipped`）；Docker web build PASS。
- PASS：更新本機 backend 與 web 容器；Flyway V9 成功套用（schema 8 → 9），後續重啟確認 schema 9 up to date。資料庫容器維持 healthy，industrial 容器及其資料未變。更新前已建立及驗證備份 `data/backups/before-maintenance-workflow-v9-20261203T1220.dump`（3,694,968 bytes，pg_restore archive list 可讀）。
- NOT_RUN：Maven Surefire runner 於 Mockito self-attach 警告後停滯，既無 Java 測試程序，也無本輪完整新報告；停止卡住的本機 runner。不可把較早時間戳的既有 Surefire 報告算成本輪結果。Docker build 通過的是 compile/package，不是測試通過。
- NOT_RUN：登入後瀏覽器操作與必要截圖。服務重建後現有 Chrome session 回到 `/login`；已查 README／API 文件，沒有共用或預設帳密，未讀取或修改既有帳號／密碼。等使用者在瀏覽器完成登入後即可續做只讀 UI 流程驗收。
- NOT_RUN：本輪工作單的 30 題整體評估、真實 Gemini 報告整理之模型輸出驗證、VPS／外部部署。未 push、建立 PR 或部署。
- Impeccable CLI 告知目前安裝版本可更新至 v4.7.0；本輪未更新工具。

## 2026-12-03 現場維修分支整合與清理

- 依使用者明確要求，將 `feature/field-maintenance-ux` 的既有提交及本機即時聽寫修正、原型文件搬移一併提交，透過 PR 合併至 main，再清除其他本機與遠端分支。
- 合併前遠端 main 為 `9b86b5c`，功能分支已提交基準 `74985a3`；工作目錄修改先保存為提交，不丟棄資料。推送前機密值比對及 `git diff --check` PASS。
- 本輪不操作容器、資料庫或正式主機；既有測試範圍與 NOT_RUN 維持下方紀錄，CI 實際結果以新提交的 GitHub Actions 為準。

## 2026-12-03 即時聽寫中斷修正與實際串流驗證

- 重現一：相同 Java SDK／模型／設定的 Live setup 回 `Expected HTTP 101 response but was 404`；明確指定 `HttpOptions.apiVersion("v1beta")` 後 `SETUP PASS`。原處理器未指定 Live 端點版本，錯誤只關閉瀏覽器 socket。
- 重現二：獨立驗證帳號登入後經 `localhost:18080` 進同源 WebSocket 回 HTTP 403。Nginx 的 Host 及 X-Forwarded-Host 均須保留 `$http_host`（含連接埠），讓 Spring 重建的來源與瀏覽器 Origin 一致；修正後 `LIVE_EVENT ready`。
- PASS：重建 backend/web 並 `up -d --no-deps`、後端 health UP。以 Windows System.Speech 產生合成英文語音（非真人資料），16kHz mono PCM 經登入 session→Nginx→Spring WebSocket→真實 Gemini，收到多筆非空 interim（3、12、18、30、37、43字）及 final（43字）。兩輪獨立驗證帳號在 finally 停用；不更改現有帳號或警報。
- 這次驗證證明 Live 實際音訊與 interim/final 回傳；使用者麥克風、中文辨識品質與 Android/iPhone 真機仍 NOT_RUN。臨時 Java／Python 重現程式、SDK jar 複本及合成音檔完成後清除。未 push 或正式部署。

## 2026-12-03 即時聽寫預覽未生效追查

- 實測容器 web assets 仍包含「停止後轉成文字」，沒有「即時聽寫中」；Nginx 沒有 Upgrade header。根因為前次只重啟 Docker Desktop，沒有重建載入語音修改。
- 備份本機 DB 至 `data/backups/before-live-preview.dump` 後重建 backend/web；保留工作目錄其他未提交變更，本機載入目前工作目錄版本（包括既有 V8 migration），未更新 industrial、未 push 或正式部署。
- 初次新版啟動 FAIL：Live handler 使用 Jackson 2 ObjectMapper，Spring Boot 4 無對應 bean；改用專案一致的 `tools.jackson.databind.ObjectMapper` 後實際啟動 PASS。修正停止聽寫重複加入整段文字及逐句容量比較。
- PASS：Docker backend/web build、up、Nginx reload；容器 assets 包含即時聽寫字串、Nginx Upgrade header 存在、後端 Started 日誌。打包略過單元測試。真實麥克風與 Gemini interim 端到端仍 NOT_RUN；不可視為已確認模型即時事件正常。

## 2026-12-03 即時繁體中文語音聽寫

- 語音模型改為 `gemini-3.5-transcribe-live`。瀏覽器用麥克風 + Web Audio 轉出 16kHz mono PCM，經登入 session 的同源 WebSocket 到後端；後端官方 Google GenAI SDK Live client 接 Gemini，API key 不傳前端。
- Live 設定 `languageCodes: ["zh-TW"]` 並加入台灣繁體中文逐字轉寫指令。Interim 內容即時預覽，final 句子即時加入可編輯欄位；使用者仍須自行確認送出。
- Nginx 開發／正式 `/api/` upstream 已加 WebSocket upgrade headers。最長音訊 60 秒；同源限制沿用 WebSocket 預設 Origin 檢查。
- PASS：`npm run build`（TypeScript/Vite 8.4.1，712 modules；沿用 EquipmentPage 533 kB chunk 警告）。PASS：`backend/mvnw.cmd -f backend/pom.xml -B -ntp -DskipTests compile`（Java 21、Spring Boot 4.2.0）。PASS：`git diff --check`。
- NOT_RUN：持有效 Gemini API key 的即時 Live 聽寫 smoke、登入瀏覽器麥克風操作、Android/iPhone 真機及正式 TLS。未部署、未 push。

## 2026-12-03 排查摘要、語音圖示與 LLM 報告修正

- CHECK_RESULT 由伺服器從已驗證診斷項目產生「檢查項目＋工程師選擇結果」文字，時間軸不再只有正常／異常；未檢查保持明示。
- 工作台共用語音輸入改用與 AI 助手相同 microphone-button 樣式、麥克風／停止圖示及可存取名稱；停止後轉寫，取消不帶入文字。
- 新增同 JVM 內 WorkspaceReportService，使用既有 ChatModel 讀取完整同案件活動，由工程師點「AI 整理工作紀錄為維修報告」後回填可編輯處理內容。既有內容覆寫先確認；提示模型區分 AI 建議、未檢查及工程師事實，不更改根因確認或結果。
- 正式確認錯誤根因：無草稿時 API 200 空回應被前端解析成 {}，造成 /drafts/undefined，UUID 轉換回「查詢參數格式不正確」。改為後端無草稿回 204、前端空成功回應解析 null，正常建立本人草稿。另重現建立草稿 HTTP 409，修正 JDBC 將 JSONB ? 運算子誤當參數，改用 jsonb_exists。
- PASS：前端 production build（712 modules）、後端 compile、Docker backend/web build/up、impeccable detect []、diff check。實際 workspace-report-smoke：無草稿空回應、真實 Gemini 報告整理、草稿建立／PATCH／正式確認全部 PASS，紀錄 MR-20261203-575b30ff。測試帳號 finally 停用，資料保留；初次容器就緒前 502 後重跑通過。
- PASS：後端全套 85 tests，0 failures/errors/skipped（沙箱 Mockito attach 停滯後停止，授權環境重跑通過）。
- NOT_RUN：本輪實體麥克風及登入後瀏覽器點擊；本機 API smoke 不宣稱真機語音驗收通過。無 DB migration、無推送或 VPS 部署。


## 2026-12-03 工作台語音與報告調整

- 修正語音錄音期間停止按鈕被 disabled、60 秒自動停止未轉寫的問題。共用 VoiceInput 使用實際 speech/transcribe API，提供啟動、停止轉寫、取消、權限錯誤與文字容量提示，離頁釋放麥克風；轉寫只帶入可編輯文字，不自動送出正式紀錄。
- 工作紀錄、報告確認的確認原因／處理內容／補充紀錄均加入語音輸入。工作台確認維修結果操作列於手機、平板、桌面顯示，沿用既有維修狀態限制。
- 報告表單分頁讀取同事件全部已保存 NOTE，依時間排序顯示；處理內容為空時帶入工作紀錄，保護已有草稿編輯，超過欄位容量的完整內容仍可在工作紀錄區核對。原因不由 AI 建議自動確認。
- PASS：npm --prefix frontend run build（712 modules）；Docker web build/up；impeccable detect 回傳 []；git diff --check。沿用 ui-ux-pro-max 與 impeccable 的觸控、狀態回饋及既定視覺規格。
- NOT_RUN：本輪登入後瀏覽器操作、實體麥克風與 Gemini 真實音訊轉寫。未變更後端 API 契約／DB schema，無後端測試重跑。僅更新本機 web，未推送或部署 VPS。


## 2026-12-03 現場維修工作台 UI/UX 改版

- 依 `docs/ui-ux/UI_UX_SPEC.md`、原型與 tokens 實作首頁、維修工作區、AI 排查、活動時間軸、文字／語音紀錄、工作台草稿、離線 outbox、報告確認、恢復驗證及四項主要導覽。保留原監控、設備、AI 助手及紀錄功能。V7 migration 僅加欄位、草稿來源及活動表／索引。
- `frontend: npm run build`：PASS，TypeScript 與 Vite production build 完成，711 modules；既有 EquipmentPage chunk 約 533 kB 警告仍在。
- `backend/mvnw.cmd -f backend/pom.xml -B -ntp test`：PASS，85 tests，0 failures/errors/skipped；結案守門修正後再跑全套 85 tests 同樣 PASS。
- `python -u scripts/validate/natural-maintenance-flow.py`：首輪在正式紀錄建立後未沿用同輪已確認 RESOLVED 結果結案（FAIL）；調整結案證據後重跑全數 PASS，真實 Gemini、MCP、HTTP 與 PostgreSQL 驗證新報修、草稿、冪等正式紀錄及結案。驗證事件 `INC-20261203-872df11a`、紀錄 `MR-20261203-5957373c`；腳本建立的 QA 帳號已停用，事件與紀錄保留。
- 變更前本機 PostgreSQL 備份 `data/backups/before-maintenance-ux-v7.dump`：PASS（3,251,396 bytes；Git 忽略）。`docker compose build backend web` 及修正 Dockerfile 換行後重建：PASS；`docker compose up -d --no-deps backend web`：PASS。db 健康、industrial 保持運作。Flyway 由 v5 套用 V6、V7 成功，目前 v7；匿名 CSRF endpoint HTTP 200。
- Browser 初次檢查發現未登入時 App 建構首頁路由錯誤，`defaultRoute` 對 null user 讀取 role，已修正並在正式 Docker web bundle 驗證登入及登入後工作台載入。已使用本機 ENGINEER QA 帳號開啟既有維修事件；工作台呈現真實事件、設備指標、告警狀態、AI 排查入口及四項手機導覽。
- 響應式瀏覽器驗收：360、390、768、1024、1440px 均實際檢視，畫面無水平溢出；360/390 為手機單欄及底部導覽、768/1024/1440 為雙欄工作台。初測 768px 因 CSS breakpoint 落在單欄，已移除 900px 單欄覆蓋，重建後確認 grid 為 285px + 347px。各尺寸工作台畫面已在本次驗收瀏覽器輸出截圖。
- UX01 路由尺寸矩陣：首頁、維修任務、設備、AI 助手、維修紀錄、報告、產線監控，於 360/390/768/1024/1440px 瀏覽器檢查主文件無水平溢位；工作台在 360px 曾發現雙欄溢位，已補回 767px 以下單欄，重建後以 360px 確認工作區 318px、文件 350px，並於 768px 確認 285px + 347px 雙欄。鍵盤 focus、實機觸控及所有內容狀態組合未逐一人工驗收。
- UX03 額外以正式瀏覽器呼叫真實 Gemini 排查建議成功，收到 grounded 建議與來源數量；自然語言 API E2E 已由真實 Gemini、MCP、PostgreSQL 驗證。此事件沒有三組關聯告警；S02 告警來源、多裝置重登持久檢查仍 NOT_RUN。
- UX05 真實麥克風錄音及 UX06 瀏覽器斷線重連、刷新隔離與 409 衝突流程 NOT_RUN。UX10 已輸出首頁、任務、排查、工作紀錄、報告及桌面監控代表截圖，並比對主要視覺層級；截圖由驗收瀏覽器直接輸出，未另存為 repository 檔案，完整指定尺寸×頁面截圖矩陣未完成。無實機使用者測試。
- 原型原始碼與 11 張參考截圖已檢視，正式畫面與 mobile/tablet/desktop 元件層級和配色作視覺比對。Codex 瀏覽器安全政策拒絕開啟 `file://` 原型，未以 localhost 或其他方式繞過。真實裝置錄音及實機瀏覽器未驗證。
- Skills：`ui-ux-pro-max` 與 `impeccable` 指引已讀取並應用於行動優先、觸控、對比及一致性檢查；最終 `impeccable detect --json`（App、維修頁、報告頁及 styles）回傳 `[]`。
- Docker 本機最終狀態：backend health `UP`；backend、web、db（healthy）、industrial 均運行；`/login` HTTP 200。web 在 768px 修正後重建成功。QA 瀏覽器帳號完成後已停用並新增稽核事件。
- Prototype 原始碼、tokens 與 11 張參考截圖已檢視；Codex 瀏覽器安全政策拒絕開啟 `file://` 原型，依政策未以 localhost 或其他方式繞過。
- `git fetch origin` 因網路／DNS與 `.git/FETCH_HEAD` 寫入權限失敗；開始改造時本機分支與快取 `origin/main` 同為 `9b86b5c`。未推送、合併或部署。Git 工作樹另有使用者原先移動原型至 `docs/ui-ux/` 的未提交搬移，保留未提交狀態。

## 2026-12-03 本機程式碼提交與推送

- 依使用者明確授權，將基準 `7b04ce4` 後累積的本機程式、測試、文件與合成資料整理提交至 `feature/smartline-ops-mvp`，不合併 main、不操作正式主機。
- 推送前 `git fetch origin` PASS，遠端功能分支與本機基準同為 `7b04ce4`；`git diff --check` PASS。198 個可提交檔案的常見金鑰格式及本機長機密值比對 PASS；`.env` 與 `data/` 備份維持 Git 忽略。
- 本輪僅提交與推送，應用測試未重跑（NOT_RUN）；先前實測結果及未完成驗收仍依下方各節。推送將觸發既有 GitHub Actions 驗證及通過後的映像發布，實際 CI 結果另以該提交的 Actions 紀錄為準。

更新日期：2026-12-02。功能分支 `feature/smartline-ops-mvp`。本機 Docker/API 核心流程已驗收，等待使用者親自操作；正式主機尚未連線。使用者確認無問題後，才可開始正式部署。

## 2026-12-02 最新：資料庫帳號管理重構

此節取代下方舊版 ENV 平台密碼及同步腳本說明；舊段落僅保留先前操作歷史。基準 commit 仍為 `7b04ce4`，本輪及前輪修改尚未提交／推送。已 fetch 確認 origin default branch 為 main，安全續作既有功能分支，未操作正式 VPS。

### 資料庫登入與管理員功能

- 平台只以 `app_users` 的 BCrypt 雜湊、啟用狀態與角色驗證登入。移除 InitialUsersBootstrap、三組 INITIAL 平台密碼設定、初始化產生密碼與舊版同步腳本；本機 `.env` 也已移除三組平台密碼。既有 admin／engineer／viewer 帳號、密碼與角色保留，不受重啟或 ENV 變更覆寫。
- 新增 admin 專用 `/users` 及四組 `/api/admin/users` 操作：分頁搜尋、新增帳號、調整角色／啟用狀態、重設其他使用者密碼。本人密碼從右上角核對目前密碼後變更。沿用使用者原先指定的新密碼 1–4 個 Unicode 字元要求。
- Flyway V4 增加 `auth_version`、`updated_at` 與無密碼內容的帳號稽核。角色／密碼／啟用狀態變更會撤銷舊 session／MCP scope；SSE 每次推送前也核對版號。管理交易鎖與樂觀版號防競態，保護自己及最後一位管理員，不硬刪除帳號或維修關聯。
- 全新空資料庫使用 `scripts/create-initial-admin.ps1`，透過容器內獨立 InitialAdminCli、安全標準輸入、共用交易鎖及 BOOTSTRAP 稽核建立第一位管理員；已有帳號一律拒絕。合成資料可歸屬任意名稱的現有管理員，沒有固定帳號／密碼依賴。

### 本輪實際驗證

- 變更前 `data/backups/before-user-management-v4.sql` 備份 PASS（6,918,998 bytes，Git 忽略，含原資料庫）；未清除既有資料或 volumes。
- `& .\backend\mvnw.cmd -f backend/pom.xml -B -ntp package`：PASS，59 tests，0 failures/errors/skipped，包含 admin／CSRF、雜湊、角色／啟用狀態、自己／最後管理員保護、版本衝突、舊 session／scope／SSE、首次管理員及既有核心回歸。
- `npm run build`：PASS，708 modules；impeccable detector 五個 UI 目標 `[]`。既有 ECharts 533 kB chunk 提醒保留。
- `docker compose build backend web`、`up -d --no-deps backend web`：PASS，V4 成功套用，既有帳號保留。移除本機 `.env` 平台密碼後 Compose `config -q` PASS；重啟後 HTTP CSRF／登入後頁面正常。首次就緒腳本在短暫啟動期間逾時，後續 localhost／127.0.0.1 皆 HTTP 200，且使用者已重新登入成功。
- `scripts/validate/user-management-smoke.ps1`：PASS，28 項實際 HTTP 檢查，含舊密碼失效、管理員重設、角色及停用、本人改密碼、版本衝突與 CSRF。首輪過快登入觸發既有 Nginx 10r/m 限流而中斷；調整測試間隔後重跑全數通過，未停用限流。測試帳號 `qa_account_a14c241273`、`qa_account_2091d8450c` 均已停用並保留稽核；原有三個帳號未改密碼。
- 全新唯一隔離 DB 套用 V1–V4、透過正式 backend 容器 PropertiesLauncher 執行 CLI：PASS，第一位 `first.manager` 管理員 BCrypt／BOOTSTRAP 稽核正確；再次初始化拒絕且僅一個帳號；僅清理由本輪建立的隔離 DB。先前一度因自動審核額度暫停而未執行，恢復後實測完成。
- 使用者登入後，瀏覽器實際檢查 `/users`：PASS。桌面及手機新增表單、資料庫帳號清單、admin 自我停用／降權 disabled、360／390／768／1024／1440px 無水平溢位，臨時 viewport 已重設。沒有在瀏覽器改動現有帳號密碼。
- 無平台密碼 ENV 重啟後，以使用者既有 admin session 建新對話查 MR-0001：PASS。真實 Gemini 回覆正確處理／FAILED／UNCONFIRMED，MCP trace 六項均成功（含 get_maintenance_record），參考來源預設收合。非全 30 題評估。
- `git diff --check`：PASS。30 題評估、手機實機、正式部署、正式資源觀察等既有未完成項目仍依下表，不因本輪測試宣稱全部通過。

### 額外回報：FUXA 登入

- FUXA 為獨立登入系統，不共用平台 PostgreSQL 帳密。唯讀核對顯示目前 `.env` 的 FUXA_ADMIN_PASSWORD 與持久化 SQLite 不符，舊容器初始值仍符合，造成 HTTP 401。
- 經使用者明確授權，先以 SQLite `VACUUM INTO` 備份到既有 appdata 下 `account-backups/`，交易內僅更新 FUXA admin 密碼雜湊為目前 `.env` 值；流程檔 hash 一致。以本機 HMI override 重建 industrial 載入設定，沒有清除任何資料。
- 真實 `/api/signin`：PASS，使用目前 4 字元密碼成功；驗證 1 個原生 HMI、73 個 Tags 保留，六台設備 freshness 6/6，展示埠仍僅 `127.0.0.1:1881`。FUXA 仍依原本獨立服務方式管理帳號，此次不是平台使用者管理的帳密來源。

| Phase | 狀態 | 已知驗收狀態 |
|---|---|---|
| 0 | PASS | 固定依賴、全 Compose、FUXA/Node-RED、Gemini、MCP/RAG 與跨容器命令皆有本機通過紀錄。 |
| 1 | PASS | 固定合成資料生成及驗證通過；資料庫已套用 Flyway 並匯入 seed。 |
| 2 | IN_PROGRESS | S02、單碼解除/保留其他警報、OFFLINE/stale、重連快照與 RESTORE 後端 API 通過；完整 E01–E20 尚未全部完成。 |
| 3 | IN_PROGRESS | 文件解析、索引、Gemini RAG 與 MCP 聊天已通過代表性真實呼叫；30 題完整評估未執行。 |
| 4 | IN_PROGRESS | Gemini 語音轉寫已通過；維修草稿/確認/回饋全閉環尚未完成驗收。 |
| 5 | IN_PROGRESS | 前端 production build、登入狀態、管理/檢視者權限 API 通過；本機 FUXA loopback HMI 可供展示。Nginx 同源 authenticated read-only HMI route/React link 尚未完成且 `/hmi/` 仍封鎖；登入後核心瀏覽器流程、完整 RWD 與全部安全案例未完成。 |
| 6 | GATED_ON_USER | 本機 DB 備份還原筆數比對通過；使用者本機操作確認前，正式 VPS、TLS、GHCR 及正式環境測試均 NOT_RUN。 |

## 已確認環境與安全狀態

- 工作根目錄與 GitHub remote 已確認；目前工作分支為 `feature/smartline-ops-mvp`。`.env` 由 Git 忽略，且不會輸出其內容。
- 預設 Docker Compose 僅將 web 綁定本機 `127.0.0.1:18080`；PostgreSQL、backend、industrial 均不發布 host port。若使用 `industrial/compose.hmi-local.yaml`，FUXA 另綁 `127.0.0.1:1881` 作本機展示，詳見 `DEMO_RUNBOOK.md`；不得在正式部署套用。PostgreSQL 使用 `data/postgres` 持久目錄，禁止清除或重建該資料目錄。
- 模型可由 `backend/src/main/resources/application.yaml` 的 `smartlineops.llm.model` 更換；目前 chat 預設 `gemini-3.8-flash`，即時語音聽寫預設 `gemini-3.5-transcribe-live`；API key 只由 `.env` 注入。
- 正式主機 SSH/既有服務、GHCR 發布憑證、IP TLS 簽發/續期尚未查驗。未連線或變更正式 VPS。

## 2026-12-02 使用者回報修正（本機）

基準 commit `7b04ce4`，續作於 `feature/smartline-ops-mvp`，本輪變更尚未提交／推送。原有 ChatService 語氣調整完整保留。已 fetch 確認 origin default branch 為 main；既有功能分支與未提交資料不覆蓋，未操作正式 VPS。

### 1. 密碼規則

- 後續經使用者明確授權，執行 `pwsh -NoProfile -File scripts/sync-local-passwords.ps1`：PASS。admin／engineer／viewer 已全部同步為使用者目前 `.env` 設定，取代先前工程師隨機密碼；重新建立 backend 載入 ENV，三個帳號逐一登入與登出 PASS。沒有變更角色、服務密鑰或維修資料。一般 restart 不會同步密碼，日後修改 ENV 要另行明確執行此同步指令。
- 新設定及首次初始化密碼為 1–4 個 Unicode 字元，不限制字母／數字／符號組合，保留空白及中文。既有長密碼可登入，服務重啟不重設使用者。
- 加入需登入及 CSRF 的本人更改密碼 API 與右上角表單；核對目前密碼、BCrypt 與雜湊 compare-and-set。初始化腳本僅縮短三個平台登入密碼，其他服務 secret 維持原強度。
- 依使用者後續要求，已透過 API 將目前使用的 engineer 帳號改為隨機 4 字元，並同步本機忽略的 `.env`；新值再次登入 API PASS。未修改其他帳號，密碼未寫入文件或輸出。

### 2. 維修查詢 MCP 與來源收合

- 新增 `get_maintenance_record`、`list_maintenance_incidents`；事件工具支援 INC 編號／UUID，紀錄支援 MR 編號／UUID，參數綁定精確查詢且編號大小寫相容。查無資料明示空資料。
- ChatService 實際呼叫 MCP 讀取指定編號；修正 output.data 包裝讀取，讓型號及歷史紀錄進入證據與來源。沒有有效警報也查歷史案例。加入真實 incident／record 來源，不由模型生成來源 ID。
- AI「參考來源」改為與「本次查詢紀錄」相同的 details，預設收合；可前往對應事件／紀錄。

### 3. 監控代號標示

- 監控拓樸與警報明示產線代碼、設備代碼、型號及故障代碼；AI 診斷入口改為文字按鈕。

### 4. 操作引導

- 依 impeccable 的 Operate／clarify／onboard 原則保留既有介面，補上監控→診斷→維修紀錄的下一步、助手查詢與草稿範例、維修事件與紀錄用途說明、事件點選及來源定位。
- `impeccable context --target frontend/src/pages/MonitoringPage.tsx` PASS，無 PRODUCT／DESIGN，按既有介面作 scoped refinement；未另行改設計系統。首次 UI 批次 detector 8 個目標全部 `[]`。

### 5. 草稿 incidentId 與確認

- 已綁定或明確查證的事件由後端帶入，不採用模型猜測 UUID。未綁定時以設備篩選事件下拉選單，或由使用者明確建立事件；即使警報已解除仍可建立空警報事件。
- 欄位待補提示使用中文並隨目前表單即時更新；安全預設為原因未確認／結果待確認。確認先 PATCH 保存修改，再以回傳的新版本確認，避免舊內容／版本被提交。

### 本輪驗證

- `& .\backend\mvnw.cmd -f backend/pom.xml -B -ntp package`：PASS，38 tests、0 failure/error/skipped（Java 21.0.10、Boot 4.2.0）。沙箱內初次測試因 Mockito attach 管線權限 BLOCKED，停止後以授權執行完成；早期兩個 mock 驗證設定錯誤已修正並重測。
- `npm run build` 與 `docker compose build backend web`／最後 web 重建：PASS，707 modules；既有 ECharts 約 533 kB chunk 提醒仍存在。
- `docker compose up -d --no-deps backend web` 與最後 web 更新：PASS，僅更新本機 backend/web；db/industrial 未重建，持久資料保留，四服務運作。
- `pwsh -NoProfile -File scripts/validate/assistant-regression.ps1`：舊版確實 FAIL「紀錄編號經 MCP 精確查詢」。修正後 `-CompleteDraft` 最終 PASS 9 項：編號精確查詢、紀錄來源、自然語言草稿、事件帶入、事件來源、無缺 incidentId、MCP 確認、重送冪等、新紀錄大小寫回查。真實 Gemini、Streamable HTTP tools/list/call 與資料庫均參與，沒有 mock API。
- 該閉環保留測試事件 `INC-20261202-984cad42` 與紀錄 `MR-20261202-288f1b26`；前一輪亦保留一組測試事件／紀錄，未刪除既有資料。新增回歸腳本可重跑，但每次 CompleteDraft 都會新增一組明確測試資料。
- `git diff --check`：PASS。登入前／原監控視覺已檢視；更新後登入內的桌面／手機畫面驗證 BLOCKED，需使用者完成瀏覽器登入。自動審核拒絕讀取無關記事本與將含服務密鑰的 `.env` 載入瀏覽器，均已停止，未曝光憑證；API 新密碼登入 PASS 不視為瀏覽器登入 PASS。
- 30 題整體評估、手機真機、正式部署及既有其他 NOT_RUN 項目維持原狀，沒有因本輪針對性回歸而宣稱全部驗收完成。

## 已執行檢查

- 前端 `npm run build`：PASS，TypeScript 與 Vite build 成功（707 modules）；ECharts 裝置趨勢 chunk 約 532.72 kB，仍有 Vite 500 kB 提醒。`npm audit`：0 vulnerabilities。
- 後端 `& .\backend\mvnw.cmd -f backend/pom.xml -B -ntp package`：PASS，22 tests、0 failures/errors/skipped，Boot JAR repackage 成功。涵蓋工業 HTTP request factory、未登入 401、角色/CSRF 403、密鑰/短效 scope、音訊檔案限制、資料庫查詢邊界、run UUID 永久退役與序列/執行批次缺口證據；`SmartLineOpsPropertiesTest` 驗證自訂 `application.yaml` 組態綁定。
- `powershell -ExecutionPolicy Bypass -File .\scripts\validate\validate.ps1`：PASS。核對固定資料筆數、FK、時間順序、四種文件解析、繁中 PDF 抽取、hash/manifest、12 情境與 30 題 gold 結構。生成前後 manifest SHA-256 相同：`42A2D01E7540328155C326D712C86BD4CF4216A6D75A0DD05FA8405C65D9EE25`。
- `pwsh.exe -NoProfile -ExecutionPolicy Bypass -File industrial\fuxa\smoke-local.ps1 -KeepArtifactsOnFailure`：PASS。涵蓋安全初始化、FUXA roles/secure mode、73 個 HMI tags、Node-RED 服務密鑰、S02 六設備快照、多警報、Tag 讀回、警報解除及重啟復原。
- `docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml up -d --build industrial`：PASS。僅重建 industrial 並沿用既有 bind mounts；`port industrial 1881` 實際回 `127.0.0.1:1881`，FUXA `/` HTTP 200。從本機 `.env` 驗證 admin 登入成功，讀到 1 個原生 HMI view、73 個 Server Tags，4/4 個抽樣即時 Tag 值可讀；匿名 `GET /api/project` 為 200 但不含 Server Tags，匿名 `GET /api/getTagValue` 為 401。Nginx `/hmi/`、`/api/project`、`/nodered/flows` 均為 404；直連 loopback FUXA `/nodered/flows` 為 401。
- `docker compose up -d --build backend`：PASS，backend 與 industrial 重建、db/web 保持運作。Flyway V3 永久 run registry migration 成功；`flyway_schema_history` 最新成功版本為 3。升級前後資料仍為 2 lines、6 equipment、80 maintenance records、30 READY documents、429 document chunks；registry 包含升級前 receipts/status/telemetry run UUID，並保留後續退役 run。Spring Boot 4 需明確加入 `spring-boot-starter-flyway`，已納入後端依賴。
- 本機 DB 觀察：2 條線、6 設備、30 故障碼、70 incidents、80 維修、72 telemetry、30 READY 知識文件及 429 chunks；最新重啟後目前 sequence 24，active 警報 0。先前同一 run 測試曾到 sequence 1,064。這是本機合成資料，不代表正式資料。
- 本機 API：管理者登入及監控/設備/警報/維修/文件查詢通過；檢視者登入及唯讀查詢通過，送出模擬控制回 403。Gemini 真實 API：嵌入、含 MCP/RAG 診斷聊天、無設備聊天及語音轉寫均有成功紀錄。未保存測試音檔。
- 跨容器 S02/RESTORE：管理者登入後 `POST /api/simulation/commands` S02 回 accepted；CV-001 後續 API 快照為 3 個 active alarms。RESTORE 回 accepted，後續快照為 0 個 active alarms。修正工業 `RestClient` 使用 `SimpleClientHttpRequestFactory` 後已重建 Compose 並通過。V3 套用後再次實測管理者登入 PASS、S02 後 3 個 active alarms、RESTORE 後 0 個 active alarms。
- E03/E05 本機整合：S02 的 `CV-E007` 單碼解除後剩餘兩個 active alarms；industrial 停止 18 秒時 CV-001 為 `OFFLINE`、`stale=true` 且保留兩個警報；重連完整 snapshot 後恢復為 `STOPPED`、`stale=false`。最後 RESTORE 成功接受。
- 安全回應：未登入 `GET /api/auth/me` 實測 401；viewer 登入成功，呼叫 admin-only simulation 實測 403。登入頁刷新後不再顯示初始 403 錯誤。
- E16 網路界線：預設 Compose 只有 web 發布 `127.0.0.1:18080`；backend/db/industrial 只在內網。僅本機展示 override 額外發布 FUXA 到 `127.0.0.1:1881`；Nginx 對 `/api/internal/`、`/mcp`、FUXA project、Node-RED、dashboard/HMI 路徑仍回 `404`。此 loopback fallback 使用 FUXA 自身登入且涵蓋整個 FUXA listener，不是平台 session 驗證的唯讀 viewer，不可放入 production Compose；從 industrial 內網直打 backend 的 internal runs/MCP 缺密鑰回 `401`。
- Docker 持久性：`docker compose restart` 後四服務正常、API 200；產線 2、設備 6、維修 80、READY 文件 30、chunks 429 保持，工業 run sequence 持續更新。
- 備份還原（E19 部分）：唯一臨時 DB `pg_dump -Fc` 後還原，關鍵表筆數一致（production_lines/equipment/fault_codes/incidents/maintenance_records/READY documents/chunks = `2|6|30|70|80|30|429`）。只清理由本測試建立的臨時 DB 與 dump；原 DB 與 `data/postgres` 均保留。Knowledge storage 檔案 hash 還原未驗證。
- 瀏覽器/RWD：本機登入頁在 360、390、768、1024、1440 寬度檢查未見水平溢位；登入後核心頁面/操作與手機真機尚待使用者及真機驗收。首頁 HTTP 200。
- 資源採樣（2026-12-02 最新短暫單點、閒置；非負載/長時間測試）：backend 394.7 MiB/1.5 GiB（25.7%，CPU 2.18%）、db 44.82 MiB/1 GiB（4.38%，CPU 0.67%）、industrial 96.89 MiB/1.25 GiB（7.57%，CPU 0.04%）、web 10.67 MiB/128 MiB（8.34%，CPU 0%）；合計約 547 MiB / 3.875 GiB 限額。這不是 CX33 或 15 分鐘/24 小時資源驗收。
- 正式交付工件：production/bootstrap Compose `config -q`、CI workflow YAML 與 Bash `-n` PASS；只有 feature push 發布 SHA tag GHCR images，沒有 deploy job；新增 `.env.prod.example`、HTTP-only ACME bootstrap、HTTPS Nginx 與 Certbot reload hook、含七表筆數/SHA256 的備份與隔離還原 verifier。`546f278` 首次 GitHub Actions 因 Windows checkout 換行轉換導致 hash 驗證失敗；新增 `.gitattributes` 保留受 manifest 驗證的原始 bytes 後，`aac6b4a` GitHub Actions `verify` 與 `publish-images` 均 PASS，後端 22 tests、前端 build/audit、合成資料驗證、Node 語法檢查及三個 private GHCR images 建置發布成功。Nginx container、備份還原 runtime 或正式 VPS 均未驗證。

## 尚未執行或需使用者操作

- E01–E20 逐項狀態如下；`PARTIAL` 代表已完成所列 API/服務層檢查，但尚缺規格要求的端到端或使用者驗收，不得視為完整 PASS。

| Case | 狀態 | 已執行 / 尚缺 |
|---|---|---|
| E01 | PASS | FUXA/Node-RED 啟動、HMI project/73 tags、重啟復原已由本機 smoke 驗證。 |
| E02 | PARTIAL | S02 API 後 CV-001 3 警報通過；首頁畫面與使用者操作待驗收。 |
| E03 | PASS | 單碼解除後另兩個警報保留；RESTORE 清除模擬警報通過。 |
| E04 | PARTIAL | 單元測試覆蓋 event 重送、舊 sequence、退役 run ID 與缺口證據；未另做完整 HTTP 延遲/重送 E2E。 |
| E05 | PASS | industrial 停止 18 秒後 OFFLINE/stale 並保留警報；重連完整快照復原通過。 |
| E06 | PARTIAL | 真實 Gemini/MCP 聊天已有代表性呼叫；設備卡導航與獨立助手瀏覽器流程待驗收。 |
| E07 | PARTIAL | PDF/TXT/DOCX/XLSX 解析、索引代表性驗證通過；四種上傳與來源定位 UI 未完整走查。 |
| E08 | PARTIAL | 有型號篩選實作與 RAG 呼叫；同碼跨型號的完整對照題尚未評分。 |
| E09 | PASS | 真實 RAG/MCP 診斷回覆曾含 40 個來源及 3 次工具呼叫。 |
| E10 | NOT_RUN | 惡意文件指令、缺資料/不存在設備與禁止捏造的對抗題尚未完整驗收。 |
| E11 | PARTIAL | 後端維修服務與安全測試通過；表單及聊天草稿→確認→紀錄/回饋全閉環待人工驗收。 |
| E12 | PARTIAL | 401/403、CSRF 與內部 scope 測試通過；逾期、重送與跨使用者草稿完整 E2E 未跑。 |
| E13 | NOT_RUN | 新增已確認維修紀錄後再查相似案例的完整閉環尚未驗收。 |
| E14 | PARTIAL | Gemini Audio API 真實轉寫通過；瀏覽器編輯流程與 Android/iPhone 真機未測。 |
| E15 | PARTIAL | 登入頁 360/390/768/1024/1440px 無水平溢位；登入後各核心頁與真機未完整走查。 |
| E16 | PARTIAL | 未登入 401、viewer 寫入 403、Nginx 管理路徑 404、內部缺密鑰 401 已測；完整匿名/viewer/FUXA 角色矩陣待驗收。 |
| E17 | PARTIAL | 文件建立索引通過；同一 logical document 新版本失敗保留舊版、成功原子切換未測。 |
| E18 | PASS | Compose restart 後四服務復原、資料筆數保留；FUXA/Node-RED 重啟 smoke 通過。 |
| E19 | PARTIAL | 隔離 DB dump/restore 關鍵表筆數相同；知識附件檔案 hash 還原未驗證。 |
| E20 | NOT_RUN | 無效 API key、429 與 provider timeout 的 fail-soft 情境未實測。 |

- RAG 30 題語義評分與 Gemini / Gemini+RAG / Gemini+RAG+MCP 的 A/B/C 對照未執行；gold 題庫保持 runtime 不可存取。
- 使用者須先於 `http://localhost:18080` 親自操作並回覆確認。此確認前不得連線、部署、切流或在 CX33 執行任何變更。
- 正式部署、TLS、GHCR、正式環境核心 smoke、附件/知識檔案備份還原、CX33 資源觀察及 24 小時運行均為 NOT_RUN。
- 不得提交金鑰、密碼、原始音訊或私人 SSH 資料；測試資料庫持久內容需保留。


## 2026-12-02 自然語言維修流程調整

依本對話最新需求實作；明確自然語言操作視為使用者確認，取代舊版聊天一律表單確認要求。既有未提交變更保留，本輪無 push、正式部署或資料刪除。

- 已加入新增報修事件、狀態更新、草稿調出與原稿修改、自然語言直接確認正式紀錄；語音轉寫送出沿用相同後端。事件歧義需指定 INC 編號；模型不提供關聯 UUID。狀態前進保留原領域驗證，明確排除加結案要求才能 CLOSED，保留警報。
- 同一對話重新載入可取回本人有效草稿；修改保留未提及欄位，直接確認使用同一份草稿及既有 MCP token／冪等保護。草稿下拉顯示實際事件狀態與警報筆數。
- 本輪單元測試包含明確報修、否定／疑問／假設拒寫、排除後結案、缺恢復描述不結案、取回草稿、保留欄位及同稿直接 MCP 確認；mock 測試不代表真實 Gemini E2E。
- 真實 Gemini 新流程、登入後瀏覽器操作與手機語音端到端：NOT_RUN（本輪未取得登入 session）；既有 30 題及正式機驗收狀態維持原紀錄。

- `backend/mvnw.cmd -f backend/pom.xml -B -ntp test`（授權本機執行）：PASS，66 tests，0 failures/errors/skipped；其中 ChatServiceTest 12 tests。Java 21.0.10 / Boot 4.2.0。初次沙箱執行未完成已停止；最終以授權命令完成。
- `npm run build`：PASS，708 modules；既有 ECharts 約 533 kB 提醒保留。`docker compose build backend web`：PASS。`git diff --check`：PASS。分支 feature/smartline-ops-mvp，既有基準 7b04ce4 後未提交變更沿用，不替其他工作提交。

- `docker compose up -d --no-deps backend web`：PASS，僅更新本機兩服務，DB／industrial 保留。更新後 `/actuator/health` UP、首頁 HTTP 200、新增草稿端點匿名 HTTP 401：PASS。HTTP 沙箱 socket 拒絕後已改授權執行驗證；沒有輸出憑證。


## 2026-12-02 警報診斷對話隔離

- 依使用者最新指示，監控／設備診斷入口以警報 occurrence 集合選取對話，移除同設備最近對話 fallback。同一次有效警報重複進入會續用；解除後重發的新 occurrence 建立新對話。多警報集合去重排序，集合不同會建立另一段對話；舊對話保留但不臆測其警報歸屬。獨立助手入口維持最近對話導覽。
- 建立 API 新增 alarmOccurrenceIds；後端驗證設備／ACTIVE 狀態、限制 30 筆及 UUID 非空。同使用者鎖與 V5 唯一索引避免並行重複建立；查詢不受前端 100 筆紀錄限制。既有一般聊天、歷史查詢與維修紀錄保留。
- 基準 commit 7b04ce4，feature/smartline-ops-mvp 既有未提交內容續作，無提交／push／正式部署。
- `npm run build` PASS（708 modules，既有 ECharts 533 kB 提醒）；`backend/mvnw.cmd -f backend/pom.xml -B -ntp test` 最終 PASS，67 tests、0 failures/errors/skipped。新增回歸覆蓋同次續用、重發新建、已解除及不合法警報拒絕。初次新增測試發現 immutable List.contains(null) 問題，已改為 stream 空值驗證後重跑通過；沙箱 Mockito attach 停滯已停止，授權本機執行完成。
- `docker compose build backend web`、`up -d --no-deps backend web` PASS。先備份到 Git 忽略的 data/backups/before-chat-diagnosis-v5.sql，DB／industrial 保留；實際 Flyway 最新 `5|t`、backend health UP。`git diff --check` PASS。
- 登入後瀏覽器點擊及真實 Gemini 新警報診斷 E2E：NOT_RUN；本輪未取得登入 session，未宣稱通過。使用者可重新登入本機並重新進入 AI 診斷。既有 30 題與正式機驗收狀態維持不變。

## 2026-12-03 自然語言解除警報與用語統一

- 管理員可在助手明確指定設備及故障代碼（或明確指定全部警報），後端列出預覽；五分鐘內回覆「確認解除警報」才送出 CLEAR_ALARM。工程師／檢視者維持無模擬控制權限。
- 預覽保存 occurrenceId，確認及工業流程再次核對，避免清掉復發的新警報；同一對話序列化並消耗預覽。命令接受只回報已送出，解除以工業 snapshot 回報為準。
- 維修完成／結案仍不自動解除警報。此明確、經權限驗證的助手模擬控制是原規格 AI 不控制設備的限定例外，不開放 RESTORE、RESET 或實體設備控制。
- 中文用語統一為「警報」，包含前端、後端訊息、文件、工業匯出、資料生成器及重新生成的文件與 manifest。既有使用者輸入、歷史訊息與已上傳文件保留原文。
- 後端測試 PASS：73 tests，0 failure/error/skipped；新增六項解除流程測試。前端 build PASS（既有 ECharts 大區塊提醒）。合成資料重新生成含四格式解析、FK/時間及 hash 驗證 PASS；FUXA flow/tag 語法與 export 檢查 PASS。
- 完整登入後聊天→工業服務→監控解除的瀏覽器 E2E：NOT_RUN，未使用現有帳號憑證或任意清除使用者當前警報。未提交／推送、未操作正式主機。

- 最終增補：模型輸出偽造解除預覽的防護測試、聊天回歸共 19 tests PASS；最後預覽綁定調整再跑解除服務 6 tests PASS。`node scripts/validate/alarm-clear-flow.cjs` PASS（舊 occurrence 拒絕／解除指定警報保留其他警報）。
- 本機 backend/web/industrial 已重建並更新；DB 保留。啟動器對持久化 flow 先備份、僅升級已知命令片段，實際容器讀回 occurrence guard 已啟用。完整登入後解除 E2E 仍 NOT_RUN。
- 本機啟動曾因批次用語替換改到已套用 V5 migration 註解造成 Flyway checksum mismatch：FAIL，已恢復該歷史 migration 原始內容；不修改 schema history 或執行 repair。歷史 migration 註解作為唯一原始用語保留例外。
- 最終重建／啟動：PASS。恢復 V5 原註解後，容器內直接查 backend `/actuator/health` 回 UP；Flyway checksum 阻塞已排除。除不可變歷史 migration 註解外，`rg -l` 原用語搜尋無結果，`git diff --check` PASS。


## 2026-12-03 工程師模擬控制權限

- 依使用者明確要求，ENGINEER 與 ADMIN 均可使用模擬控制頁及 POST /api/simulation/commands：情境、推送啟停、觸發／解除警報、恢復與重置。後端 Security 與 Controller 同步授權；VIEWER 仍拒絕。
- 工程師桌面導覽新增模擬控制，手機第五個導覽為模擬。助手解除警報開放 ENGINEER，沿用五分鐘預覽、確認及 occurrenceId 核對。帳號與文件管理仍僅 ADMIN。
- PASS：npm run build（708 modules，既有 ECharts chunk 提醒）；backend/mvnw.cmd -f backend/pom.xml -B -ntp -Dtest=SecurityBoundaryTest,AlarmClearServiceTest test：9 tests，0 failure/error/skipped（Java 21.0.10 / Boot 4.2.0）。沙箱 Mockito attach 停滯後停止，授權本機重跑通過。
- PASS：docker compose build backend web；docker compose up -d --no-deps backend web。只更新本機 backend/web，保留 DB 與 industrial；無資料庫 migration。
- NOT_RUN：登入後瀏覽器與真實工業觸發／解除端到端，本輪未使用帳號憑證或修改當前警報。正式主機與 push 未執行。
- 分支 feature/smartline-ops-mvp，保留既有未提交變更。git fetch origin 因 .git/FETCH_HEAD 寫入權限拒絕，未同步分支；本輪未更動 Git 歷史。


## 2026-12-03 自然語言維修語意與跨輪承接

- 根因已重現：同一次 Gemini 已回 SAVE_DRAFT，但後端仍以本輪固定關鍵字及問號／否定 regex 作授權，阻擋「找 到 問 題 點…已 經 清 除 灰塵…運行正常」；結案又強制本輪重複恢復描述。新增 spokenRepairProgress 回歸先實際 FAIL（draft 為 null），修正後 PASS。
- 改由同一次結構化 LLM 推論 REQUEST／CONFIRM／REPORT／NONE、操作、欄位與本輪原句依據，移除維修命令關鍵字 gate。後端保留角色、案件、設備、合法欄位、原句 grounding 與領域驗證；沒有增加獨立 validator 模型。REPORT 僅保存草稿，正式提交需要本輪請求或確認；沒有待確認草稿時的短答不重建正式紀錄。
- 明確提供目前設備、已選案件、有效草稿、近期對話、正規化文字及正式恢復證據。回報原因／處置／恢復可更新同一草稿；前輪 USER 恢復描述或同案件最後一筆正式 RESOLVED 紀錄可供結案，不引用 ASSISTANT 推測。教學／澄清時保留既有草稿顯示與版號；歧義保留 UNCONFIRMED，傳回具體問題，不重問設備／案件。
- 真實 Gemini 實測發現 SAVE_DRAFT 額外 status UNKNOWN、snake_case action_taken 及文字 feedback 會被原領域 validator 拒絕；已修正無關 status 忽略，補齊 payload 欄位／型別契約與最多一次結構修正。原始訊息完整保存，空白與 Unicode 正規化僅供理解及原句核對。
- PASS：完整 `backend/mvnw.cmd -f backend/pom.xml -B -ntp test` 82 tests，0 failure/error/skipped；最終草稿顯示及完整 payload 型別調整後 `-Dtest=ChatServiceTest,MaintenanceServiceTest test` 再 PASS 23 tests（ChatService 22）。Java 21.0.10 / Boot 4.2.0。沒有宣稱 mock 測試是語意模型驗證。
- PASS：`python -u scripts/validate/natural-maintenance-flow.py` 最終 14 項實際 HTTP／DB 檢查，真實 Gemini、Streamable HTTP MCP 與現有 PostgreSQL 參與。使用原始口語與字間空白：報修→「風熱不良」草稿保持未確認並問「你說的是散熱不良嗎？」→更正為散熱不良、清灰、正常運轉→否定／教學不寫入→一次確認正式紀錄並結案。沒有重複問設備／案件或要求重述恢復。
- 最終保留測試事件 `INC-20261202-5777e582`、正式紀錄 `MR-20261202-92b8999a`，結果 RESOLVED、事件 CLOSED。先前通過輪次另保留 `INC-20261202-c4e1076d`／`MR-20261202-58ad8f7f`；失敗輪次保留其已建立的測試案件以供追查，沒有刪除資料。每輪獨立 qa_natural 帳號均於 finally 停用並保留無密碼稽核；未使用或更改既有帳號密碼，也未解除現有警報。
- PASS：`docker compose build backend`、`up -d --no-deps backend`，最終 health UP；本機 Nginx reload 更新後端容器上游。無 migration，DB／industrial 保留。初次更新就緒前一次 HTTP 502 已排除；腳本加入就緒等待。
- `git diff --check` PASS。基準 7b04ce4，功能分支 feature/smartline-ops-mvp；保留所有其他未提交修改。git fetch 沙箱初次拒絕，授權執行後 PASS；未更動分支歷史、提交／push 或正式部署。
- NOT_RUN：登入後瀏覽器點擊及真機錄音，本輪以實際 API 文字輸入驗證；30 題整體評估與正式機驗收維持既有未完成狀態。單次語意流程通過不代表任何可能說法都已驗證。

## 2026-12-03 Gemini 結構化輸出與 MCP 維修／警報操作

- Chat 預設模型改為 `gemini-3.8-flash`；語音轉寫仍獨立使用 `gemini-3.5-flash-lite`。在同一個 Gemini 呼叫設定 JSON MIME type 與 response schema，讓模型回傳答案、診斷、澄清或操作候選；後端照常核對當輪原文、案件／設備、角色、欄位及狀態轉移。Gemini 官方模型頁列有 3.8 Flash，structured output 指引說明可用 schema 限制 JSON 回覆。
- 新增私有 MCP 寫入入口：新增報修、儲存／更新維修草稿、更新案件狀態、預覽警報解除及確認解除。LLM 不會直接取得寫入 tools 或憑證；後端核准本輪意圖後，簽發綁定 user scope、工具名稱及標準化參數的 120 秒單次 grant，MCP 執行時立即消耗並再次驗證。
- 維修草稿新增 incident 綁定欄位與更新時間。本人對同一 incident 在不同聊天更新時承接同一份未逾期草稿；無 incident 草稿仍限原 session。會話只會調出同 incident 或該會話未綁案草稿，避免切換案件後誤改上一案；更新合併欄位並延長有效期限。V6 migration 將舊草稿 payload 的有效 incidentId 回填成 FK。
- 警報解除明確分為預覽及確認；確認只使用伺服器保存的五分鐘內預覽，再核對 occurrenceId 仍為作用中後才送命令。報修結案不會清除設備警報。維修正式紀錄仍透過原 MCP confirmation token 及冪等流程。
- PASS：`backend/mvnw.cmd -f backend/pom.xml -B -ntp test`，85 tests，0 failures/errors/skipped；涵蓋結構化聊天命令、草稿／案件操作、警報預覽保護、scope 綁定及 grant 單次消耗。Java 21.0.10 / Spring Boot 4.2.0。
- PASS：`npm run build`，TypeScript + Vite 8.4.1，708 modules；沿用既有 EquipmentPage chunk >500 kB 警告。`docker compose config -q`、`git diff --check` PASS。
- NOT_RUN：新模型真實 API／structured output 及 Gemini API key 權限尚未用線上呼叫驗證；本機 Docker daemon 不可用，`docker compose ps` 回 Docker Engine pipe 連線失敗，`127.0.0.1:18080` 與 `:5432` 未監聽。因此 V6 migration、真實 Streamable HTTP MCP、自然語言完整 HTTP／DB E2E、登入後瀏覽器流程與 30 題評估未執行。本輪沒有對本機 DB、容器、使用者警報或正式環境進行操作。
- 變更位於 `feature/smartline-ops-mvp`，目前基準 `e8ce7b8`；未建立 commit、push、PR 或部署。

### 本輪程式碼推送（2026-12-03）

- 依使用者明確要求，提交目前累積程式碼、V6 migration、測試及 UI/UX 原型文件至 `feature/smartline-ops-mvp`。基準 `e8ce7b8`，遠端 main 相同，遠端功能分支 `5f79abb` 為本機祖先，可正常推進。
- PASS：`git fetch origin main feature/smartline-ops-mvp`、`git diff --check`；216 個可提交檔案的常見金鑰格式及本機長機密值比對未發現命中，`.env` 與持久資料維持忽略。
- 本輪僅提交及推送；應用測試未重跑（NOT_RUN），前節 85 tests 等結果為先前實測紀錄。未合併 main、未操作容器或正式主機；既有 CI 由功能分支推送觸發，結果以該提交的 Actions 紀錄為準。

## 2026-12-03 恢復運轉 MCP 與永久刪除帳號

- 工作台恢復運轉：人工確認後私有 MCP restore_equipment_operation（ENGINEER/ADMIN、參數綁定、120秒單次grant）；限定單一無警報設備、不結案。工業 expectedOccurrences={} 防止新警報被RESTORE清除。啟動器先備份持久flow再升級。
- 查核：助手解除警報走 preview_alarm_clear/confirm_alarm_clear 真實 MCP；既有模擬控制頁是直接 REST 工業指令。
- 管理者編輯區可永久刪除帳號，輸入名稱＋再次確認；自己、最後啟用管理者、過期版本及錯誤名稱受保護。V8保存刪除身分／原引用快照與DELETE稽核，歷史維修、對話及草稿保留，作者姓名使用快照。移除登入資料後舊session及MCP scope失效。
- PASS：使用者管理10 tests；警報/恢復及scope共9 tests；Node restore-guard-flow及alarm-clear-flow；前端build；Docker backend/web/industrial build/up；impeccable detect []、diff check。
- V8前備份 data/backups/before-user-deletion-v8.dump（3,566,068 bytes）；V8實際成功。真實restore-account-smoke.py PASS：正常VS-002經HTTP/MCP恢復；新增獨立QA後DELETE刪除；歷史事件、身分稽核、原關聯快照保留。管理QA帳號finally停用，沒有刪既有使用者。
- 容器更新短暫名稱衝突後已排除；既有語音開發Jackson注入錯誤由工作樹最新版修正後重建健康UP，Nginx重載。語音與原型搬移既有未提交變更保留。
- NOT_RUN：本輪瀏覽器點擊與實機；未推送、合併或部署VPS。

## 2026-12-03 維修閉環遺漏項補測（admin）

- 僅補測既有 S04/S09 事件後續流程，不重跑既有診斷及一般紀錄測試；未修改應用程式或部署。
- PASS：390×844 瀏覽器 viewport 的 S04 恢復運轉入口可捲動找到並觸發命令；後續正式報告 MR-20261203-697611ff 使 INC-20261203-3dc00f4d 進入待結案，手機結案成功。
- PASS：S09 重新觸發作為遺漏測試前置；有警報時恢復按鈕禁用。手機 AI「請解除 VS-001 的 VS-E001 警報」→預覽→「好，解除」命令成功。回工作臺確認無警報但仍停止，證實解除警報不會自動復機。
- PASS：S09 正式報告 MR-20261203-3ed88287 使 INC-20261203-86810580 進入待結案；停止時結案被阻擋，手機恢復命令後相機已連線、設備運轉；最終結案成功。報告明示模擬 E2E 驗收，未假稱實體維修。
- PASS：1024×768 暫停推送後結案被阻擋；恢復推送後於 1440×900 完成 S09 結案。最後工作臺進行中0／待處理0，監控6/6連線、6運轉、0作用中警報、0逾時。臨時 viewport 已還原，推送已恢復。
- UX FAIL：390px 初始畫面只有固定「確認維修結果」主操作，恢復與結案要捲到設備卡底部；待結案時固定主操作禁用，沒有改成下一步結案。不能將此記為手機完全無按鈕，但可發現性不足。
- UX FAIL：有警報時恢復按鈕禁用，工作臺未提供具體禁用原因與解除入口；需自行進 AI 助手輸入指令。
- UX FAIL：推送中斷後工作臺仍顯示運轉中／正常／已同步、恢復按鈕可用；直到結案才被最新資料檢查阻擋，訊息合併三種原因且只提供重試，無具體下一步。
- UX FAIL：報告成功頁上方設備摘要仍顯示維修中，下方顯示待結案；舊 AI 排查文字在復機甚至結案後仍使用「目前停止／警報」措辭。復發警報未關聯原事件時，設備故障與「已解除告警」可同頁出現，未說明新舊 occurrence 差異。
- 限制：以上為瀏覽器精確尺寸的遺漏項補測，非每種裝置重新完整跑一遍，也不代表真機觸控、音效或全部原計畫項目通過。

## 2026-12-03 維修工作流 V3 整合進度

- 按最新使用者要求在既有 `feature/maintenance-workflow-refinement` 分支、基準 commit `4ed5a30` 上續作；未建立分支／worktree，未 push、merge 或部署。保留 untracked V3 規格文件及 repo 原有資料。
- 已先建立本機 DB 備份 `data/backups/smartline-pre-v10.dump`。舊 DB 遷移前基線：ADMIN 1、ENGINEER 14、VIEWER 1；帳號 16、事件 93、正式紀錄 106、草稿 30、活動 127、帳號稽核 48。既有密碼雜湊及帳號身份比對使用內部指紋，未將雜湊輸出到文件。
- PASS：V10 在隔離資料庫 `smartline_v10_test_20261203` 還原測試；VIEWER 原位成 OPERATOR，16 個帳號、93 個事件、106 筆正式紀錄、30 份草稿、127 筆活動不變，帳號及密碼雜湊身份比對一致，新增 ROLE_MIGRATION audit event。現存主 DB 亦已由 backend Flyway 套用 V10；現為 ADMIN 1、ENGINEER 14、OPERATOR 1，總帳號／事件／紀錄／草稿／活動為 16／93／106／30／127，帳號事件 49，與遷移前隔離 DB 的帳號與密碼雜湊集合一致。
- PASS：後端整合 `mvn test`，91 tests、0 failures/errors/skipped，Java 21.0.10／Spring Boot 4.2.0。修正聊天確認使用最新草稿版號後重跑通過；角色、MCP、警報服務、工業服務、維修及聊天測試均在該套件內。`CONTROL_PENDING` 摘要與新 occurrence 關聯前置保護已加入該版本。
- 已完成的後端切片：三角色 allowlist 與舊 VIEWER 拒絕、V10 migration、受限報修／事件接手／工作流摘要／續修／交付 gate、回報活動 mine 篩選、一次確認維修報告、報告本次活動來源、模擬警報預覽／確認與恢復回執、Chat/MCP 結案旁路封鎖。新 occurrence 需先明列並由使用者明確確認同批關聯，預覽及控制命令以 occurrence/run/version 綁定。
- PASS：`docker compose up -d --no-deps --build backend`；容器編譯 53 個 production source files，Flyway v10 套用成功，backend process started。只更新本機 backend；DB 與 industrial 未重建，data volumes 保留。
- 文件與 smoke script 已同步 OPERATOR 角色、V3 API 契約及新流程。前端工作仍進行中；web rebuild/start、前後端整合、R01–R18 探索式任務與三個指定 viewport、Impeccable 最終檢查、30 題評估均尚未完成，均為 NOT_RUN（截至此筆記）。不得以先前 V2 測試結果替代。

## 2026-12-03 維修工作流 V3 整合驗收續記

- 分支仍為 `feature/maintenance-workflow-refinement`，本輪基準 `4ed5a30`；未建立 worktree／分支，未 push、merge 或部署。V3 規格文件是使用者提供的 untracked 文件，保留未納入程式碼提交。
- PASS：後端完整 Maven 測試 `backend/./mvnw.cmd -q -DargLine=-javaagent:C:/Users/z0976/.m2/repository/org/mockito/mockito-core/5.24.0/mockito-core-5.24.0.jar test`，93 tests、0 failures/errors/skipped；Java 21.0.10／Spring Boot 4.2.0。新增 `MaintenanceConfirmationServiceTest` 覆蓋 `SAVE_ATTEMPT` 保存待確認成果、事件保持 `IN_REPAIR`、結果意圖不符時拒絕及同 requestId 冪等。
- PASS：前端 `npm run build`（TypeScript + Vite 8.4.1，726 modules）。沿用既有 EquipmentPage 大 chunk 警告（538.87 kB）；未新增依賴。
- PASS：`docker compose build backend web`、`docker compose up -d --no-deps backend web`；DB、backend、industrial、web 均保持運作，DB healthy；本機 `GET /api/auth/csrf` 回 HTTP 200。未重建／刪除 DB volume 或 industrial。
- PASS：使用 backend Maven wrapper 執行 `synthetic-data/generator` 的 `validate`，fixture FK、時間、解析、manifest/hash、scenario 與 30 題 gold 結構檢查通過。原 `scripts/validate/validate.ps1` 依賴環境全域 `mvn` 並在此執行環境找不到 exec plugin；改用 repo wrapper 執行等效 validator 成功，未改動驗證資料。
- PASS：`node scripts/validate/alarm-clear-flow.cjs`、`node scripts/validate/restore-guard-flow.cjs`、`git diff --check`。`impeccable detect frontend/src` 曾以 exit 0 結束但沒有文字輸出，因此不視為乾淨的自動視覺／無障礙報告；UI 仍以實際瀏覽器操作結果評估。
- PASS：舊 DB V10 遷移的隔離還原、帳號 UUID／username／password hash 與歷史集合比對，及新登入 OPERATOR 證據依前一節保留。現行 DB `flyway_schema_history` version 10 success；測試後總帳號／事件／正式紀錄／草稿為 19／94／108／32。三個本機 `qa_v3_*` 合成帳號均已停用、auth_version 遞增並各留下 CREATE/UPDATE 稽核事件；未刪除帳號或歷史。
- PASS：真實本機瀏覽器及 HTTP／DB 維修流程。OPERATOR 報修 `INC-20261203-29ae10be`，ENGINEER 接手並追加工作紀錄；先保存 `MR-20261203-2814112c`（UNKNOWN），事件維持 `IN_REPAIR`，HTTP 同 requestId 重試回同一紀錄且 count=1。使用者其後親自在瀏覽器完成第二次報告 `MR-20261203-2dbeb5ea`（RESOLVED）及交付結案；事件 `CLOSED`，原 UNKNOWN 報告未被修改，兩次處理各自保留紀錄。設備為本機模擬資料，驗收報告內容標示 TEST，未宣稱真實設備已維修。
- UX 開發者探索驗收：從 OPERATOR 快速報修進入工程師工作台、直接追加紀錄與開啟完成面板，不需 AI 或排查清單；無警報且監控 RUNNING/新鮮時，保存 UNKNOWN 後可繼續維修；後續由使用者自行填寫並完成 RESOLVED／交付。維修紀錄深連結顯示報修人、接手者、報告結果與台灣時間；手機 390×844 工作台曾發現底部導覽遮擋主按鈕，已於本輪修正並確認按鈕可見。沒有獨立新手受試者或實體手機測試。
- PASS（版面 smoke、非完整情境）：在完成面板以瀏覽器量測 390×844、1024×768、1440×900、360×800、500×844、768×900；各尺寸 document scrollWidth 與 clientWidth 相同，未見水平溢位。這不是每個尺寸獨立跑完 S04/S09，也不代表鍵盤／實體觸控全通過。
- R01 部分 PASS（舊 DB 遷移／identity/hash／歷史保留已測；fresh DB 與 disabled VIEWER 案例未另跑）；R03 PASS（上述實際 OPERATOR 報修）；R05 PASS（使用者親自完成正常無警報／設備運轉中路徑）；R08 PASS（UNKNOWN 先保存，後續 RESOLVED 新紀錄、交付、結案）；R16 部分 PASS（兩次結果、角色、深連結與 UTC+8 時間可見；分頁／>100 筆及 CLOSED 唯讀矩陣未全跑）。R02、R06、R12、R13、R14 僅有本節列出的 boundary/unit／occurrence／冪等層級證據，其完整 HTTP/MCP 多入口矩陣仍 NOT_RUN。
- NOT_RUN：fresh DB migration bootstrap；完整 R04、R07、R09–R11、R15、R17；S04/S09 各自在 390×844、1024×768、1440×900 的獨立完整任務矩陣；360/500/768 的全部核心頁面；鍵盤焦點／實體手機觸控；獨立新手 UX 研究；30 題模型語義評分與 Gemini/RAG/MCP A/B 對照。既有 V2 的 S09 成績不當成本版 V3 PASS。
- NOT_RUN：VPS 正式部署、commit 後 CI、外部 push/PR；使用者要求的範圍是本機實作與驗收，沒有遠端部署授權。本節記錄為續作狀態，不覆寫此前歷史紀錄。
- 本機程式提交 PASS：`2c0af6c feat: implement V3 industrial maintenance workflow`，父提交為 `4ed5a30`；尚未 push。

## 2026-12-03 V3 完成面板 UX 修補與本機整合續驗

- PASS：完成面板開啟後自動將焦點移至標題並捲動到面板；關閉時焦點回到「工作紀錄」並捲回可操作內容。設備／警報控制入口移至完成面板；串流離線、瀏覽器離線、過期快照均提供具體狀態說明；控制命令等待設備回覆時隱藏解除／復機及「無須復機」提示，避免重複或矛盾訊息。
- PASS：修正工作台主操作區 desktop/mobile CSS selector 與 JSX 不一致，窄版按鈕改為單欄全寬；補上過期快照數量文字、完成面板控制區及狀態提示樣式。
- PASS：`frontend/npm run build`，TypeScript + Vite 8.4.1，726 modules。沿用 EquipmentPage 538.87 kB chunk 警告；未新增依賴。
- PASS：`docker compose build web`、`docker compose up -d --no-deps --force-recreate web`；僅重建 web，沒有操作 DB 或 industrial。新版 container 首頁、工作台 JS/CSS chunk 及 `/api/auth/csrf` 均 HTTP 200；JS bundle 含焦點捲動邏輯。
- PASS（後端既有權限相關限定套件）：33 tests、0 failures/errors/skipped，涵蓋 session/MCP scope 版本失效、OPERATOR 寫入邊界、管理 API／CSRF、警報預覽與恢復拒絕；僅 mock/MockMvc，非 DB/UI E2E。V10 migration runtime 及實際維修路由的完整 OPERATOR 403/CSRF 矩陣仍 NOT_RUN。
- R01 PARTIAL：V10 SQL source 將全部 VIEWER 更新為 OPERATOR，保留 user id、username、密碼 hash、enabled，遞增 auth_version 並寫系統稽核；既有 DB 遷移與前一節保留的 identity/history 比對已通過，但 fresh V1→V10 及 disabled VIEWER 專項未驗證。R02 PARTIAL：上述限定 33 tests 不等於實際路由／DB 授權閉環。
- S09/R09 BLOCKED／NOT_RUN：獨立 QA API 控制流程尚未執行。`.env` 沒有應用程式管理員密碼，現存 `qa_v3_*` 帳號均停用；在沒有授權登入途徑下未建立／重設帳號、未修改 DB、未送控制命令。驗收前後唯讀檢查 VS-001 均為 RUNNING、0 active alarms、0 未結案事件；使用者事件 `INC-20261203-29ae10be` 與其本人 TEST 紀錄未觸碰。
- NOT_RUN：本次 UI 修正後未操作使用者瀏覽器，亦未另跑 Playwright viewport／鍵盤測試；使用者先前的真實事件完成與 TEST 紀錄仍是使用者操作，不作為本次修改的重新驗收證據。新版 web 的完整登入後瀏覽器閉環仍待獨立 QA 帳號與視窗驗收。

## 2026-12-03 V3 S09 API 驗收與警報預覽修正

- S09 真實 API E2E 首輪發現並重現控制 bug：解除預覽回傳獨立隨機 `previewId`，持久化事件卻以另一 `maintenance_activity.id` 保存；confirm 用 previewId 查事件必定 404。修正 `MaintenanceControlService.reserveEvent`，讓 ALARM_CLEAR_PREVIEW 的 payload `previewId` 對應其持久事件 ID，確保重試與確認使用同一回執。
- PASS：修正後完整 Maven suite **93 tests，0 failures/errors/skipped**；Docker backend image 重建並只重啟 backend，DB 與 industrial 未重啟；web/API CSRF readiness HTTP 200。
- PASS：本機 Docker 真實 S09 API E2E。隔離唯一 QA ENGINEER、使用新建 QA incident `INC-20261203-04b910b9`；新預覽 ID、API 回應、activity primary key、payload previewId 完全相同。指定 VS-E001 occurrence `70d02796-c5a6-4b95-8c7e-bfe0bacdf914` 經事件範圍 preview/confirm，解除及 restore 均從 accepted 等至 OBSERVED，再建立正式紀錄 `MR-20261203-0cebb14b` 並完成交付，事件 CLOSED。
- PASS：結束核對設備 VS-001 回到 RUNNING、0 active alarms、快照新鮮、同 simulator runId、PENDING 命令數 0；QA 帳號已停用、`auth_version=1` 並保有 SYSTEM CREATE/UPDATE audit。QA incident、控制與報告歷史保留，沒有刪除資料或 volume。
- PASS：唯讀比對使用者事件 `INC-20261203-29ae10be` 仍為 CLOSED/version 3、0 active linked alarms，正式紀錄仍為使用者自己建立的 TEST 紀錄；本次 E2E 未修改該事件或使用者瀏覽器。
- R09 PARTIAL：API 控制閉環與狀態回報通過，但 completion-panel 控制 UI 的登入後瀏覽器操作、三個指定 viewport／鍵盤焦點實測仍 NOT_RUN；本次不以 API PASS 代稱 UX PASS。隔離瀏覽器建立受阻：CUA `iab` 回報 `Browser is not available: iab`，命名 Chrome 隱藏 session 回報 `Capability is not available: visibility`；因此沒有列舉、讀取或使用使用者既有瀏覽器／cookies，也未新增 QA 資料。R11 斷流／逾時任務及其它既有 NOT_RUN 矩陣維持原狀。

## 2026-12-03 V3 隔離瀏覽器與實際角色路由續驗

- PASS（限定 UI smoke）：改用全新命名 Chrome QA 工作階段，省略環境不支援的 visibility 覆寫後正常登入；沒有取得或使用使用者既有頁籤/cookies。以已結案 QA 事件 `INC-20261203-04b910b9` 開啟完成面板，在 390×844、1024×768、1440×900 三個 viewport，標題均取得焦點且位於視窗內；document scrollWidth 分別為 380/1014/1430，均不大於 innerWidth 390/1024/1440。390×844 返回工作內容後，焦點在工作紀錄標題、捲動完成時標題頂端約 80px；頁面末端正式紀錄連結位於視窗 y=598–646px，沒有固定元素覆蓋。完成後重設 viewport 並關閉臨時頁籤。
- PASS：此瀏覽器驗收使用唯一 `qa_ui_*` ENGINEER，測後 `enabled=false`、`auth_version=1`，CREATE/UPDATE 稽核各一筆；只讀已結案 QA 事件，沒有新建事件或發送控制命令。
- PASS（實際 HTTP R02 限定矩陣）：另以唯一 `qa_role_*` OPERATOR 登入本機 Docker，事件與 workflow GET 200；私人工作草稿 GET、舊事件 PATCH、報告 compose POST、警報解除預覽 POST、復機 POST、管理帳號 GET 均 403；報修 POST 不帶 CSRF 為 403。停用後同一 session 再查事件為 401；QA 帳號保留 CREATE/UPDATE 稽核。這些是真實路由／session 驗證，非 mock ProbeController。
- R09/R18 仍 PARTIAL：此輪實測的是已結案事件的完成面板與版面，未把 S04/S09 各自在三尺寸完整重跑，也未在作用中警報狀態點選前端預覽／確認或做實體觸控。30 題語義評分、fresh DB migration 與 R11 斷流情境仍 NOT_RUN。

## 2026-12-03 V3 真實 S09 畫面閉環與單次結案修正

- PASS（S09 實際 UI）：隔離 Chrome QA ENGINEER 啟動 S09 A 線相機離線，從工作台接手 `INC-20261203-f399f460`，於同頁完成面板選取指定 VS-E001 occurrence、預覽並確認模擬警報解除；命令先 PENDING，再由新設備快照確認解除。沒有透過 AI 指令操作設備。
- FAIL→FIX→PASS：零警報且 VS-001 仍 STOPPED 時，原後端只在事件 RESOLVED 才提供／接受復機，造成完成面板沒有入口，與 V3 S09 驗收路徑衝突。調整 `MaintenanceWorkflowService` 及 `MaintenanceControlService`：IN_REPAIR 可明確確認復機，仍要求 ENGINEER/ADMIN、有效停機快照、零作用中警報、無待確認控制與獨立確認。更新後同一 QA 事件由畫面送出復機，等待回報後顯示 RUNNING／零警報；後續正式 MR `MR-20261203-0d58681f` 與交付完成，事件 CLOSED。
- FAIL→FIX→PASS（正常一次確認）：初次 UI 測試在設備已 RUNNING／零警報時仍選 SAVE_REPAIR，要求再按一次交付。原因是新 MR 建立前 `delivery.canConfirmDelivery` 必為 false；前端改以有效監控、零警報、RUNNING、無新警報及無待確認控制判斷新報告的 COMPLETE_DELIVERY 意圖，後端仍在提交時重新驗全部 gate。新 QA 事件 `INC-20261203-177b0871` 在完成面板顯示「確認完成（含結案）」；按一次後 UI 直接 CLOSED，僅建立一筆 `MR-20261203-80fc281f`，並顯示交付確認。未復機時仍可先 SAVE_REPAIR，復機後只確認交付。
- PASS：`mvn test -q`（Maven/Spring Boot 4.2.0；93 tests、0 failures/errors/skipped）；`frontend/npm run build`（TypeScript + Vite 8.4.1）；`docker compose build backend`、`docker compose build web`，各僅以 `up -d --no-deps --force-recreate` 重建對應容器，DB/industrial 未重啟。沙箱內第一次 Maven test 啟動停滯並中止；以本機權限重跑完整通過。
- PASS（收尾唯讀 DB）：兩筆新 QA 事件皆 CLOSED、各一筆正式 MR；VS-001 為 RUNNING／0 active fault；唯一 `qa_screen_*` 帳號已停用，auth_version=2，CREATE 1 筆、UPDATE 2 筆稽核（第二次 UPDATE 為容器重建後臨時重新登入）。使用者自己的 `INC-20261203-29ae10be` 仍 CLOSED/version 3、兩筆原正式紀錄，未修改或冒認其 TEST。
- R09 PASS（單一實際瀏覽器 S09 情境）；R05 PASS（單一正常設備一次確認情境）。三指定尺寸各自完整 S09/S04、實體觸控、完整鍵盤操作、R11 斷流、新鮮 DB 遷移與 30 題模型語義評分仍 NOT_RUN；不以本節 PASS 擴張為這些矩陣已通過。VPS/外部 push/PR 未執行。

## 2026-12-03 S04 真實 Gemini 意圖檢查

- BLOCKED：執行既有 `python scripts/validate/natural-maintenance-flow.py`，第一句真實 Gemini 呼叫由後端回 HTTP 503 `SERVICE_UNAVAILABLE`；沒有取得模型回覆，R07/S04 意圖回歸及 30 題模型語義評分不能列 PASS。這次不以模擬回覆替代。
- PASS（失敗收尾）：腳本 finally 停用唯一 `qa_natural_*` 帳號，`auth_version=1`；DB 檢查該帳號只有一筆 chat session 且 incident_id 為空，沒有新增維修事件／正式報告。R05 無 AI 手動路徑的已通過結果不受此失敗影響。
- PASS（限定隔離安全測試）：`node scripts/validate/alarm-clear-flow.cjs`、`node scripts/validate/restore-guard-flow.cjs` 均通過；限定 Maven 套件 `IndustrialServiceTest,AlarmClearServiceTest,MaintenanceConfirmationServiceTest,ChatServiceTest,MonitoringServiceTest` 共 39 tests、0 failures/errors/skipped。覆蓋 occurrence 範圍、復機 guard、Chat 不直接結案與既有監控 sequence 邊界；不等於 R11 真實 stale telemetry 或 R13 全入口共用 gate 已通過。兩者端到端仍 NOT_RUN，未暫停現行 industrial 推送。
- PASS（登入頁限定 UX）：隔離 Chrome QA tab 在 360×844、500×844、768×844 的 `scrollWidth` 均等於 viewport 寬；768px Tab 依序聚焦帳號、密碼、登入鍵，控制項可見。此項不代表 R18 登入後工作台／完成面板鍵盤及各尺寸完整任務通過；因沒有另建 QA 帳號，本輪這些部分仍 NOT_RUN。
- PASS（R01 fresh DB）：獨立 `smartline-ops-r01-fresh-20261203` PostgreSQL 容器上，Flyway 從空 schema 套用 V1–V10 共 10 個成功 migration，Hibernate schema validation 通過；role constraint 只允許 OPERATOR/ENGINEER/ADMIN，嘗試新增 VIEWER 得 check_violation。Spring context 隨後因獨立啟動設定欠 AuthenticationConfiguration bean 而停止；migration/資料庫檢查已先完成，不能視為完整 app 啟動 PASS。
- PASS（R01 含 disabled 舊帳號 upgrade）：同一獨立容器的另一 DB 先套用 V1–V9，建立啟用與停用各一個 synthetic VIEWER、ENGINEER/ADMIN 及兩條舊帳號 CREATE audit，再套用 V10。兩個 VIEWER 原 UUID/username/hash/enabled 保留，改為 OPERATOR、auth_version 各 +1；ENGINEER/ADMIN 核對欄位不變；兩條舊 audit 不變，另增兩條 ROLE_MIGRATION audit；新 VIEWER 插入遭 constraint 拒絕。獨立容器已停止，未接觸既有 DB/industrial 或 repo 掛載；image 自帶 volume 宣告使容器有專屬匿名 volume，依不刪 volume 規則保留該已停止測試容器與 volume。

## 2026-12-03 V3 R10 待交付實際畫面驗收

- PASS：隔離 QA ENGINEER 從模擬頁啟動既有 S09 A 線相機離線，工作台建立並接手 `INC-20261203-b268de16`。同頁完成區只選指定 VS-E001 occurrence（畫面前綴 `95fa81e1`）預覽、確認清除；設備回報 0 警報但仍 STOPPED。填寫本次實際模擬操作、選已排除後，按「儲存維修成果・等待交付」建立 `MR-20261203-4ca4f2fa`，事件為待交付、交付結案鈕停用。
- PASS：重新載入同一工作台直接看到原 MR 及交付區，沒有重填報告或返回 AI。明確確認模擬復機後，控制命令先 PENDING，再由新快照確認 VS-001 RUNNING、0 警報；按一次「確認交付並結案」後事件 CLOSED。DB 只查到該事件 **1 筆 MR**，沒有建立第二份；QA 帳號已停用，`auth_version=1`，設備最終 RUNNING／0 active faults。
- R10 單一實際瀏覽器路徑 PASS；尚未將此事件在三指定 viewport 各自獨立重跑，也未執行實體觸控，不擴張為 R18 完整 PASS。

## 2026-12-04 V3 R04/R06/R14 隔離續驗

- PASS：`python scripts/validate/r04-r06-isolated.py` 以唯一臨時 OPERATOR 與兩名 ENGINEER、正常 RB-001 真實 HTTP/DB 執行。兩人並行報修只建立一個 INC、兩筆各自報修活動；相同 clientRequestId 回同一事件及活動，不同內容遭 409；工程師同 key 雙擊只保留首次 startedAt／指派與一筆接手狀態活動，另一工程師接續不覆蓋指派。NOTE 真實寫入，同 clientEventId 重送回同一活動，不同內容遭 409；已同步 NOTE 帶入草稿。測試事件 `INC-20261204-c9cb03ac` 從正式 API 完成交付並 CLOSED，QA 帳號均於 finally 停用。前兩次腳本因自身 tuple/欄位假設錯誤中止；第一次未建立事件，第二次留下的唯一 QA OPEN 事件 `INC-20261204-e5fa2faf` 已透過正式 API 建 MR 並 CLOSED，清理帳號停用，不當成產品 FAIL。
- PASS（R14 限定單元）：`mvn '-Dtest=MaintenanceConfirmationServiceTest' test -q`，4 tests、0 failures/errors/skipped。新增測試覆蓋正式 MR 已建立但 feedback 失敗後重試沿用原 record，以及交付回應遺失後同 requestId/recordId 重試；尚未以真實 MCP/DB 故障注入證明所有部分成功分支。
- FIX（R06 使用者輸入保護）：`WorkspacePage` 原本即使 HTTP 4xx 或本機暫存失敗也清空 NOTE 欄位。現在 `pushActivity` 只在伺服器成功或本機 outbox 成功後回 true，表單才清空；錯誤時保留原文字與編輯狀態。`frontend/npm run build` 與 `docker compose build web`、僅 web `up -d --no-deps --force-recreate` PASS。失敗情境的瀏覽器端實際輸入保留尚未另跑，列 PARTIAL；實體語音與離線 reconnect UI 仍 NOT_RUN。

## 2026-12-04 V3 Gemini 契約與驗收續記

- FAIL→FIX（限定）：真實 Gemini 首輪曾因 `ChatService.RESPONSE_SCHEMA` 允許 `REPORT_REQUEST`、`QUERY_WORKFLOW`、`description`，後端 validator 卻拒絕而回 503；已同步 validator 及一次修復提示。修正後真實 Gemini 成功建立隔離 QA 報修，歧義「風熱不良」保留未確認並詢問，更正內容帶入同一草稿；詢問而否定提交未建立正式 MR。第二輪發現已填值被 acknowledgement flag 誤顯示成「需要補充」；已改為可在完整草稿核對後一次確認，並以先前呈現的 draft version 防止跨裝置舊確認。新增的 PostgreSQL JSONB `?` 運算子曾被 JDBC 視為參數而導致 409，已改為 `jsonb_exists`；實際 DB 唯讀查詢成功。**修正後未再執行最終 Gemini→MR→交付完整閉環，不能列 PASS。**
- PASS：`backend/./mvnw.cmd -q test`，96 tests、0 failures/errors/skipped；`docker compose build backend` 成功，僅重建本機 backend，DB/industrial 未重建。最後的 JSONB 修正經實際 PostgreSQL 唯讀查詢成功，完整聊天確認仍 NOT_RUN。
- PASS（隔離 QA 收尾）：失敗驗收留下的 `INC-20261204-7605d77a`、`INC-20261204-4ba56012`、`INC-20261204-e6cd0df8` 均由獨立工程師清理帳號透過正式 API 各保存 MR 並完成交付結案；三筆 QA 歷史保留，清理帳號停用。唯讀核對 2026-12-04 新建事件沒有未結案項目，`qa_natural_*` 沒有啟用帳號。使用者事件 `INC-20261203-29ae10be` 仍 CLOSED/version 3、2 筆原 MR，未修改。
- 使用者指示：前兩筆失敗驗收不再重做。兩筆 QA 事件已安全收尾；Gemini 首輪語意穩定性、最終聊天確認的真實閉環與 30 題 A/B/C 語義評分保留 FAIL／NOT_RUN，不以單元測試或之前版本的 PASS 取代。
- 仍待驗收：R11 真實 stale/斷流/命令延遲、R13 REST/MCP/legacy 同 gate、R15 跨入口 canonical 與版本衝突、R16 >100 筆/舊連結/CLOSED 唯讀全矩陣、R17 真實 AI/MCP 故障、R18 三指定 viewport 的 S04/S09 各自完整任務及鍵盤/觸控；R06 離線/語音/失敗後保留輸入，R14 真實部分成功故障注入，S04 全流程與 30 題評分。實體設備觸控與獨立新手研究仍 NOT_RUN。未 push、merge 或部署。

## 2026-12-04 V3 其餘隔離 API 驗收

- R11/R13 PARTIAL PASS：`python -u scripts/validate/r11-r13-isolated.py` 真實 HTTP/DB 15 項斷言通過。RB-001 隔離 QA `INC-20261204-2f056804` 在無 MR 時交付 409、未明確人工確認 400；保存 RESOLVED MR 後暫停 industrial 推送 19 秒，workflow 顯示 STALE、交付不可用，DB `observed_at` 未被 heartbeat 延長，直接 POST 交付 409 並具體說明逾時。解除暫停後新快照 FRESH，正式 API 交付結案。QA 帳號停用、事件 CLOSED。控制命令延遲及前端 stale UI 未跑；R13 MCP/Chat/legacy、警報/STOPPED/新變化全矩陣仍 NOT_RUN。
- R15/R16 PARTIAL PASS：`python -u scripts/validate/r15-r16-isolated.py` 真實 HTTP/DB 30 項斷言通過。119 筆既有 MR 以 50/50/19 三頁取得，總數與去重一致；舊 INC/MR 編號 resolve 與舊 MR GET 通過。OPERATOR mine filter、報修活動來源，同工程師重進工作台沿用 canonical 草稿；另一工程師不能讀，舊 version PATCH 409 且人工稿不被覆蓋。隔離 QA `INC-20261204-3bb9ce04` 正式一筆 `MR-20261204-12ff6305` 後交付 CLOSED，CLOSED 建草稿/狀態回退 409；三個 QA 帳號停用，使用者事件未修改。AI+工作台共用草稿、AI 候選、legacy alternate、紀錄中心 UI/時間視覺仍 NOT_RUN。
- R12 PARTIAL PASS：`python -u scripts/validate/r12-occurrence-isolated.py` 在隔離 QA 模擬事件 `INC-20261204-567e54b6`、`INC-20261204-02d84495` 驗證 VS-E001 舊 occurrence `8d162f26` 預覽後解除，再次觸發得新 occurrence `1bddd4b8`；舊 preview confirm 409、新警報維持 ACTIVE，workflow 將原已解除關聯與新作用中項目分列。清除／復機後第一事件正式 MR+CLOSED，再次觸發第三 occurrence `3afc2b3a` 建立新事件 ID；第二事件亦正式 MR+CLOSED。最終 VS-001/RB-001 RUNNING、0 active faults；兩筆 QA 事件各 1 MR、帳號停用，使用者事件仍 CLOSED/2 MR。完整 UI 復發任務尚 NOT_RUN。


## 2026-12-04 GPT GitHub 接手：第一批工作流修正（待本機驗證）
- 基準 2779ee9；使用者授權直接提交指定 feature 分支，未改 main、未部署。新增精確 occurrence 核對與同頁續修；工作台使用未結案分組分頁；設備控制移至設備區、一次確認後僅在預覽一致時送出；情境 blocker、失效狀態停用操作、報告顯式替換／還原及實際交付狀態提示。
- 未執行 Maven、npm build、Docker、瀏覽器、Gemini、DB 或控制命令；本次所有新增改動的驗收均 NOT_RUN。由 Codex 本機接續，不重跑使用者已禁止的兩筆 Gemini 失敗驗收。
- 尚未完成：報修端與新警報關聯完整解耦、獨立異常轉派、多候選持久化、接手原子化、智慧報修狀態、完整工作台優先級、草稿三方合併、報告載入優化、內嵌 AI、對話分頁、SSE 精細事件及管理總覽。密碼政策與歷史不改。


## 2026-12-04 GPT GitHub 接手：報修入口與跨頁資料修正
- 既有事件報修及追加觀察不再自動關聯新警報；工程師在工作台精確核對。設備入口先查既有案件，再依狀態接手或直接進入，避免重複新增報修活動。監控與設備頁可查看既有進度，無警報可回報描述，設備明細持續更新且趨勢查詢失敗不遮蔽設備資料。聊天晚到的回覆／重讀只更新原 session；移除同一問題重複查詢指定事件的 MCP 呼叫。
- 新增改動尚未編譯或實測（NOT_RUN）；多候選回報耐久待核對佇列、獨立異常轉派、完整跨入口確認及工作台／AI／效能後續切片未完成。請 Codex 依 Hands-off 文件接續，不重跑禁止的兩筆 Gemini 失敗驗收。


## 2026-12-04 GPT GitHub 接手：報告來源與等待狀態
- 報告使用本輪尚未形成 MR 的工作來源 API，不再於編輯器開啟前逐頁拉取所有活動；來源在編輯器之外非同步載入。AI 整理正文只接受實際 NOTE/CHECK_RESULT，不把 REPORT_REQUESTED 當已完成動作。復用外層 workflow；控制待回覆／暫時無法刷新 workflow 時保留草稿編輯，暫停正式確認。
- 驗收 NOT_RUN：尚未執行編譯、瀏覽器或實際控制。草稿三方合併、離頁耐久寫入、AI 內嵌、報告來源完整一致性與其他後續切片仍需 Codex 驗證／接續。


## 2026-12-04 GPT GitHub 接手：聊天歷史與上下文
- 舊 GET chat messages 預設 asc 保留；新前端 order=desc 先取最新 100 則，再按需載入較舊訊息、去重及保持捲動位置；會話清單可繼續分頁。切換會話更新設備、草稿、確認結果及未送出輸入的所屬會話。晚到回覆與失敗重讀按原 session 隔離。
- 編譯、單元及實際長對話／多會話操作驗收均 NOT_RUN。此為第一批 GitHub 程式修正，不代表 Hands-off 全部切片完成。


## 2026-12-04 GPT GitHub 續作：任務優先級、管理視角及就地 AI
- 事件摘要新增實際負責人；工作台按緊急待接手、本人維修、其他待接手／處理中及待交付分組；ADMIN 監控頁新增例外列表。工作台按需展開既有 AssistantPage，保留同一實例及案件上下文，輸入文字可經共用 NOTE 路徑保存，不新增草稿系統。
- 本批尚未本機建置或驗收（NOT_RUN）。上一版 e3a71df GitHub CI run 22 成功，不替代此批驗收。AI 語意自動辨識新增 NOTE 仍需接續。


## 2026-12-04 GPT GitHub 續作：草稿三方比對
- IndexedDB 草稿保存共同基準；新舊裝置同時修改不同自由文字欄位時自動合併並依遠端版本重新同步。受保護欄位、確認旗標、缺乏共同基準及真衝突保留人工差異核對；不覆蓋正式 MR。同步期間新輸入保留本機副本。
- 本次未執行本機編譯、IndexedDB 離線／衝突或並行操作驗收（NOT_RUN）。同欄位人工編輯合併及完整離頁耐久性需再驗證。


## 2026-12-04 GPT GitHub 續作：多候選設備回報
- 新增向前相容 V11 pending_equipment_reports，原始觀察/occurrence/候選/回報者/冪等鍵保留；多候選回報回 202 不迫 OPERATOR 選工單。工程師工作台核對並交易歸屬，OPERATOR 我的報修追蹤；Chat 使用相同回應。保留歷史與權限。
- migration、編譯、真實 DB/並行及 UI 尚未驗收（NOT_RUN）；若候選全已結案需先建立合法新事件再歸屬。未執行正式 migration。


## 2026-12-04 GPT GitHub 續作：獨立異常分流
- 支援選定未歸屬警報分流至新待接手或同設備既有案件；完整新警報基準與選定子集、版本、冪等、交易及雙向歷史。其他案件已認領警報不重複要求關聯。工作台只解除本案警報；同設備跨案件共用在途控制與整體設備恢復/結案 gate，預覽仍重驗整台設備新增 occurrence。
- 新增控制與多案件交易競態、DB、瀏覽器均 NOT_RUN；不得視為安全驗收 PASS。


## 2026-12-04 GPT GitHub 續作：精細同步
- 工業快照事件附設備碼、只有 active 集合變化才發布 alarm.changed；維修變動以 DB 已提交摘要偵測（3 秒），通知同設備的 REST/Chat/MCP 讀模型。監控與工作台首頁依資料種類分開更新、合併在途請求；設備明細依設備過濾；工作區一般監控更新不再固定讀全部歷程；保留斷線輪詢及低頻對帳。設備明細歷史頁移除重讀全產線。
- SSE/DB 查詢頻率、跨角色時效、in-flight 競態及建置均 NOT_RUN；效能改善未量測。


## 2026-12-04 GPT GitHub 續作：AI 快速讀取與工作紀錄
- 明確完整匹配的設備狀態／已綁定案件進度直接查真實 MCP 或共用 workflow，不必呼叫 Gemini；設備詳情已有 activeAlarms 時重用，其他語意維持證據及模型流程。新增自然語言工作紀錄候選與人工核對保存，沿用 NOTE 冪等 API。
- 本機建置、Gemini 語意、快取命中／耗時及瀏覽器驗證 NOT_RUN；未以固定字詞授權任何寫入。


## 2026-12-04 GPT GitHub 續作：整合邊界收斂
- 無現行候選的設備回報可在工作台直接建立新案件及歸屬原觀察，保留原時間；不暗中把後發警報當舊回報。分流至待交付案件自動回到處理中，保留原 MR；重送核對目的版本。報修／接手鎖順序一致，草稿確認旗標衝突保留人工核對，活動與監控回覆各自核對世代。
- 本機及 E2E 驗證仍 NOT_RUN，交由 Codex 驗證全部新增與既有回歸；未重跑先前禁止的 Gemini 案例。


## 2026-12-05 GPT 前端視覺重整
- 延續 d92e2b5 原分支。工作台首頁改優先隊列雙欄，案件頁改設備／工作兩欄、頂部狀態與操作列，完成報告優先顯示、AI 收合保留實例、內嵌 AI 不再重複獨立對話側欄與設備選擇，來源逐層展開；監控摘要前移、統一全域色彩、字級、間距、按鈕與 RWD。保留所有既有 API、狀態、安全條件及密碼規則。
- 依目前開啟的工作台文字與 repo JSX/CSS 判斷；本環境未取得真實畫面像素，也無法從容器 clone 私有 repo。此批實際 React 渲染、桌機／手機驗收 NOT_RUN，CI 結果不可代替視覺驗收。

- 另以抽取本批主要版型 CSS 與代表性靜態 HTML 樣稿，在 Chromium 1440×900、1024×768、390×844 渲染核對；修正手機工具列寬度，樣稿最終三尺寸 scrollWidth 等於 viewport。此非完整 React 頁面、非真實 API 或 RWD 驗收。手機 AI 展開定位及導覽高亮修正尚待完整應用驗證。

## 2026-12-05 角色導向全站前端重構
- 以使用者確認的新設計為唯一方向：Modern Industrial SaaS、淺色工作區＋深色側欄、可收合情境 AI 面板、手機任務專注模式。基準 3bb03db；直接續作 `feature/maintenance-workflow-refinement`，未合併 main、未部署。
- 84cd342：依角色建立專屬首頁、共用導覽設定、管理總覽、現場設備卡片、維修紀錄桌面表格及共用設備數值元件。
- 9dedfb7：拆分任務首頁及案件工作區、即時設備量測與趨勢、持續可用的工作紀錄輸入、獨立且保留對話狀態的 AI 側面板、管理清單與情境式工作區。
- 703de8e：統一樣式入口、語意色與角色資訊密度，樣式按共用元件與功能域拆分至 frontend/src/ui/；手機案件操作列替代全域底部導覽。既有 API、安全條件、報修與正式紀錄規則不變。
- bf4127f：刪除已無作用的舊樣式檔及引用，首頁獨立 lazy load，管理案件手機卡片，無未結案案件的故障設備提醒。
- 驗證：703de8e 的 GitHub Actions run 47387394078 verify job SUCCESS（後端、前端建置及 audit、合成資料、工業啟動語法皆成功）；映像發布於查詢時仍執行中。bf4127f 的 run 47388232854 於查詢時尚執行中，不得宣稱通過。
- 實際 React 登入後視覺比對、三角色真實資料操作、手機／平板／桌面瀏覽器驗收 NOT_RUN。本環境未連上使用者本機 Docker、資料庫及私有 repo 的本機工作樹；不得以 CI 編譯成功替代上述驗收或宣稱成品已達示意圖品質。未執行資料庫 migration、設備控制或 Gemini 問答。

## 2026-12-05 Fluid Workspace 重新設計（進行中）
- 使用者確認情境式導覽、持續累積最後核對，允許重建前端及必要 API 調整，保留現有業務規則、安全、資料。延續 feature/maintenance-workflow-refinement，未改 main，未部署。
- 3747261 / 22ddc2f：AI 整理以正在編輯的正文為唯一來源；採用更新同一正文；原因候選、草稿恢復、版本同步與語音取消保護。移除後端不再使用的無正文舊整理方法與回傳統計欄位，保留其他仍服務於聊天、MCP、歷史及控制的 API。
- bce921d：工廠設備畫布、同頁設備 inspector、現場單一設備清單、設備 SVG、精簡角色導覽與新版 token。
- 190c954：工作、設備、AI、成果情境檢視；切換保留草稿元件；核對前保存未送出文字，帶入新增工作紀錄；手機情境 dock 與成果正文優先布局配合樣式整合。
- 本次尚無真實 React/後端/瀏覽器實測結果；CI 尚待本批提交後確認。未完成跨裝置草稿、語音、真實 Gemini、資料庫、三角色實際操作及視覺保真度驗收。不可將程式提交當作產品驗收通過。
- 前版 f6e378b 的 GitHub Actions verify job 已通過（後端、前端、合成資料及工業啟動程式語法）；本次新清理提交仍須重新執行 CI。
- 後端清理：移除不再使用的直接寫入正式紀錄 POST /api/maintenance/records、專用 createRecord/冪等查重及 payload 比對；保留共用草稿確認的正式紀錄持久化與既有歷史資料。API 合約及本機真實報告 smoke script 已改用目前正文及正式確認 intent。既有其他 API（MCP、聊天、警報控制、歷史及測試腳本仍使用）保留；未執行刪表或資料移轉。新增最小正文一致性回歸測試，待 CI 實際執行。

### 2026-12-05 文件同步與 CI 證據

2026-12-05 Fluid Workspace（現行分支：`feature/maintenance-workflow-refinement`）。程式基準 `7c2bdf1`；CI run [47404607154](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47404607154) 的 verify 與 publish-images 均成功。尚未執行此版真實登入、三角色端到端操作、實機視覺比對、Gemini／DB／語音整合或正式部署。
- 已核對 run 47404607154：後端 package、前端 npm ci/build/正文回歸測試/audit、合成資料及工業語法檢查所在 verify job 全數 success；Backend、Industrial、Web 私有 GHCR 發布 job success。並非實機驗收。
- 更新 AGENTS、README、執行契約、交接、API、展示手冊、依賴／部署、現行 UI/UX 規格及歷史原型標示；不修改程式與資料庫。舊規格保留為歷史，不再指示代理重新實作過時 UI。
- 本輪文檔提交未改動功能或依賴；新提交若觸發 CI，以該提交的 Actions 結果為準，不借用 7c2bdf1 的成功狀態。真實操作與視覺驗收仍 NOT_RUN。

## 2026-12-05 本機 V11 啟動故障修復
- 使用者 Docker 日誌：Flyway V11 applied checksum -1525832317、resolved -1932596972，DB 連線正常，但 Flyway 初始化失敗連帶阻止 JdbcTemplate、MCP registry/filter 與 Tomcat 啟動。Git V11 路徑歷史只有 15b24f0，逐行 UTF-8 CRC32 實算 -1932596972；舊本機 migration 原文未取得，不猜測其 SQL。
- 保留 canonical V11，不停用 Flyway 驗證、不清空資料、不使用全域 repair。新增本機 repair-v11-checksum.ps1：停止 backend、pg_dump 並保留備份、交易內建立 canonical 比較表、核對欄位/約束/索引與其他結構，僅已知 checksum 且結構一致時更新 V11 單一歷史列；不一致或未知 checksum 直接回滾。正式端不自動執行。
- 新增隔離 PostgreSQL 17 CI 驗證：已知 checksum、重跑、資料保留、schema drift/未知 checksum 拒絕。提交時 CI 與使用者本機重啟尚未驗證，勿宣稱後端已恢復。

## 2026-12-05 Migration 根因更正（BLOCKED：本機原文尚未取得）
- 先前修復腳本已成功備份本機 DB，前置檢查拒絕並回滾，未修改資料。
- 使用者提供真實 Flyway 歷史：V11 equipment_maintenance_requests -1525832317；V12 chat_message_requests -994557346；V13 pending_equipment_reports -1932596972。遠端缺少前兩份，最後一份錯編為 V11。此為兩套 migration 編排未整合，不適用 checksum reconciliation。
- GitHub 現有分支、相關舊提交／PR 與可取得的附件均未找到原始 V11/V12。已撤除錯誤 repair 腳本及其隔離測試。新增本機原文還原程序與 CI migration-history gate：驗證既有 V1–V13 檔名與 checksum，缺原文時拒絕發布。未找回原始檔前不移動遠端 migration，避免提交不完整歷史。
- 尚未執行本機原文還原或實際 Flyway 啟動。既有 DB 歷史不需變更，其他環境須獨立核對。


### Migration 歷史原文已還原
- 本機 recovery 程序從 Git／建置產物找回原始 V11、V12、V13，V1-V13 檔名與 Flyway checksum 均通過與已知資料庫歷史比對。
- 未修改 flyway_schema_history、未執行任何 SQL、未刪除資料；實際 Flyway 啟動與本機後端運作仍須驗證。


## Fluid Workspace 全站剩餘頁面重構與驗收
- 基準 3b548a9，V1–V13 migration 原文保留不變。本輪重構登入、知識文件、模擬控制、帳號管理、我的報修、歷史紀錄與明細、設備明細、獨立 AI 及角色任務首頁，共用品牌與狀態。知識文件搜尋與分類由資料庫完整篩選及分頁；保留舊 GET 無條件查詢的相容性。
- 同案件 AI 成果入口回到原工作區，手機對話歷史可收合，IME Enter 不誤送；設備切換清除舊情境，資料失效不宣稱正常。未刪除業務功能與資料、未部署。
- 新增隔離 GitHub Actions browser-acceptance：真實 Compose、角色登入、頁面路由、1440/1024/390 寬度、報修、接手、正文帶入、原因擷取、手機切換與正式 MR 一致性；保存實際截圖及逐項 JSON；發布需通過此 gate。此提交寫入時尚未取得 CI 結果，不能稱 PASS。真實 Gemini/語音／真人可用性及正式端仍 NOT_RUN。


### 實作完整性與程式邏輯稽核（2026-12-05）
- 本輪不是以測試代替實作核對。逐項追蹤報告來源、草稿、確認、設備、歷程、任務與監控資料的實際程式。修正既有草稿漏帶入新增來源（持久化來源 ID；舊草稿提供核對）、排查補充遺漏、正文前後端上限不一致、草稿初始快照誤標已儲存、記憶體暫存讀取、歷程 50 筆截斷、設備及案件路由狀態隔離、監控及任務讀取失效誤判。移除聊天草稿提前更新正式案件根因的副作用；最終正式確認仍由既有後端服務執行。
- 尚未逐項完成示意圖實際畫面比對、所有角色及錯誤分支驗收、真實 Gemini/語音。新提交的 CI 與實際執行結果需獨立核對；不得宣稱無缺陷或全站驗收已完成。

- 複核修正：舊草稿來源以完整文字區段判斷，不以子字串把「未完成」當成「完成」；完整來源可升級追蹤，有未核對的舊來源時須先選擇保留正文或補入。新增相關回歸案例，尚未取得此提交的執行結果。

- 正式確認邏輯稽核：首次確認先比對請求草稿版本，拒絕替換成未經使用者核對的最新版本；正式 MR 寫入鎖定案件並要求維修中，同交易更新正式根因。既有已建立紀錄的續作路徑保留。切回成果頁重新讀取伺服器草稿，未同步修改依原衝突保護，不直接覆蓋。


## 2026-12-05 核心資料完整性修正（靜態實作）
- 聊天確認只允許上次展示的草稿 ID/版本，不合併確認當輪模型候選；已寫入 MR 的草稿不可再編輯、取消或換案件，回饋部分成功可續作。
- 正式確認持案件鎖核對來源，將實際核對的來源 ID 寫入 RECORD_CONFIRMED，未核對的活動仍屬待核對來源；歷史無來源 ID 的紀錄沿用舊切點，不改歷史資料。
- V14 新增 report_notes，舊 MR 維持歷史讀取相容；新增 MR 保留正文與補充的獨立欄位及正確來源。已完成狀態以歷史紀錄識別，避免續修造成舊 MR 被重新結算。
- 依使用者要求，本批不執行測試、建置或 CI 啟動問題修正；尚未驗證實際 migration/運行。未部署。


### 2026-12-05 稽核缺陷修正（第二階段，靜態實作）
- 共用設備新鮮度判定、未知設備型號 RAG 拒絕跨型號搜尋；設備明細定期刷新趨勢、分離量測軸、序號防止舊查詢覆蓋新查詢；警報完整分頁。
- 報修來源獨立查詢、維修明細載入/失敗/空資料分離、鍵盤頁籤操作、逾時設備明確標示；共用即時聽寫、正式紀錄續作、草稿差異人類可讀、登入返回原頁與登出失敗提示、知識來源精確文件連結。
- 未執行建置、測試、瀏覽器操作或正式部署；不修既有 CI 啟動失敗。全站完整驗收仍待後續階段，不得視為通過。

- 交付合併操作：將已核對案件版本綁入確認 token，MR 寫入時持鎖比對，保存 MR 同交易版本收據；只用該收據與本次狀態轉換所得版本交付，不以最新版本代替人工核對。歷史已完成成果不再次轉換狀態。


## 2026-12-05 第五階段靜態驗收
- 起點 7aa3fea，修正基準 2d4b376。六筆程式修正及部分複核；詳見 [ACCEPTANCE_REPORT.md](ACCEPTANCE_REPORT.md) 與 [REQUIREMENTS_TRACEABILITY.md](REQUIREMENTS_TRACEABILITY.md)。七維度整體 NOT VERIFIED。未主動執行測試、建置、啟動、CI 修正或部署。

- 補充複核：驗收報告列 O01–O04 具體缺口（控制回執、MR 續作接管、跨重載未提交文字、全站 CSS）；O05 為原排除 CI 啟動問題。保留 NOT VERIFIED 整體狀態，不宣稱 P0/P1/P2 全部關閉。需求追溯矩陣另補原始 E01–E20，全部動態 NOT_RUN。

## 2026-12-05 第五階段第二輪
由 ae17d5a 續作，程式碼基準 662edac。完成 O01–O04 的針對性實作修正及產品層無 Gemini 金鑰的降級配置；新增 V15 設備控制回執與 V16 原提交續作稽核，均未執行。直接核對 seed 資料筆數、19 種 ID 關聯及 FUXA 資產結構。詳見 [驗收報告](ACCEPTANCE_REPORT.md) 第二輪修正。仍有控制回執中斷/未知終態 O07 及 MR 續作期間版本/工作來源變動 O08，且全站需求與核准視覺未完整複核。第五階段尚未通過；未主動測試、建置、部署，未變更 main 或 CI workflow。

## 2026-12-05 第五階段第三輪：需求優先、控制及續作競態修正
- 依使用者要求先重新核對原始需求與現行增量，再檢視功能、程式邏輯、異常、架構；FUXA 初始化及實際運作暫不檢查。程式提交：40a750e（MR 過時處置）、9119ce5（控制持久終態及封存）、6c83b68（回執交易邊界、完整核對 payload、AI 返回情境）。
- O07/O08 已有針對性修正及指定靜態條件證據。工業端需同步更新協定，未實際啟動／驗證。無新增 migration 或服務，未更改 V1–V16、main 或 CI workflow；未主動執行建置、測試、瀏覽器、資料庫遷移或部署。
- 第五階段整體仍 NOT VERIFIED / 未通過：全需求逐項閉環、完整程式分支與真實視覺證據未齊。不得以部分程式修正宣稱全站驗收 PASS。詳見 ACCEPTANCE_REPORT.md。

## 2026-12-05 第五階段第四輪

- 程式提交 0b8456c、eeaaad0、2a8bc6e：修正來源集合差異、手動選填欄位、草稿回饋冪等與續作、整數驗證、MCP 帳號與權限版號、文件登記後排程失敗、索引恢復與模型隔離、文件定位及來源 ID。
- 依原契約重新恢復停機分鐘與起訖差值一致規則；沒有新增 migration 或服務。SeedDataLoader 測試 fixture 隨依賴調整，未執行測試。未變更 main、CI workflow、既有 V1–V16，不部署。
- 第五階段完整驗收仍 NOT VERIFIED；FUXA 初始化／真實運作 DEFERRED。指定缺陷證據、範圍與未驗證門檻見 ACCEPTANCE_REPORT.md 第四輪。

## 2026-12-05 第五階段第五輪續作

程式提交 0572e90：控制命令預留時重新鎖定核對案件、設備與快照、回執操作者及命令 ID；MCP 復機使用共用控制回執；歷史文件索引重建不自動升版且保留 READY。詳見 ACCEPTANCE_REPORT.md 第五輪。未改 migration、CI workflow 或 main；未執行建置、測試或部署。FUXA 初始化/實際運作 DEFERRED；整體第五階段仍 NOT VERIFIED。

## 2026-12-05 登入品牌 favicon 與 CX33 更新
- 功能分支 `codex/add-favicon`，程式提交 `5b07d0a`：新增 `frontend/public/favicon.svg`，沿用登入頁品牌圖示的波形、色彩、比例與圓角；`frontend/index.html` 宣告 SVG favicon。
- 使用者明確授權同步更新 CX33。僅更新 `/opt/smartline-ops` 的 Web 映像至 `smartline-ops-web:5b07d0a25a50d1e6164fffe4709bfeb3080ec917`；Backend／Industrial 保持 `cfe917a`，DB 未重啟、未修改資料。原 overlay 保存在 `backups/compose.cx33.before-favicon.yaml`。
- PASS：`npm run build`（TypeScript＋Vite）、Web Docker build、`git diff --check`、Impeccable detector（無發現）、主機 `nginx -t`、正式 HTTPS 首頁 favicon 宣告、`/favicon.svg` HTTP 200／image/svg+xml／位元組與原始檔一致、CSRF API。既有大型 chunk 提醒仍在，不影響建置成功。
- 部署網址：https://159.69.186.207:9443/ 。部署結果另存 `data/deployment-cx33/favicon-results.json`（本機忽略工件）及主機 deployment 目錄。
- NOT_RUN：瀏覽器圖示實際顯示、完整角色流程、Gemini／語音／E2E。本次未推送功能分支或修改 Git main；下一步可依授權另行發布此功能分支及整合 main。


## 系統架構與基礎設施 HTML（文件交付）
- 本機基準 `507a62a`，現有分支 `codex/add-favicon`；原工作樹乾淨，本輪僅新增架構文件並追加本節。未切換分支、提交、推送、合併或部署。
- 新增 [系統架構與基礎設施](architecture/smartline-ops-architecture-overview.html)，單一自包含 HTML，內含兩張 1600×900 inline SVG。依使用者指定 Office Service Desk 參考檔沿用淺灰、深藍、青綠、卡片、字型堆疊與流程列格式；未改動技能安裝目錄或其他專案。
- 系統圖依本機原始碼與最新 LLM 查詢規格：保留 quickRead、LLM 自選 RAG／MCP、同 JVM 真正私有 Streamable HTTP MCP、共用資料與人工正式確認。合併呈現後端領域模組與資料表，省略逐項 REST 路由、欄位及每台設備拓樸。
- 基礎設施圖依 Compose／Nginx／CI 及已保存部署紀錄，明確區分正式 9443 入口與 repo 80／443 模板，標註 Web `5b07d0a`、Backend／Industrial `cfe917a` 與本機程式基準不同。未即時連線主機；入口 overlay、TLS 終結位置、自動備份／還原／續期未於本輪核對。
- PASS：`python <diagram-design>/scripts/self_check.py docs/architecture/smartline-ops-architecture-overview.html`；`python <diagram-design>/scripts/verify_geometry.py docs/architecture/smartline-ops-architecture-overview.html`（0 finding）；`git diff --check`。Python 3.13.5。
- NOT_RUN：依現行專案限制，不做截圖、瀏覽器 E2E 或視覺驗收；實際字型解析與渲染尚未視覺核對。純文件變更，未重跑應用編譯／測試、Gemini 或主機檢查。
- `git fetch origin` 無法寫入 `.git/FETCH_HEAD`（Permission denied）；以本機現有檔案及已保存證據製圖，未宣稱核對最新遠端。下一步由使用者檢視 HTML 的版型與內容。


## 2026-12-06 架構 HTML 滿寬單頁調整
- 依使用者最後修正「可以上下捲動，但不要左右捲動」，保留同一 HTML 的架構與基礎設施兩個區段，移除 SVG 的 1600px 最小寬度及區段水平捲動，改為 width/max-width 100%、min-width 0、等比例縮放。頁面允許垂直捲動；圖面完整縮放，不以裁切取代內容。
- 使用 ui-ux-pro-max 的 Web Horizontal Scroll 建議；本輪僅修改文件版型，配色、圖面內容與應用程式不變。
- PASS：diagram-design `self_check.py`、`verify_geometry.py`（0 finding）、`git diff --check`。依專案限制未執行截圖或瀏覽器 E2E，實際瀏覽器視覺核對 NOT_RUN。未部署、提交或推送。


### 2026-12-06 架構圖每張各佔滿版一頁
- 依使用者進一步明確指定，系統架構總覽與基礎設施部署各自使用 100dvh（100vh fallback）完整視窗高度，向下捲動到下一頁；使用 proximity scroll snap 輔助對齊頁首。SVG 寬高 100% 並保留 xMidYMid meet，完整等比例呈現，不產生水平捲動；不同比例視窗的餘白沿用紙色。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。瀏覽器與截圖依既有限制 NOT_RUN；未部署。


### 2026-12-06 面試展示說明精簡
- 依使用者要求，將架構 HTML 的現有說明改為簡短白話，面向具大三程度的面試讀者；保留 React、Spring Boot、RAG、MCP、pgvector 等必要技術名稱。未新增「負責什麼／怎麼串接／為什麼設計」說明框架。
- 保留每張各佔滿版一頁、垂直切換與無水平捲動。107 個不同文字標籤已精簡，部署 commit 移至 HTML 備註；保留實際驗證與部署狀態限制。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。未做瀏覽器／截圖驗收、應用程式變更或部署。


### 2026-12-06 系統架構節點編號
- 依面試展示需求，在第一頁 8 張元件卡片標題加上 1–8 編號：使用者、React、Spring Boot、MCP、PostgreSQL、知識文件、Gemini、FUXA／Node-RED。副標明確說明編號供閱讀、箭頭表示資料流向，避免將元件編號當成固定執行步驟；第二頁未修改。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。未做瀏覽器或截圖驗收，未部署。


### 2026-12-06 依參考圖重排卡片與移除說明區塊
- 依使用者指定 Office Service Desk HTML 的方式，第一頁改成六欄：使用者、前端、後端、資料儲存、產線模擬、外部服務。圓形 1–6 編號放在欄位標頭；元件卡片不再逐張加號碼。後端／MCP、資料庫／文件採上下堆疊，產線模擬納入 Compose 邊界；保留私有 MCP 與實際服務分工。
- 移除第一頁「文件查詢與維修紀錄」整區與第二頁「資料保存與維護」整區。保留兩張各佔一個視窗、上下捲動且無水平捲動。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。依現有專案限制未做截圖／瀏覽器驗收，未部署或變更應用程式。


### 2026-12-06 基礎設施頁技術棧
- 依使用者要求，在第二頁空間加入「專案技術棧」，以 4 列、每列 9 項呈現 36 項實際使用技術，涵蓋前端、Java／Spring、AI／MCP、資料與文件解析、工業模擬及部署工具。各項有名稱與 inline SVG 圖示，未恢復已移除的資料保存與維護區塊。
- 依 frontend/package.json、backend/pom.xml、Dockerfile 與 CI 核對。既有品牌圖示直接重用，其他以技能圖示庫及自製對應示意圖示／縮寫標記呈現；圖示來源註記於 HTML，未新增外部圖片或執行時依賴。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。兩張各佔滿版一頁不變；未做瀏覽器／截圖驗收，未部署。


### 2026-12-06 技術棧精簡為主要技術
- 依使用者要求由 36 項減為 14 項主要技術，保留 React、TypeScript、Java、Spring Boot、Spring AI、Gemini、MCP、PostgreSQL、pgvector、FUXA、Node-RED、Docker Compose、Nginx、GitHub Actions。改為兩列，放大名稱與圖示，維持原滿版布局。
- PASS：diagram-design self_check、verify_geometry（0 finding）、git diff --check。未做瀏覽器／截圖驗收，未部署。

## 2026-12-06 AI 應用工程師面試 HTML 簡報
- 新增 `docs/presentations/smartline-ops-interview.html`：7 頁含封面，繁體中文、1920×1080 固定 16:9、左右翻頁；沿用現行 tokens 的淺灰、白色、深藍綠與青綠，內嵌品牌波形及架構／流程圖，無遠端字型或執行資源依賴。
- 依使用者確認，面向 AI 應用工程師面試與 5–10 分鐘講述；不含 Demo、專案成果與後續方向頁、不附講者備忘稿、不沿用姓名／個人專案封面署名。以開發挑戰與解決方式收尾。
- 內容由使用者 MD 重整，並依 ChatService、application.yaml 與現行規格核對 RAG／MCP、quickRead 及人工確認邊界。Adastra 企業案例已核對公開原文並附可點選來源；預期效益、模擬環境及最新 AI 調度尚未完整驗證均保留適當頁註。
- PASS：Python 3.13.5 HTMLParser 核對 7 頁、HTML／SVG 標籤閉合、ID 唯一與引用、無遠端資源依賴；Node.js v24.15.0 `node --check` 核對內嵌 JavaScript；`git diff --check`。支援鍵盤／觸控／滾輪、全螢幕與選用文字編輯及另存 HTML。
- NOT_RUN：依專案限制未執行瀏覽器、截圖、E2E 或實際字型與版面視覺驗收；播放互動僅完成靜態與語法檢查。未更動應用程式、既有架構 HTML、Git 分支、正式環境或既有未提交內容；未提交、推送或部署。

### 2026-12-06 面試簡報 favicon
- 依使用者要求，將 `frontend/public/favicon.svg` 原始位元組以 SVG Base64 data URI 內嵌於面試 HTML 的 `rel="icon"`，保留單檔離線使用。
- PASS：Python HTMLParser 讀取 favicon 宣告並解碼，比對前端 SVG 位元組完全一致；`git diff --check`。未做瀏覽器／截圖驗收，未部署或提交。


### 2026-12-06 架構 HTML favicon
- 將 frontend/public/favicon.svg 原始位元組以 data URL 內嵌為架構 HTML favicon，沿用前端波形品牌圖示；HTML 維持單檔，不依賴相對檔案或服務根目錄。
- PASS：內嵌 favicon 解碼後與原始檔位元組完全一致、diagram-design self_check、git diff --check。瀏覽器分頁實際顯示 NOT_RUN；未部署。


## 2026-12-06 README 展示化與文件整理

- 基準 `507a62a`，沿用目前 `codex/add-favicon` 工作樹。保留原有本檔未提交內容及 `docs/architecture/`、`docs/presentations/`；本輪未修改既有 HTML、應用程式、資料、Git 分支或部署環境。
- README 改為展示入口：背景、核心功能、架構技術、展示路徑與流程、快速啟動；保留 API 摘要、三角色權限、首位管理員建立及帳戶管理資訊，附合成資料與未驗證範圍說明。
- 新增 `docs/README.md` 與 `docs/ui-ux/README.md` 分類索引；將更新步驟、模型設定、Linux 權限及工程細節整理至 `docs/DEVELOPMENT.md`，Flyway 核對與 V11–V13 歷史整理至 `docs/MIGRATIONS.md`。保留既有規格檔名及歷史文件路徑。
- API 增加返回導覽與最新 UX 契約提示；展示手冊更新開發文件連結與流程優先說明。部署文件補上既有 favicon 部署紀錄，區分 9443 入口與較早 80／443 範本；未連線主機，不宣稱重新確認可用性。
- PASS：Python 3.13.5 inline 靜態檢查，掃描 23 份 Markdown 的 110 個本機連結與 2 個章節錨點，無失效目標；本輪新增／編輯文件的程式碼圍欄、UTF-8 replacement character 及行尾空白檢查通過。`git diff --check` 通過。README 代表 API 與 Auth／Monitoring／Maintenance controller 路由、模型設定與 application.yaml 靜態核對。
- BLOCKED：`git fetch origin` 因無法寫入 `.git/FETCH_HEAD`（Permission denied）未完成；本輪依本機檔案及既有部署紀錄整理，未改 Git 歷史或宣稱已同步遠端。
- NOT_RUN：純文件變更，不重跑應用編譯／測試、CI、瀏覽器、截圖、語音／Gemini、主機可用性或完整驗收。未提交、推送、合併或部署。下一步可由 README 與文件索引檢視整理結果。
