# SmartLine-Ops｜現場維修 UI/UX V1.0 — Codex Luna 實作規格草案

- 規格日期：2026-12-03（Asia/Taipei）
- 狀態：GPT 規劃完成，待使用者確認互動原型；確認後發布至 GitHub。**不得將此草案視為已授權變更 main 或部署。**
- Repository：https://github.com/liujiawei-tw/smartline-ops
- 唯一本機根目錄：`C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`
- 正式端：既有 Hetzner CX33 `159.69.186.207`，`/opt/smartline-ops`；本輪不操作 VPS。
- 依據：前輪現場維修 UX 討論及使用者調整；已讀取 GitHub `main` 的 `frontend/src/App.tsx`、`api.ts`、`types.ts` 及功能分支 `docs/IMPLEMENTATION_STATUS.md`。查詢時 feature/smartline-ops-mvp 相對 main 已落後，不能直接以舊分支覆蓋新版功能。實作時先安全核對本機、遠端與最新 main。
- 視覺權威：同目錄 `prototype.html`、`screenshots/`、`design-tokens.json`；行為、權限、資料及安全以本文件為準。原型中「模擬錄音／斷線／恢復／重置」及固定示意回覆只供驗證設計，不進正式產品。

## 0. 權責與固定技能

GPT 負責決策；Luna 只實作。先讀既有 AGENTS.md、PROJECT_HANDOFF.md、EXECUTION_CONTRACT.md、API.md、IMPLEMENTATION_STATUS.md，再讀本文件及原型完整 HTML/CSS/JS。新規格僅取代舊版 UI/UX、維修任務脈絡及本文件新增的業務契約；其他架構、安全、授權、既有使用者管理及資料保護規則繼續有效。不得再提出 UI 方案讓使用者選擇。

實作前必須讀取及依照以下兩個本機 Skill 的 SKILL.md 與其必要指引：

- `$ui-ux-pro-max`：`C:\Users\z0976\.codex\skills\ui-ux-pro-max\SKILL.md`
- `$impeccable`：`C:\Users\z0976\.codex\skills\impeccable\SKILL.md`

使用 ui-ux-pro-max 於行動優先、資訊層級、色彩對比、觸控、元件一致性、響應式實作品質；使用 impeccable 於 Operate 類工具介面的 clarity、accessibility、interaction、polish、適用的 detector/audit；命令與子技能依本機實際 SKILL.md，不自行捏造指令。若 Skill 建議與已核准原型衝突，以本文件與核准原型優先，不能以 Skill 為理由更換色彩、導覽、頁面、功能、架構。純工程瑕疵可依驗收規格修正；若重大規格衝突交 GPT 決策，不直接讓使用者選。若 Skill 不存在或不可讀，記錄具體原因並用明確規格繼續非阻塞工作，不自行安裝來源不明工具。GPT 無法讀取使用者本機 Skill，因此本文件不假稱已檢視其內容或執行命令。

## 1. 範圍與目標

以任務為中心：收到異常→開始/接續維修→同一任務下看設備、告警、AI 排查、文件/歷史→語音/文字快速紀錄→自動預填報告→人工確認正式紀錄→恢復驗證與結案。工程師不反覆輸入設備或故障碼。手機單手操作、平板雙欄、桌面保留工業監控。

P0：現場首頁、進行中任務、現場維修工作台、互動排查清單、時間軸、語音/文字紀錄、草稿保存/短暫斷線保護、報告整理、獨立 AI 聊天、既有監控及歷史/文件。

明確排除：獨立故障碼查詢模組（告警內仍可看定義、文件或問 AI）；所有 P1/P2（QR、照片、影像診斷、完整離線/PWA、額外工單、推播、原生 App）。不新增服務、向量庫、第二個 Node-RED 或獨立工單系統。不預先建表、API 或 placeholder 給排除項目。保留原始專案的使用者管理、密碼、角色及現有安全功能；不因視覺改版更改登入/部署規則。

## 2. 路由、資訊架構與角色

| 路由 | 改造方式 |
|---|---|
| `/workspace` | 新增現場工作首頁；ENGINEER/ADMIN 手機/平板（<1024px）預設登入入口，桌面預設 `/monitoring`；VIEWER 保留監控預設入口；直接網址與登入後原目標頁保留，不因 resize 強制切頁。 |
| `/workspace/:incidentId` | 新增現場任務頁；UUID 路由、明確取回伺服器事件，設備及告警由事件解析；不得信任 query 中 equipment 或任意 ID。 |
| `/workspace/:incidentId/report` | 新增報告確認頁；既有草稿與確認 API 共用，不能另建正式紀錄流程。 |
| `/monitoring` | 保留原生 FUXA 及 React 拓樸、SSE；異常設備提供文字化維修入口。 |
| `/equipment/:code` | 保留全部即時資訊、趨勢、告警；ENGINEER/ADMIN 顯示開始/繼續維修；告警直接展開對應型號定義與來源。 |
| `/assistant` | 保留獨立聊天、語音詢問、多輪、來源及原有草稿功能；支援合法 incidentId 上下文及返回任務。 |
| `/maintenance` | 既有歷史維修與事件管理；以「紀錄」入口呈現，手機卡片化，桌面保留表格及既有篩選/精確連結。原表單能力仍保留，不強制移除。 |
| `/knowledge` `/users` `/simulator` `/login` | 保留現有頁面與功能；低頻功能由側欄/更多選單入口提供，沿用當前伺服器角色約束，不新增權限。 |

手機底部四入口：工作台、設備、AI 助手、紀錄；VIEWER 的工作台為唯讀異常摘要，不出現開始/確認等寫入操作。手機更多選單為知識文件、符合角色的模擬控制、管理員使用者管理、帳號設定/登出。現有 main 的 simulator 允許 ENGINEER/ADMIN，保留現況，不擅自調整權限。桌面側欄同四入口及低頻管理項目，平板窄側欄提供 tooltip 及可存取文字。所有 write endpoint 在後端重驗權限，不能以隱藏 UI 當安全控制。

## 3. 視覺設計固定規格

不做新品牌或另起設計系統。以 prototype.html 中 CSS 變數與 design-tokens.json 為準：nav #142B3A、primary #087F8C、hover #06636E、canvas #F1F5F9、surface #FFFFFF、ink #172E3C、muted #566B7B、border #D9E2E9、fault #B42318、warning #9A5100、success #14733C、source #1D5AB0。

- 字型：Noto Sans TC / Microsoft JhengHei / system-ui，不新增外部字型下載依賴。一般內容 16px、次要14px、標題 24–28px、h2 19–20px；重要數據 24–30px；設備代碼與時間 tabular nums，表單 16px 防 iOS 自動放大；保留正文高對比。原型的開發說明小字可在正式版移除，不把原型示意標籤當內容規格。
- 間距基準 4/8/12/16/20/24/32px，卡片圓角 12px，按鈕 9px；不使用大面積陰影、玻璃擬態、漸層、裝飾動畫。原生 SVG/既有 Icon 元件，避免再引入重複 icon library；圖示搭配可理解文字，所有 icon-only 按鈕有 aria-label。
- 一般點擊區 ≥48px，主要 CTA ≥56px，選擇控制及連結 ≥44px；按鈕顏色不可只靠色彩表示狀態。明確 focus-visible，鍵盤順序、dialog focus trap、Esc 關閉、aria-live 錯誤與同步提示；尊重 reduced-motion。
- 360–767px：單欄、固定底部四導覽、safe area；任務中常駐底部操作「詢問 AI」「語音紀錄」「確認維修結果/結案檢查」，排查/工作紀錄可一鍵跳轉；不得被鍵盤或導覽遮住，必要時鍵盤打開收合導覽。所有內容區預留 footer 高度，不能出現主要內容水平捲動。告警與設備脈絡在工作區前方；原型展示 topbar 與資訊優先序。
- 768–1100px：窄側欄、任務雙欄（左設備、右排查/紀錄/文件）。若文字實際因窄幅而擠壓，保持主要操作與文字尺寸，單欄 fallback，不能縮到 8–11px。>1100px：232px 側欄、內容 max-width 1320px、左資訊右工作區；桌面監控保留雙產線拓樸。
- 來源與告警開啟方式：手機底部 sheet，桌面 dialog（原型同樣使用 modal）；正式來源顯示真實 locator/snippet/version、原始檔下載；返回保留原頁 tab、scroll、草稿。不要在現場任務內嵌整個獨立管理頁。

## 4. 逐頁功能與操作規格

### A. 工作首頁

顯示進行中維修（優先目前使用者已參與/指派，其他合法事件可查）、待處理設備、今日完成數（台北日期，僅 CLOSED 事件；非完成嘗試數）。待處理清單依 FAULT→WARNING、發生時間、設備代碼排序；同設備多告警分組，顯示嚴重度、設備/產線、首要代碼及其他數量；不把每個告警當一個維修工單。若同設備已有未結案事件，顯示接續入口而非重複建立。保留例外多事件：存在多個未結案事件時列出明確事件，使用者選擇；禁止自動合併不同事件。

進行中卡片顯示設備、事件號、狀態、開始時間或經過時間、最新工程師紀錄、同步狀態、繼續維修。待處理設備點入詳情；開始維修需明確確認關聯的 active alarms（預選全部，可取消），可無告警建立手動任務。使用現有 incidents API 與合法狀態轉移；不可建立後直接非法跳過 DIAGNOSING。從既有 OPEN 進入工作台時先轉 DIAGNOSING，需要時使用者確認開始維修才轉 IN_REPAIR。畫面「進行中」包含 OPEN/DIAGNOSING/IN_REPAIR/RESOLVED，CLOSED 不再列進行中。

### B. 任務工作台

左/上方固定設備脈絡：設備 code、name、model、line、incidentNo、operatingState 與 incident status 分開、開始時間（server 真實紀錄）、同步狀態、即時量測和單位、freshness timestamp、全部 active alarms。使用既有監控 SSE、重新 fetch snapshot，離線時標舊值；告警消失仍保留事件原關聯、歷史時間與報告資訊。點擊告警顯示精確型號代碼定義與相關來源；若資料不足清楚說明，不跨型號套用，不建獨立查詢頁。

右/下工作區三個 tab（排查清單、工作紀錄、文件案例），維修 task/選擇狀態不因切換 tab 遺失；前往獨立 AI 後保留返回任務。進入任務後顯示已存在的診斷結果；首次按「取得 AI 排查建議」才真實發送一次 context-bound request，禁止進頁、SSE 或 resize 反覆扣 API 費用。AI 失敗不影響工作台、文字紀錄或現有來源查詢；重試按鈕、loading、空資料狀態明確。原型初始已存在診斷，是預載示意狀態，不能讓正式版一律顯示假 AI 回覆。

### C. AI 排查清單

沿用 ChatResult.possibleCauses.check、recommendedActions、sources；一次診斷 messageId 對應一組可保存清單，後端產生 itemId 或以 server 驗證的 messageId+序號識別；不由模型任意提供 DB ID。每項顯示建議、原因、來源（可展開），以及「正常／異常／未檢查」，另可補文字。已檢查數只計正常/異常，不把未檢查當完成。每次結果修改寫入時間軸（相同值重送不重複）；結果可修正，保留更正紀錄與操作者，不覆寫歷史。新診斷結果版本化、不可重置先前結果；工程師自主選擇，不強制全勾。AI 安全/根因限制沿用原專案，不因 UI 勾選自動確認原因、恢復設備、結案或寫入正式紀錄。所有來源以本輪已驗證 ID 解決。

### D. 工作紀錄與語音

時間軸按 server occurredAt 排序，同時間以 ID 穩定排序；顯示來源類別、操作者、時間、文字及同步狀態。記錄開始/狀態更新、關聯告警、實際排查結果、工程師文字/語音、AI 診斷摘要與正式紀錄/結案事件；避免每次3秒設備快照進時間軸。工作紀錄快速新增文字/語音，不彈完整維修表單。

語音詢問與語音紀錄共用現有 `api.speech.transcribe`，不同目的：前者填入聊天輸入框，後者填入當前 incident 的文字紀錄草稿。錄音需使用者啟動，60秒/10MiB、錄音中、停止/取消、轉寫中、可編輯/確認、不自動送出；失敗保留文字替代，禁止保存音訊或自動回報已完成。原型只模擬操作狀態；正式版必須使用既有真實 Gemini Audio 串接與權限。

### E. 文件與案例、獨立聊天

文件與歷史案例沿用現有 knowledge、MCP 和精確來源能力。優先適用 model 與通用文件；顯示實際資料，不能以原型固定手冊名及示意 snippet 當正式資料。已確認原因/未確認原因分開。返回工作台保留 incidentId、scroll/tab；同一事件專屬 chat session，禁止將別的設備 session 混用。獨立 `/assistant` 仍可不指定 incident 使用、自由多輪問答。查詢故障碼沿用告警與 AI，不新增獨立入口。

### F. 維修報告、恢復與結案

以已確認的工程師紀錄、排查結果、實際狀態及使用者輸入預填 `DraftPayload`。不可將 AI 建議當已完成事實；無明確原因預設 UNCONFIRMED、結果 UNKNOWN、cause 空白。AI 可整理語句，失敗時仍可採時間軸事實直接預填與編輯；不必另建報告服務、LLM 驗證器或 PDF 生成器。保留人工預覽、確認、版本/冪等與原有 MCP 寫入路徑；正式紀錄的 required 欄位仍由後端驗證。顯示實際開始、完成時間及維修經過，不推算未知停機時間。報告可以儲存部分完成/未排除/待確認的維修嘗試，事件不自動結案。已排除後狀態可轉 RESOLVED，須有工程師確認與恢復證據；若仍有告警或 freshness 過期，顯示衝突、停留待結案，不讓 AI 清除警報。確認恢復且具合法狀態後，使用者再次明確確認 CLOSED；已結案不能改歷史，需復發時新事件。原型的「模擬設備恢復」僅供示範 guard，正式產品保留獨立既有模擬控制及其權限，不在維修工作台加此按鈕。

## 5. 最小後端增量契約（規劃已定案）

沿用 `maintenance_incidents`、`maintenance_records`、`maintenance_drafts`、`chat_sessions`、`chat_messages`、`fault_events`、既有 Spring Security 與 MCP，不建立獨立 task 資料表。先檢視最新 migrations，使用下一個未使用 Flyway 版本（不可修改舊 migration）；若相同能力已有實作，直接共用而非重複。新增下列最少必要欄位/表，資料庫 UTC、外鍵/unique/權限/交易保護：

- `maintenance_incidents.started_at` nullable timestamptz（既有真實維修開始欄位若有則沿用），第一次合法開始 IN_REPAIR 才寫；歷史無法證明不可倒填虛假時間；使用 openedAt 只能顯示「事件建立時間」。
- `maintenance_activity`：id UUID PK、incident_id FK、actor_user_id nullable（系統事件）、kind enum NOTE/CHECK_RESULT/AI_DIAGNOSIS/STATE_CHANGE/ALARM_LINK/RECORD_CONFIRMED、message_id nullable FK、client_event_id UUID nullable、occurred_at server UTC、payload jsonb（依 kind 固定 schema 驗證）、index(incident_id,occurred_at,id)，unique(incident_id,client_event_id) when nonnull。排查結果 payload {diagnosisMessageId,itemIndex,result,note?}；驗證 message 與事件/使用者可見、index 存在、result NORMAL/ABNORMAL/SKIPPED；最新結果由同組 item 的最後一次活動推導，原始診斷保持不可變。文字/語音 payload {text,source:TEXT|VOICE}，1–4000 字；server 決定 actor、kind、時間，不接受 client 自稱 SYSTEM 或偽造其他人。過去時間軸資料不足顯示「尚無工作紀錄」，不批量假造歷史。
- 草稿沿用原有 `maintenance_drafts`；工作中報告草稿允許長任務保存，既有聊天草稿短效規則不受影響。若現有 schema 無任務歸屬，新增 nullable `incident_id` FK 並區分 origin=WORKSPACE/CHAT；每位 user+incident 同時至多一份 PENDING WORKSPACE draft，既有 chat draft 過期與 owner 規則原樣保留。workspace draft 未提交時持久保存，明確取消/正式確認後不再 active；不因瀏覽器刷新或短期斷線丟失。已確認記錄不覆寫。
- 只擴充既有業務服務及 DTO：incident summary 加 startedAt、lastActivity/assignedUser（現有資料足夠才提供），事件頁必要的 read 路由與 activity 接口，關聯資料由 server 查。避免新 dashboard 微服務、大量 query per equipment；用既有分頁批次、必要索引。

| API（新增或沿用） | 契約 |
|---|---|
| GET `/api/incidents/{id}` | 既有 detail 若有則沿用；回 Incident + startedAt + assignedUserId + 原告警 occurrence 摘要。未授權 403/404。 |
| GET `/api/incidents/{id}/activities?page=0&size=50` | 分頁既有風格；依時間穩定排序，回 id/kind/actor/occurredAt/payload；VIEWER 遵守現有讀權限。 |
| POST `/api/incidents/{id}/activities` | ENGINEER/ADMIN；{clientEventId,kind:NOTE\|CHECK_RESULT,payload}；201 新建，200 相同重送，409 同 ID 不同 payload；驗證未結案、incident、message 與資料，CSRF/交易。AI_DIAGNOSIS/STATE_CHANGE 等只能由既有伺服器流程交易寫入，非客戶端可任意建立。 |
| GET `/api/incidents/{id}/workspace-draft` | 取目前登入使用者 active workspace draft 或 null；不回其他人草稿。 |
| POST `/api/incidents/{id}/workspace-draft` | 取得或建立 owner 專屬 PENDING draft，預填伺服器已知欄位、可用工程師事實。冪等，201/200；不建立正式紀錄。 |
| PATCH `/api/maintenance/drafts/{id}` | 沿用原 DTO、version、owner、CSRF、合法 incident；workspace draft 可自動保存，但不自動確認。 |
| POST `/api/maintenance/drafts/{id}/confirm` | 沿用真實確認/MCP 共用業務服務；版本與冪等維持，正式紀錄成功才追加活動。 |
| GET/POST/PATCH `/api/incidents`、`/api/incidents/{id}` | 沿用 create/update、狀態合法遷移、version；開始/狀態與活動同交易。 |
| POST `/api/chat/sessions`、`/api/chat/sessions/{id}/messages` | 沿用 incidentId/context，診斷成功後記錄合法 messageId/摘要；非診斷問答不偽裝清單；同一診斷不重複活動。 |
| GET `/api/equipment/{code}`、`/api/monitoring/stream`、`/api/alarms`、`/api/speech/transcribe` | 沿用現有；不新增 fault-code search API（告警內容可擴充合法對應欄位）。 |

若需校驗來源，直接沿用現有 SourceRef、MCP 工具及資料庫 FK；不得額外執行任意 SQL 或用 LLM 判斷資料寫入授權。只新增 scope 內必要 endpoint，更新 `docs/API.md`、README 與狀態檔。原型的 hardcoded device、task、timestamp、AI、history 皆不得成為正式 runtime fallback。

## 6. 短暫斷線及跨裝置

- Server 為唯一權威；草稿編輯 600–1000ms debounce（固定800ms），切頁前嘗試保存，不依賴 unload 網路請求。顯示「編輯中／同步中／已同步／待同步／儲存失敗」。保存成功只在 server ACK 後；本機保留不等同 server 成功。
- 短暫斷線：以 IndexedDB 或既有安全持久化暫存（固定優先 IndexedDB，無法使用則 in-memory 並明確提示）；key=userId+incidentId+clientEventId，只存尚未送出的文字、排查結果與草稿，不存 session token、secret 或音訊。登入同使用者才讀；登出/換帳號隔離、可由本人明確清除未送資料。正常 ACK 即刪除本地 outbox。暫存容量最多100 entries/2MiB，超限清楚提示，禁止靜默丟棄。此非完整離線模式，不 cache 全站、不裝 service worker。
- reconnect/重新登入同帳號時重新讀 server 版本，依 clientEventId 冪等重送 NOTE/CHECK_RESULT；草稿以 version PATCH，409 顯示 server/本地差異，讓本人選擇保留文字或重新編輯，禁止 last-write-wins 覆蓋。409/401 不無限 retry。跨裝置取 server 已保存資料；其他裝置頁面 focus/重連時重新 fetch，無須新增 WebSocket 或共編系統。
- 離線不可建立正式 incident、呼叫 AI、轉寫、確認正式紀錄或結案；仍可對已載入的未結案事件記錄文字/排查，清楚標 pending。資料同步不能觸發自動結案。登入失效/權限變更沿用現有事件處理。

## 7. 實作順序（最少必要改動）

1. Git preflight：`git status --short`、`git remote -v`、`git fetch origin`，核對最新 main 與舊 feature；不使用 Worktree、不 reset/clean、不覆蓋未提交資料。從最新可安全同步的 main 開 `feature/field-maintenance-ux`；若本機含未合併重要變更，先保留、查明、不得擅自 stash/drop；已有同名分支安全續作。禁止直接 push main、合併或部署。使用者確認原型並授權 push 後才推功能分支。現有實作狀態顯示正式部署 GATED_ON_USER，本輪不越過。
2. Lead 讀全部規格與指定 Skills，按核准原型建立共用 design tokens、路由與 DTO 契約；必要 migration 與 repository/service 由 Lead 或 Backend Agent 獨占。資料庫不得重建/刪 volume，先備份已有資料。
3. Backend Agent：只改必要 incident/activity/draft/chat integration、migration、API、必要 domain/integration 測試；保留現有帳號、安全、FUXA、Gemini 設定。Frontend Agent：獨占 frontend，依 prototype CSS/HTML、tokens、畫面順序實作 React 元件、RWD、現有 routes、真實 API 接線、同步狀態及 keyboard。先凍結 DTO 才平行；禁止兩 Agent 改同一檔、Worktree、新增獨立服務。若 Luna 不支援子 Agent 由 Lead 依順序做。
4. 整合：以真實 S02 多告警及現有 seed 完成首頁→任務→AI 清單→語音/文字→草稿→正式紀錄→恢復/結案；補上空、錯誤、斷線、409、角色情境。Skill 實作檢查後回到原型，比對布局、尺寸、資訊層級、操作位置；不是再設計。
5. 最終本機必要測試、Docker build、現有資料不丟失、更新文件，若取得授權 push branch/PR；不自行 merge、不得自動部署至正式端（原有使用者確認 gate）。

## 8. 驗收（少量有價值的測試，不追求全面覆蓋率）

| ID | 驗收 |
|---|---|
| UX01 | 360/390/768/1024/1440 CSS px，工作台、設備、排查、紀錄、報告、AI；主內容無水平溢位、觸控、safe area、鍵盤、focus。 |
| UX02 | 手機首頁繼續任務一次點擊；待處理設備至開始兩至三次點擊（明確確認不省）；自動帶設備、多碼、型號、原關聯；已存在事件可接續。 |
| UX03 | S02 三組告警，實際 Gemini + MCP 診斷一次、來源正確、清單結果與時間軸持久；重新登入或換裝置可讀已保存內容。AI 不可用時可維修。 |
| UX04 | 點告警看型號代碼、來源；同型號/跨型號不混用；獨立 AI 可正常問答、返回同事件。無獨立故障碼頁。 |
| UX05 | 真實語音詢問、語音紀錄（設備支援時）共用原 API；使用者可修訂、取消；不自動寫入。模擬 viewport 不當作真機驗證。 |
| UX06 | 記錄斷線→本機暫存→重新連線→只寫一次；刷新與登入隔離；草稿 409 不覆蓋另一裝置；錯誤可理解。 |
| UX07 | 部分/失敗結果可保留維修嘗試；正式紀錄需確認、重送冪等；AI 推測不變成確認原因；仍有告警/狀態過期保持待結案；恢復並明確確認後 CLOSED。 |
| UX08 | VIEWER 無寫入、ENGINEER/ADMIN 正常、其他人草稿/非法 incidentId 被拒；既有登入、管理、文件、監控、SSE、MCP、語音、歷史查詢不退化。 |
| UX09 | 前端 build、既有必要 backend 測試、Flyway migration 及真實 local Docker 核心 smoke 通過；不改正式 VPS。 |
| UX10 | 390×844、768×1024、1440×900 瀏覽器截圖比對 `screenshots/`；至少首頁、任務、清單、紀錄、報告、桌面監控。保持原型主層級與 design tokens；依內容實際高度容許差異；不可為追求 pixel-perfect 使用假資料或破壞流程。 |

目標：從已知告警取得說明≤10秒，新增一筆文字紀錄≤15秒，已知設備不重複輸入、切頁不遺失草稿，報告確認≤60秒（以測試者熟悉基本流程、網路正常、資料已存在為前提）。以上是目標不是已證明效益。記錄實測裝置、時間、操作次數/失敗，若未實際使用者測試標 NOT_RUN。原型僅設計驗證，不可用其資料冒充正式驗收。先找 3–5 位測試者做相同 S02 任務，比較舊版與新版；不要求為此建立測試平台。

## 9. 原型限制與交付

HTML 及截圖為同一視覺基準；原型不連正式 API、帳號、設備、DB 或 Gemini，錄音/同步/恢復為固定操作示意。其本機 localStorage 只有展示資料；瀏覽器若封鎖 file storage，重開可能重置。正式版必須以第5–6節真實契約取代。原型中既有管理功能只提供保留入口說明，實際專案保留完整功能。原型 Chromium desktop viewport 實測見 PROTOTYPE_TEST.md，非 Android/iPhone 真機或正式 API 驗收。使用者核准原型後，GPT 將此包放到 `docs/ui-ux/` 並同步更新實作規格入口；Luna 不自行決策或改原型作為規避驗收方式。
