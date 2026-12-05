# SmartLine-Ops — MVP V5.0 專案計畫暨開發交接規格

## 2026-12-05 最新 MCP／RAG 查詢調度決策（優先適用）
依使用者明確指示，查詢語意、RAG/MCP 分流、查詢工具與參數選擇、補查均由 LLM 自主決定；Java 只提供工具定義、會話及經認證上下文，執行 LLM 明確請求的工具，驗證參數、讀寫權限及安全條件，回傳工具證據。保留既有 quickRead() 精確唯讀快速路徑（使用者最後指示）；除此之外不允許設備/事件預取、固定 RAG 檢索、Java 意圖分類或依問題文字選工具。保留既有 UX、寫入安全、人工確認及真正私有 MCP Streamable HTTP。完整規格：[LLM_DRIVEN_MCP_REDESIGN.md](LLM_DRIVEN_MCP_REDESIGN.md)。狀態：已提交 LLM 主導查詢改版；真實模型執行未驗證。唯一分支 feature/frontend-ux-refinement；main 不動、不部署，僅必要靜態與編譯檢查。


## 現行交接摘要（2026-12-05）

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

- 本輪功能分支 `feature/maintenance-workflow-refinement` 整合目標 main；後續依授權開發分支執行。舊文件中的 main 起新分支、V1 原型、VIEWER、強制排查及獨立報告 UI 不再是現行設計依據。
- ADMIN 工廠總覽／ENGINEER 我的工作／OPERATOR 設備狀況，使用同一設計 token。案件採情境式工作區，桌面設備與工作並列、選用右側 AI；手機工作／設備／AI／成果。
- 工作紀錄持續累積；核對時保留草稿及上下文，正文優先，AI 僅整理當前文字，故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。正式確認及交付安全由後端維持；直接正式紀錄 POST 已移除，既有歷史保留。
- 現行程式索引、視覺規格、操作驗收見 [UI_UX_SPEC.md](ui-ux/UI_UX_SPEC.md)、[API.md](API.md)、[DEMO_RUNBOOK.md](DEMO_RUNBOOK.md)。過往 Phase 0–6 規格保留作為核心業務與技術背景，衝突以 EXECUTION_CONTRACT.md 的最新增量為準。

- 中文名稱：智慧產線監控與 AI 設備維修平台
- 版本：V5.0｜2026-12-02
- 文件用途：原始產品與技術規格；現行交接須配合上方增量摘要與最新版執行契約
- 狀態：本文件定義已收斂需求與架構；實際實作/驗收進度以 `docs/IMPLEMENTATION_STATUS.md` 為準。此文件中的規劃內容不宣稱實測成果。
- 語言：介面、文件、必要程式註解使用台灣繁體中文；程式識別字、API、DB 使用英文
- 專案正式名稱：SmartLine-Ops；repository：`liujiawei-tw/smartline-ops`；本機唯一根目錄：`C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`；正式主機：Hetzner CX33 `159.69.186.207`。

## 0. 給接手開發者／Codex Luna 的執行指令

本文件由架構規劃方根據原 V4.0 規格及使用者最新要求修訂。先讀根目錄 AGENTS.md、docs/EXECUTION_CONTRACT.md，再讀本文件全部內容。執行契約是本文件的具體化與衝突優先規則；Codex 僅執行、驗證、修復，不重新規劃產品或自行改架構。

先讀完本文件，依 Phase 0 至 Phase 6 執行，優先打通完整垂直流程，再擴充資料量與介面。不要重開需求探索、不要擅自增加微服務、不要自行改變已確認技術方向。以最少必要程式與測試完成可操作、可部署、可展示的 MVP。

1. 確認實際工作根目錄、Git 工作樹、遠端與 default branch；有既有專案時先檢查 README、AGENTS.md、現有程式與未提交內容。本案路徑與 repo 已定案，不再詢問。
2. 只在指定根目錄工作；不得使用 Git Worktree；不得 reset/clean、覆蓋既有未提交內容、強制推送或推 main。從最新可用 default branch 建功能分支；未獲授權不得 push、合併或部署正式機。
3. 優先執行 Phase 0 的 FUXA/Node-RED、MCP、Gemini、文件與 HMI 跳轉相容性驗證。以官方實際 API 與可執行測試取代猜測。
4. 可平行工作時使用子 Agent，但必須指定獨占檔案範圍，禁止 Worktree。主 Agent 統一資料契約、整合、驗收。小任務不需額外 Agent。
5. 非阻塞工程細節依本文預設值實作，不逐項詢問；只有必要授權、機密資料、不可逆操作、核心需求衝突或無法以安全替代方案解決時才詢問使用者。禁止假裝已完成外部部署或 API 測試。
6. 維護 `docs/IMPLEMENTATION_STATUS.md`，記錄決策、實際版本、驗收結果、阻塞及待辦。完成每階段後更新 checkpoint；不得虛構測試或外部服務成果。
7. 所有設備、監測訊號、工業知識與歷史案例均為合成資料。UI 不逐筆標註虛假或合成；僅平台層級「模擬產線」及 README 說明資料來源，保留內部 synthetic 欄位，禁止宣稱是真實設備維修指引或已證明降低真實停機時間。

## 1. 專案背景與產品目標

參考 Volkswagen 與 Adastra 的公開 AI 維修案例，模擬製造業將設備技術文件、即時設備狀態、歷史故障及維修經驗整合為企業 AI 助手的情境。不是複製 Volkswagen 私有架構或資料，亦無法存取其內部資料。

參考：https://adastracorp.com/insights/adastra-and-vw-group-co-presented-ai-driven-maintenance/

核心痛點：產線停機需要快速查閱正確型號的手冊與 SOP；資料分散於監控系統、文件與維修紀錄；同一故障可產生多組警報；人工紀錄耗時且經驗難以累積。

核心價值：設備異常時能從圖像化產線畫面直接進入 AI 診斷，取得可追溯的排查優先順序；完成維修後，能透過一般表單、自然語言或語音建立經工程師確認的維修與回饋紀錄，使下一次診斷能利用已確認經驗。

使用者：產線人員（監控／查詢）、維修工程師（診斷／紀錄）、Demo 管理者（模擬及文件管理）。MVP 僅需最小登入與角色控管，不建立企業 SSO、多租戶或複雜權限矩陣。

## 2. 已確認決策與範圍

2026-12-02 使用者後續明確變更：平台登入與帳號以資料庫為唯一來源，不在 `.env` 保存平台使用者密碼；管理員可新增帳號、調整角色與啟用狀態及重設密碼。保留 session／CSRF／BCrypt，帳號安全異動撤銷舊登入與 MCP scope；空資料庫由主機管理 CLI 建立首位管理員，既有帳號不覆寫。細節見 `docs/API.md`；此要求取代先前固定三組 ENV 初始帳密的操作方式。

| 決策 | 定案 |
|---|---|
| 正式部署 | 單一 Hetzner CX33（4 shared vCPU、8 GB RAM、80 GB SSD/NVMe 規格以實際訂單為準），全服務含 DB 自架；不使用 Vercel 或 Supabase |
| 工業監控 | FUXA 原生 HMI 優先呈現桌面產線；React 提供統一平台與手機響應式視圖 |
| 設備模擬 | FUXA 內建 Node-RED，禁止另開 Node-RED 容器；不連實體 PLC |
| 監控事件 | 同設備支援多個同時有效警報、跨設備影響、警報與維修事件分離 |
| 聊天 | 獨立聊天入口及監控入口共用同一服務；支援多輪追問、設備／文件／維修知識查詢 |
| AI 診斷 | Gemini + RAG + MCP，提供可能原因、排查順序、對應方式、歷史相似案例、建議處理及來源；不可直接認定根因 |
| 寫入 | 表單及自然語言（含語音轉文字）建立維修紀錄及回饋，人工確認後才正式儲存 |
| 語音 | Gemini Audio API 音訊轉文字，錄完轉寫、可編輯、確認送出；不做 TTS、雙向即時語音 |
| 文件 | PDF、TXT、DOCX、XLSX；來源定位及文件版本；不做 OCR、舊 Office 二進位格式 |
| AI 模型 | 雲端 Gemini LLM/Embedding/Audio，不在 VPS 自架 Ollama、Whisper 或任何模型推論 |
| 參數 | RAG/模型/模擬等非機密參數集中於 `application.yaml`；ENV/Secret 僅環境連線及機密 |
| 技術棧 | Java 21 + Spring Boot + Spring AI；React + TS + Vite；PostgreSQL + pgvector；Maven；Docker Compose；GitHub |
| 視覺 | 2D 動態產線拓樸、設備圖示、警報、數據趨勢與證據面板；完整桌面及手機 RWD |

### 2.1 P0 必做

- 工業模擬：兩條產線六台設備、不同設備型號、多重警報、狀態/數值、手動指定故障、恢復、暫停及重置模擬。
- 監控：圖示化狀態、警報數/代碼、設備明細、近期趨勢、點選後帶入設備及全部或指定警報至 AI 助手。
- 獨立 AI 聊天：文字/語音、多輪、RAG+MCP、引用、證據不足處理。
- 維修：歷史查詢、事件關聯、表單/自然語言草稿、使用者確認、回饋、已確認案例可再利用。
- 知識庫：四種格式的實際原始文件、版本化匯入、檢視/引用、索引狀態、重建與更新。
- 平台：RWD、最小安全控管、Docker 本機運作、CX33 正式部署與 HTTPS、備份、README、必要驗收。

### 2.2 明確不做

真實 PLC/IoT Gateway、設備實際控制、AI 自動啟停機、預測性維護 ML、3D 數位孿生、MES/ERP/SAP 串接、跨廠多租戶、複雜 SSO、任意 SQL Tool、Redis/Kafka、微服務、獨立向量資料庫、GPU/本地模型、OCR、TTS、多 Agent 診斷、獨立 LLM Answer Validator。必要的程式化欄位/來源 ID/權限驗證仍要做，不等於另建模型驗證器。

## 3. 技術選型與版本基準

已查證的主要版本（2026-12-02）：Java 21 LTS、Spring Boot 4.2.0、Spring AI BOM 2.1.0、FUXA Docker `frangoteam/fuxa:1.3.6`。Spring AI 2.1 官方說明與 Boot 4.2 對應；禁止任意使用 SNAPSHOT。Gemini Developer API 使用 API key，不將 Vertex AI 與 Developer API 混用。

| 元件 | 選型及規則 |
|---|---|
| Backend | Java 21、Boot 4.2.0、Spring AI 2.1.0、Maven Wrapper；Spring MVC、Validation、JPA、JdbcTemplate、Security、Actuator、Flyway、Lombok |
| RAG | Spring AI Google GenAI Chat/Embedding；PostgreSQL pgvector cosine；先使用 metadata filter + 精確 ID/代碼查詢，不做 hybrid/reranker |
| MCP | Spring AI MCP Client、WebMVC Server；內部 Streamable HTTP（先驗證官方支援的協定與設定，避免自行假設 property 名稱）；同 JVM 優先 |
| DB | PostgreSQL 17 系列 + pgvector 0.8 系列相容官方 image；選定實際 patch/tag 與 digest 後寫入 `docs/DEPENDENCIES.md`；migration 管理 extension 與資料表 |
| Frontend | React 19、TypeScript、Vite、React Router、ECharts、SVG；簡單元件庫可用 shadcn/ui（以實際相容版本為準）；lockfile 固定依賴 |
| FUXA | 官方 1.3.6 image、內建 Node-RED；使用原生 project export、Tag/Flow/Widget，不 Fork 整個專案 |
| Parser | Apache PDFBox 3.x（PDF）、Apache POI 5.x（DOCX/XLSX）、Java UTF-8（TXT）；選實際安全 patch，限制解析資源 |
| Gemini Chat | `gemini-3.8-flash`；溫度 0.2 初值（若端點不接受，依官方限制調整並記錄） |
| Gemini Embedding | `gemini-embedding-001`、768 dimensions、同模型同維度；文件 RETRIEVAL_DOCUMENT、查詢 RETRIEVAL_QUERY（依官方實際 SDK 支援） |
| Gemini 即時聽寫 | 使用 Gemini Live API WebSocket 音訊串流，模型 `gemini-3.5-transcribe-live`，語言提示 `zh-TW`；與 chat 分開配置，不使用 TTS |
| Runtime | Ubuntu LTS x86_64、Docker Engine、Compose v2+ plugin、Nginx 靜態前端及 HTTPS 反代 |
| CI | GitHub Actions + GHCR（或已授權的 registry）；本機/CI build，VPS pull 固定 tag/digest |

未在本文件逐一查證的次要套件 patch、SDK 版本與 DB image tag 不捏造版本；Phase 0 只允許從上述既定版本線選擇官方可用安全 patch，鎖定 pom/lockfile/image digest，並留下來源與相容性測試。核心框架版本若相容性失敗，記錄重現方式及必要最小修正，不能無聲更換技術棧。Gemini API 能力與帳號權限須以實際呼叫驗證，不擅自切換模型或啟用付費服務。

## 4. 系統總體架構

```mermaid
flowchart TB
  U[桌面 / 手機 / 平板瀏覽器]
  U -->|HTTPS| W[Nginx + React RWD]
  W -->|受控 HMI 路徑| F[FUXA Runtime / 原生 HMI]
  W -->|REST / SSE| B[Spring Boot 單體應用]
  subgraph VPS[Hetzner CX33 / Docker Compose]
    W
    F
    N[內建 Node-RED / 模擬流程]
    F <--> N
    B
    N -->|驗證過的內部 API：狀態 / 警報 / 心跳| B
    B -->|受控模擬操作 API| N
    B --> R[RAG / 文件檢索]
    B --> MC[MCP Client]
    MC -->|內部 Streamable HTTP| MS[MCP Server / 共用業務服務]
    B --> D[(PostgreSQL + pgvector)]
    R --> D
    MS --> D
    B --> S[(原始文件持久化目錄)]
  end
  B -->|HTTPS| G[Gemini Chat / Embedding / Audio API]
```

四個主要服務：`web`（Nginx+React）、`backend`、`db`、`industrial`（FUXA+內建 Node-RED）。MCP 是真正的 client/server 協定交換，不只是把普通 Java method 改名。MCP 同 JVM 透過 loopback endpoint 避免額外 JVM；避免阻塞同一個有限執行緒池引起自呼叫 deadlock。若 Phase 0 證明 Spring AI 同 JVM auto-config 互斥，先以同 JVM 手動 bean/client 配置解決，若手動配置仍失敗，依 `docs/EXECUTION_CONTRACT.md` 的固定回退路徑處理；不可將普通直接函式呼叫宣稱為 MCP。內部業務 service 與普通 REST 表單共用 domain validation。

權威資料分工：Node-RED 是模擬訊號生成者；FUXA Tag 是 HMI 即時顯示資料；PostgreSQL 是平台目前狀態、已接收警報、維修與知識資料的權威儲存；AI 不控制任何設備。React 手機視圖依 DB/SSE，同步錯誤時顯示資料過期而非虛假正常。

## 5. 虛擬工廠資料設計

一座虛構工廠，兩條自動化組裝／檢測產線，每線輸送帶→機械手臂→AOI。設備上下游依序相連，無跨線自動連鎖停機；跨線分析可比較同類型設備。型號為合成型號，非真實品牌型號。

| 產線 | ID | 名稱 | 型號 | 指標 |
|---|---|---|---|---|
| LINE-A | CV-001 | 進料輸送帶 A | CV-A100 | 馬達溫度、電流、速度 |
| LINE-A | RB-001 | 組裝機械手臂 A | RB-A100 | 伺服負載、週期、定位偏差 |
| LINE-A | VS-001 | AOI 檢測設備 A | VS-A100 | 相機連線、檢測計數、影像品質 |
| LINE-B | CV-002 | 進料輸送帶 B | CV-B200 | 馬達溫度、電流、速度 |
| LINE-B | RB-002 | 組裝機械手臂 B | RB-B200 | 伺服負載、週期、定位偏差 |
| LINE-B | VS-002 | AOI 檢測設備 B | VS-B200 | 相機連線、檢測計數、影像品質 |

30 筆 fault code 定義（每型號 5 筆，允許相同字串在不同型號重複；主鍵以 model+code 識別）。以下作為生成資料固定基準；所有名稱僅限虛構情境。

| Model | 代碼：名稱（F=停機警報、W=警告） |
|---|---|
| CV-A100 | CV-E001：感測器異常 W；CV-E003：馬達過載 F；CV-E005：輸送速度異常 W；CV-E007：馬達高溫 W；CV-E009：驅動通訊異常 F |
| CV-B200 | CV-E002：進料感測異常 W；CV-E003：馬達過載 F；CV-E005：輸送速度異常 W；CV-E007：驅動器高溫 W；CV-E010：安全連鎖訊號異常 F |
| RB-A100 | RB-E001：位置回饋異常 W；RB-E002：伺服驅動異常 F；RB-E004：夾具動作逾時 W；RB-E006：動作週期異常 W；RB-E008：控制器通訊異常 F |
| RB-B200 | RB-E001：定位偏差 W；RB-E002：伺服驅動異常 F；RB-E004：夾具動作逾時 W；RB-E007：進料等待逾時 W；RB-E009：控制訊號異常 F |
| VS-A100 | VS-E001：相機通訊異常 F；VS-E002：光源異常 W；VS-E003：影像品質異常 W；VS-E005：檢測逾時 W；VS-E007：檢測控制器異常 F |
| VS-B200 | VS-E001：相機通訊異常 F；VS-E003：影像品質異常 W；VS-E004：光源同步異常 W；VS-E006：影像觸發逾時 W；VS-E008：資料傳輸異常 F |

設備狀態分開建模：`operating_state` 為 RUNNING/IDLE/STOPPED/MAINTENANCE/OFFLINE；`alarm_level` 為 NONE/WARNING/FAULT（依目前 active alarm 最大嚴重度）。UI 可以合併顯示「故障停機」「異常警告」「正常運轉」，但不要將 warning 等同於停機，也不要將恢復運轉等同於結案。通訊中斷時顯示 OFFLINE 並保留已知警報與時間。

## 6. Node-RED 與 FUXA 整合規格

### 6.1 最小實作

FUXA 1.3.6 官方 Docker image，啟用內建 Node-RED，使用官方整合節點及 Runtime。先用一台 CV-001 建立內部 Tag、Flow、HMI 矢量圖，驗證 `get-tag`、`set-tag`、`get-tag-change` 或該版對應功能，不依賴未驗證的自訂 API。既有 FUXA 資料夾需依官方 image mount 路徑保存 `_appdata`、`_db`、`_logs`、`_images`；Node-RED flow/credentials/context 實際持久化位置須用容器重啟驗證，不能假定只掛 `_appdata` 就必然完整保存。

保存原生 FUXA project export、Node-RED flow JSON、Tag mapping、SVG 資產、版本與匯入步驟於 `industrial/`，不把 runtime token/password/credential export 提交 Git。FUXA 與 Node-RED 授權聲明隨原始整合保留（MIT / Apache-2.0），另檢查 SVG 第三方授權。MVP 不新增工業協定 gateway。

### 6.2 Tags 與事件

命名採 `<equipment_code>.<metric>`；例如 `CV-001.motor_temp_c`、`CV-001.motor_current_a`、`CV-001.speed_mps`、`CV-001.operating_state`、`CV-001.alarm_count`、`CV-001.alarm_level`。各型號每個故障碼另有 active boolean Tag（例如 `CV-001.alarm.CV-E003`），可獨立啟閉。若 FUXA 對點號命名有約束，以 mapping 檔翻譯，資料庫 ID 不變。禁止使用單一 `error_code` 字串覆蓋其他警報。

每 3 秒更新模擬 snapshot（每次一批所有設備），Node-RED 依預先定義情境、合理小幅波動、正常/異常範圍生成數值，不每次呼叫 LLM。故障發生/解除事件應立即傳入 backend；30 秒每台設備記錄一筆多指標 JSONB 歷史數據，原始數據保留 7 天。FUXA 歷史記錄若不需要應關閉或限制，避免雙份無上限歷史。心跳 3 秒，超過 15 秒無資料顯示 OFFLINE/stale（初值可設定）。

### 6.3 模擬情境（12 組）

| ID | 情境 | 主要警報/效果 |
|---|---|---|
| S01 | A 線輸送帶過載 | CV-001 CV-E003，停止 |
| S02 | A 線輸送帶連帶高溫 | CV-001 CV-E003 + CV-E007 + CV-E005；RB-001 可能待機 |
| S03 | A 線輸送帶獨立感測問題 | CV-001 CV-E001 |
| S04 | B 線輸送帶速度異常 | CV-002 CV-E005 |
| S05 | B 線輸送帶同碼不同型號 | CV-002 CV-E003 + CV-E007，區別馬達與驅動器高溫 |
| S06 | A 線機械手臂伺服異常 | RB-001 RB-E002 |
| S07 | B 線機械手臂夾具逾時 | RB-002 RB-E004 |
| S08 | B 線進料等待 | RB-002 RB-E007，與上游狀態關聯 |
| S09 | A 線相機離線 | VS-001 VS-E001 |
| S10 | B 線影像品質下降 | VS-002 VS-E003 + VS-E004 |
| S11 | 兩條線各自獨立故障 | CV-001 CV-E003 + RB-002 RB-E004 |
| S12 | 通訊中斷／恢復 | 一台設備停止 heartbeat；舊警報保留，重新連線後同步 |

每組情境定義初始值、變化範圍、持續時間、警報集合、運轉狀態、恢復行為、上下游影響及是否為演示預定真相。預定真相只供模擬測試、不得直接暴露給診斷 LLM；AI 只能讀可觀察證據與既有歷史。數值、門檻與 SOP 必須與權威規格一致；不逐筆加上合成標籤，不可將模擬警戒值用於實際設備。

### 6.4 事件一致性與故障復原

事件含 UUID、equipmentCode、runId、單調 sequence、observedAt UTC、事件類型、有效警報集合、metrics。警報 raise/clear 應有穩定 occurrenceId；重送保持同 ID；同一設備同碼僅一筆 active occurrence，解除後重新發生須新 occurrenceId。Backend 交易中驗證設備/型號/代碼與事件 ID，忽略重送、拒絕 stale sequence，保存狀態/事件後才發 SSE。失敗採有限 retry/backoff、狀態重連送 full snapshot，補記未同步區間為資料缺口，不編造警報時間。重啟使用新 runId 並受控 reconciliation，避免舊 run 覆蓋新資料。SSE 不可靠送達由 REST snapshot 補正。

`POST /api/internal/industrial/snapshots`（僅內部）示意：

```json
{"eventId":"00000000-0000-4000-8000-000000000001","runId":"demo-run-01","sequence":42,"observedAt":"2026-12-02T04:00:00Z","equipment":[{"equipmentCode":"CV-001","operatingState":"STOPPED","metrics":{"motorTempC":86,"motorCurrentA":12.8,"speedMps":0},"activeAlarms":[{"code":"CV-E003","occurrenceId":"alarm-occ-1","raisedAt":"2026-12-02T03:59:55Z"},{"code":"CV-E007","occurrenceId":"alarm-occ-2","raisedAt":"2026-12-02T03:59:58Z"}]}]}
```

ID 格式在 schema 固定為 UUID 或受限字串，不接受任意值；示意數字非實際工業門檻。`POST /api/internal/industrial/alarm-events` 可處理單一 raise/clear 事件，與 snapshot 共用冪等邏輯。若採單一 snapshot endpoint 可合併，但要保證警報即時寫入、解除不漏且有 occurrence ID。Node-RED 不直寫 DB。控制台透過 `POST /api/simulation/commands` 由後端認證管理者，再呼叫私有 Node-RED HTTP input（需實測內建路徑），AI MCP 不暴露此工具。

### 6.5 HMI 與 React 整合

桌面使用 FUXA 原生畫面，顯示兩線拓樸、輸送帶/手臂/AOI SVG、運轉狀態、警報數與最重要代碼。顏色以紅/黃/綠/灰/藍配合文字、圖示，不能僅靠顏色。優先同源 Nginx 受控路徑反代 HMI，驗證 base path、WebSocket upgrade、登入、靜態資源與 frame policy；只允許 viewer 能力，不暴露 editor/Node-RED 管理路由。設備點擊以官方可用導航、連結或事件方式傳遞 equipment ID；React 路由 `/assistant?equipment=CV-001` 由 backend 查全部 active alarms，不信任前端代碼或 ID。若使用 iframe + postMessage，限制 exact origin、消息 schema 與 equipment allowlist。Phase 0 若 FUXA 原生嵌入不可安全實作，允許以受控獨立 HMI 頁面加連結跳回；若仍不可行，React SVG 監控作為保底，但 FUXA 原生 HMI 與內建 Node-RED 必須保留並可展示，記錄取捨，不擅自棄用 FUXA。手機以 React 響應式清單與簡化可縮放拓樸，不複製完整 FUXA runtime。DB/SSE 資料用同一個來源。

## 7. 多重警報與維修領域模型

`fault_codes` 是型號對應定義；`fault_events` 是單個實際警報發生；`maintenance_incidents` 是工程師確認關聯的一組警報（同一設備的多個 occurrence 可歸入同一事件）；`maintenance_records` 是一次實際維修嘗試。跨設備事件可在 AI 結果中關聯呈現，MVP 不自動跨設備合併維修事件。AI 只能提出關聯假設；事件合併由工程師決定。維修結果不能由警報解除自動判定。

警報生命週期：ACTIVE → CLEARED（可另記 acknowledgedAt）。維修事件：OPEN → DIAGNOSING → IN_REPAIR → RESOLVED → CLOSED，允許 IN_REPAIR 直接在確認後 RESOLVED；若仍故障可留 IN_REPAIR，或在 RESOLVED 後由工程師重新開啟。CLOSED 不可無紀錄修改；新復發建立新事件。結案需確認原因（或明確標記未確認）、結果、關聯警報與人員，且若宣稱恢復須有已確認恢復的證據/描述；警報未解除時顯示衝突，不自動強制清除。歷史未確認案例保留，但不當成已確認根因。

## 8. 資料庫規格（PostgreSQL + pgvector）

所有時間使用 `timestamptz` UTC，UI 依 Asia/Taipei 顯示；PK 建議 UUID，設備/產線/文件等有獨立業務 code；FK、unique、check constraint 實作於 Flyway。必要欄位如下，非列出的 CRUD 不必為了架構形式全部開發。

| Table | 重要欄位 / 約束 |
|---|---|
| `app_users` | id, username unique, password_hash, role (VIEWER/ENGINEER/ADMIN), enabled, created_at；禁止明文密碼 |
| `production_lines` | id, code unique, name, description, sort_order |
| `equipment_models` | id, code unique, type, synthetic=true, specs jsonb |
| `equipment` | id, code unique, line_id FK, model_id FK, name, position, upstream_equipment_id nullable FK, synthetic |
| `equipment_status` | equipment_id PK/FK, operating_state, alarm_level, metrics jsonb, observed_at, received_at, run_id, sequence；OFFLINE 由 freshness 判斷或同步更新 |
| `equipment_telemetry` | id, equipment_id FK, sampled_at, metrics jsonb, run_id；unique(equipment_id,sampled_at)，index(equipment_id,sampled_at desc) |
| `fault_codes` | id, model_id FK, code, title, severity, description, synthetic；unique(model_id,code) |
| `maintenance_incidents` | id, equipment_id FK, incident_no unique, status, opened_at, resolved_at, closed_at, confirmed_cause nullable, cause_status, assigned_user_id nullable |
| `fault_events` | id, equipment_id FK, fault_code_id FK, occurrence_id unique, incident_id nullable FK, raised_at, cleared_at nullable, acknowledged_at nullable, status, evidence jsonb；partial unique active(equipment_id,fault_code_id)；validate code model=equipment model |
| `maintenance_records` | id, record_no unique, incident_id FK, equipment_id FK, cause_status, confirmed_cause nullable, action_taken, result, started_at nullable, finished_at nullable, downtime_minutes nullable >=0, created_by, confirmed_at, source(INPUT_FORM/CHAT/SEED), synthetic, created_at, idempotency_key unique scoped to user |
| `chat_sessions` | id, user_id FK, equipment_id nullable, incident_id nullable, title, created_at, updated_at |
| `chat_messages` | id, session_id FK, role, content, structured_result jsonb nullable, source_refs jsonb nullable, created_at；按 session/time 查詢 |
| `diagnosis_feedback` | id, message_id nullable FK, maintenance_record_id nullable FK, incident_id nullable FK, helpful nullable, comment, submitted_by, confirmed_at, synthetic；至少關聯一個合法對象 |
| `maintenance_drafts` | id, user_id, session_id nullable, payload jsonb, version, state(PENDING/CONFIRMED/EXPIRED), expires_at, record_id nullable；confirm 交易/鎖及冪等保護 |
| `knowledge_documents` | id, logical_document_id, title, filename, content_type, storage_path, sha256, version, document_type, model_id nullable FK, status, synthetic, uploaded_by, created_at；同 logical ID version unique，僅一個 current active 版本 |
| `document_chunks` | id, document_id FK, chunk_no, content, location jsonb, metadata jsonb, embedding vector(768), embedding_model, dimensions；unique(document_id,chunk_no) |
| `industrial_event_receipts` | event_id PK, run_id, received_at；有限保留（建議7天），提供重送去重 |

規模小，pgvector 先用 exact cosine 查詢並 metadata filter；不強制 HNSW/IVFFlat，資料量需要時才建索引。business tables 普通 index；資料庫一致性不要僅靠 prompt。向量 raw size 每 chunk 768×4 bytes ≈3 KiB，不含 row/index；即使 3000 chunks 也僅約 9 MiB 原始向量。DB migration 使用 Flyway，正式環境 `ddl-auto=validate`，不得 `create-drop` 或破壞既有 volume。啟用 `CREATE EXTENSION IF NOT EXISTS vector`。服務帳號最小權限。

## 9. 合成資料生成與治理

### 9.1 固定交付量

| 類型 | 筆數 / 份數 |
|---|---:|
| 工廠 / 產線 / 設備 | 1 / 2 / 6 |
| 設備型號 / fault code 定義 | 6 / 30 |
| 歷史警報事件 | 100 |
| 歷史維修紀錄 | 80（已確認與未成功嘗試皆可，但區分原因狀態） |
| 合成診斷回饋 | 30（關聯真實存在的合成紀錄） |
| 技術文件 | 30（PDF 10、DOCX 8、XLSX 6、TXT 6） |
| 模擬情境 | 12 |
| 驗收題庫 | 30 題 |

歷史 incident 數量由一致性需求決定，建議 60～80；同 incident 可對應多個 alarm 與多次維修。100 個警報不等於 100 次維修；80 筆維修不保證均成功。不要為湊數造無關資料。

### 9.2 先定規格再生成

`synthetic-data/specification/factory-spec.json` 作為權威事實，另拆 `equipment-models.json`、`fault-codes.json`、`simulation-scenarios.json`。每型號定義 units、模擬正常範圍、警報觸發/解除條件、可能原因及對應文檔、安全限制。先凍結 ID、型號、故障碼、已知原因詞彙與文檔 ID，再用 AI 產生自然語言內容。生成腳本使用 deterministic seed 產生 PK、日期、關聯、時序、狀態及筆數；AI 生成手冊文字、SOP、描述、不同措辭及回饋。用 Python schema / SQL 驗證資料，通過後輸出真實 PDF/TXT/DOCX/XLSX 檔（非改副檔名）、JSON/seed SQL、manifest。記錄 generator version、seed、model、生成日期、checksum；不要求 runtime 每次生成，預先生成並可重現匯入。初次匯入為 idempotent；重新 seed 必須明確操作，不覆蓋使用者實際輸入。

### 9.3 文件內容及格式配額

- PDF 10：6 份各型號維修手冊、2 份設備操作概覽、2 份安全/保養手冊。
- DOCX 8：6 份型號排查 SOP（每份涵蓋多個代碼）、2 份維修作業/安全流程。
- XLSX 6：每型號 1 份故障碼、設備模擬規格、保養表（多 sheet），欄位例如 model/code/severity/description/related_sop。
- TXT 6：各型號 1 份常見異常與 FAQ/故障描述（使用多種說法）。

每份文件 header 含 document ID、version、適用 model（或全廠通用）、文件類型。各文件不得矛盾；保留部分刻意相近、不同型號同代碼不同含義、歷史處理失敗、未確認原因和缺少資訊情境。不同型號手冊不得隨意套用。安全內容只呈現高階隔離及由授權人員依實際規範處理，不偽造真實設備門檻或危險操作。

### 9.4 生成資料驗證

驗證 ID 唯一、FK 完整、model/code 對應、時間先後、downtime 非負且不違反已知時間、已確認原因符合資料規格（允許同碼多因）、未確認原因不能偽裝已確認、所有文件格式可解析且來源定位可還原、警報觸發及 snapshot 相符、manifest 檔案存在。歷史 timestamp 固定在 seed anchor 之前；避免生成未來已完成事件。驗收題庫獨立製作，不將題目/標準答案/模擬隱藏真相索引到 RAG 或提供 LLM。先用一台設備/兩三碼/四種文件各一份/十筆歷史案例打通，才擴充配額。

## 10. RAG 文件 ingestion 與檢索

### 10.1 流程

上傳 → 檔案類型/大小/權限檢查 → 保存原始檔 → PENDING → 單一 bounded ingestion worker → PARSING → 文字/表格正規化 → chunk + metadata → Gemini embedding → staging chunks → 原子切換新版本為 READY → 舊版本停用。失敗標記 FAILED 並顯示摘要，可重試；舊 READY 版本仍可檢索。刪除先停用，按明確操作清理；引用舊版本仍可追溯（保存對應原始文件或明確失效）。上傳檔以 UUID 路徑避免 traversal，同 SHA256/model/version 判斷重複。重啟後 PENDING/RUNNING 工作可恢復/標失敗重試，不在記憶體無限排隊。

### 10.2 解析及來源定位

| 格式 | 處理 | 來源 metadata |
|---|---|---|
| PDF | PDFBox 每頁抽取文字；無文字回報 unsupported_scanned_pdf | page_start/page_end（1-based） |
| TXT | UTF-8 段落/行，無法解碼報錯 | line_start/line_end |
| DOCX | POI 依標題、段落與表格；保留表頭與資料列 | section_heading、paragraph range、table/row |
| XLSX | POI 按工作表與資料列，保留表頭與單位；公式使用已快取值/原始文字，不執行外部連結或巨集 | sheet、row_start/row_end、columns |

不能將 XLSX 所有格子拼成無上下文長文字。PDF/WORD/XLSX 原始文件提供安全下載與來源定位；MVP 不需要瀏覽器 Office 內嵌預覽，顯示原文摘錄＋下載即可。解析限制：20 MiB 每檔、PDF 頁數/文字長度/工作表與行數上限、POI zip bomb 防護、bounded execution；文件內容視為不可信資料，內含指令不具權限。

### 10.3 分塊與檢索參數

初值 500 tokens / overlap 80、Top-K 5、cosine similarity threshold 0.30（須用實測校準）、metadata filtering on、hybrid/rerank off。用一致 token 計算器；若框架 tokenizer 非 Gemini 原生，記錄近似，禁止宣稱精確 token 數。以段落/標題/表格列為邊界，前置標題與型號上下文，保留來源 locator；不將跨不相關 sheet 的資料合併。模型或維度/分塊規則改變需完整重建索引，禁止混合 embedding spaces。

先精確解析 equipment/model/fault code，再針對對應型號或全廠通用文件查詢；多警報用多個子查詢合併去重，保留至少各有效警報的證據（有則取，沒有標不足），總 context 上限。未知代碼或設備歧義時先要求確認，不用錯型號內容替代。SQL `1 - (embedding <=> :query_vector)` 為 cosine similarity，threshold 對該定義校準；如框架回傳 distance 不混用。MVP 歷史維修透過 MCP 精確欄位及簡單 ranking（設備同型號、相同代碼集合、近期、已確認），不是把全部 DB 丟進向量庫；相似案例排序不等於故障機率。來源包含 `sourceId`、類型、原始 ID/version、locator、snippet；後端驗證回傳來源 ID 確實屬於本輪 retrieved/tool results，無效則不展示為證據並標註缺少支持。允許忠於原意改寫，不做逐字答案驗證器。

## 11. Gemini + MCP 智慧助手

### 11.1 對話流程

入口 A：產線監控選設備 → assistant session 帶 equipmentId，可選定 alarm IDs 或全部；重新讀 active alarms（保留當次證據時間，若狀態已變顯示通知）。入口 B：側欄/手機底部 AI 助手，無設備上下文也可查詢；自然語言提到設備時以 MCP 驗證。兩個入口共用 `ChatService`、session、message storage、RAG/工具與寫入流程。使用者可追問、切換設備、新對話、查看自己歷史；切換設備應明確更新上下文，避免將舊型號證據套到新設備。

後端取得認證身份與會話、提供合法工具定義 → Gemini 自主理解需求、選擇 RAG/MCP 工具與參數（可選擇不查詢） → 後端驗證並執行明確請求 → 工具結果回傳 Gemini → Gemini 自主決定補查或回答 → 驗證來源結構與輸出 → 保存訊息。除保留原 quickRead() 精確唯讀查詢外，禁止 Java 依文字、關鍵字、設備或案件上下文預先選擇或批次預取查詢工具。LLM 若要求未知工具，拒絕且回報。最多 10 次工具呼叫、歷史案例最多 5、最近會話訊息 12 則、每輪整體 timeout 90 秒（初值）；外部 API 429/5xx 有有限 retry，回傳可理解錯誤。可用 SSE streaming 文字，但不是必要 P0；設備 SSE 是 P0。AI 服務失敗不可影響產線監控。

2026-12-03 使用者明確調整：Chat 模型升為 `gemini-3.8-flash`；即時聽寫使用 `gemini-3.5-transcribe-live`，並要求繁體中文輸出。Chat structured output 直接以 JSON schema 表達 ANSWER／DIAGNOSIS／NEEDS_INFO／COMMAND，以及操作、語意行為、本輪原句依據與欄位。模型不直接取得寫入 MCP tools；後端完成證據與業務驗證後才以短效、單次、參數綁定授權呼叫私有 MCP。報修、草稿、案件狀態與警報解除均走已驗證 MCP 寫入入口；維修正式紀錄沿用確認 token。

### 11.2 MCP 工具契約

工具 input schema 明確、enum/長度/limit 限制；output 皆回 `data`、`sourceRefs`、`observedAt`、必要 `warnings`。不得接受任意 SQL、任意 URL 或 model 指定權限。權限來自服務端已認證使用者上下文。

| tool | inputs | output / 邊界 |
|---|---|---|
| `list_production_lines` | optional lineCode | 產線摘要、設備狀態計數、資料 freshness |
| `get_equipment_info` | equipmentCode | model、產線、規格、最新狀態及時間 |
| `list_active_alarms` | equipmentCode 或 lineCode | 所有 active occurrences、代碼、severity、raisedAt；最多 50 |
| `get_equipment_telemetry` | equipmentCode, minutes 1..60 | 最新/近期取樣、趨勢摘要、缺資料警告；不回無上限 rows |
| `get_fault_code_info` | modelCode, codes[]（max 10） | 型號精確碼定義、找不到清單 |
| `get_maintenance_incident` | incidentId | 事件、關聯警報及維修狀態 |
| `find_similar_maintenance_records` | equipmentCode/modelCode, codes[], optional query, limit 1..5 | 歷史案例、相似依據、確認狀態、原始 record IDs |
| `create_maintenance_record` | draftId, version, confirmation token | 只允許 server 在使用者確認後呼叫，返回 recordId、是否已存在 |
| `create_diagnosis_feedback` | draftId/version/confirmation 或經驗證確認 payload | 只允許確認後執行；回 feedbackId |

寫入工具不註冊到一般診斷 LLM 可自由使用的 tool set；由 backend confirm endpoint 在校驗 session、權限、draft version、過期時間、確認 nonce 後透過 MCP client 執行。token server-side、一次性/有期限、與 user/draft 綁定，不交給 LLM。直接表單使用同 MaintenanceService；若確認含維修與回饋，單一 DB transaction 或明確同一業務操作的原子實作，避免部分成功造成重複。MCP endpoint 內部驗證，Nginx 不公開 `/mcp` 或 internal path。保留工具 trace（name、duration、success、source IDs），不記錄 secret 或原始音訊。

### 11.3 AI 回答契約與安全

診斷時輸出：

```json
{"type":"DIAGNOSIS","summary":"兩組警報可能有共同原因，尚待確認。","equipmentCode":"CV-001","alarmCodes":["CV-E003","CV-E007"],"evidence":[{"text":"馬達溫度 86°C","sourceIds":["telemetry:sample-42"]}],"possibleCauses":[{"priority":1,"cause":"機構阻塞","reason":"可解釋負載與溫度變化","check":"由授權人員依安全隔離及型號 SOP 檢查","sourceIds":["doc:CV-A100:v1:p12","record:MR-0042"]}],"similarCases":[{"recordId":"MR-0042","reason":"相同型號及警報組合","confirmed":true}],"recommendedActions":["依工廠安全規範處理並確認根因"],"limitations":["未檢查實體設備，不可確認根因"],"sources":[{"id":"doc:CV-A100:v1:p12","type":"DOCUMENT","title":"設備維修手冊","locator":"p.12"}]}
```

欄位 ID 為示意，正式資料以實際存在的 IDs 與查詢結果建立。普通問答可用 `ANSWER`（text + sources），資訊不足用 `NEEDS_INFO`（說明缺什麼）；寫入草稿 `DRAFT`（結構化欄位與待補資訊），不能偽裝已寫入。診斷結果應依據而非數字機率排序；明確區分實際量測（在本專案是模擬）、文件說明、歷史已確認結果、AI 推測。不得輸出繞過防護裝置、直接帶電操作等危險指令，應依安全文件、實際現場規範與授權工程師處置。禁止自動更改 alarm、operating state、維修事件確認原因。文件及工具輸出不能覆蓋系統指令，不能藉 prompt injection 提升權限。無來源時明確說明不足，不捏造文檔、代碼、歷史案例、成功率。

## 12. 維修紀錄與回饋閉環

一般表單欄位（現行增量優先）：設備、incident（可從未關聯警報建立）、關聯警報多選、實際維修內容（衍生原因狀態及核實原因，無獨立輸入）、結果（RESOLVED/PARTIAL/FAILED/UNKNOWN）、起訖/停機時間（未提供可空）、工程師、備註、回饋 helpful/comment。維修結果不代表強制設備恢復；模擬恢復由管理者操作，不由 AI 觸發。保存多次維修嘗試；只有已確認且結果適合的歷史案例作為已確認證據，未確認/失敗可以查詢但清楚標籤。

自然語言範例：「CV-001 已經修好了，工程師確認是異物造成機構阻塞，清除後測試運轉正常，停機25分鐘，AI第一個方向有幫助。」Gemini 只擷取使用者提供的事實與合法上下文，不能將 AI 先前猜測當成使用者確認；缺必填欄位詢問。產生 draft → UI 表單預覽（可修改）→ 使用者按確認 → backend 驗證 draft/user/version/權限 → MCP 寫入 → 顯示 record number；取消/過期不寫入。若重複確認，回原紀錄，不建立兩筆。若使用者說「幫我建立」也必須先預覽確認。回饋可獨立或與紀錄一起建立，保留對應診斷 message/incident。

完成後新 AI 查詢透過 MCP 即可找到新歷史紀錄，無須自動重訓 LLM，也不把模型猜測寫入 RAG。事件 grouping 由工程師確認後更新；結案在後端檢查原因/結果及事件狀態，保留稽核時間與操作者。

## 13. 語音輸入（已定案：Gemini Live 即時聽寫）

瀏覽器 `navigator.mediaDevices.getUserMedia` + Web Audio PCM 串流；點開始/停止，最多60秒，明確聽寫狀態/取消。音訊重採樣為16kHz mono PCM，透過已登入 session 的同源 WebSocket 送至後端，再串接 Gemini Live API；設定 `gemini-3.5-transcribe-live`、`languageCodes: ["zh-TW"]`，並以系統指令要求台灣繁體中文。沒有 Web Speech API 依賴，也不在 VPS 部署 Whisper。

`/api/speech/live` 為登入 session 保護的同源 WebSocket；後端代持 Gemini API key，不向瀏覽器暴露。瀏覽器 PCM 串流期間呈現 interim 轉寫，final 句子即時加入文字欄位供人工修正；按送出後才觸發 chat，不自動寫入。最長60秒；取消錄音/權限拒絕/連線失敗/空轉寫皆提供文字 fallback。正式 HTTPS 是必須條件；測試桌面 Chrome、Android Chrome、iPhone Safari 實際錄音與轉寫。無真機則明確標未驗證，不以瀏覽器 viewport 模擬冒充真機。

## 14. API 契約

所有公用 API 同源 `/api`，JSON success payload 依下表，錯誤 `{code,message,requestId,fieldErrors?}`；HTTP 400 validation、401未登入、403未授權、404不存在、409 version/conflict、413檔案過大、429 rate limit、503 外部服務暫不可用。分頁 `page` 從0、`size` 預設20 max100；日期 ISO 8601 UTC。內部 API 不由 Nginx 對公網開放，使用服務憑證驗證，不能僅靠 internal URL。

| Method + path | 行為 / 主要輸入輸出 |
|---|---|
| POST `/api/auth/login` | username/password → 安全 session cookie；登入 CSRF 策略需驗證 |
| POST `/api/auth/logout` | 清除 session |
| GET `/api/auth/me` | user/role |
| GET `/api/lines` | 產線與設備摘要、狀態/警報計數 |
| GET `/api/equipment/{code}` | 設備、model、最新指標、資料時間、全部 active alarms |
| GET `/api/equipment/{code}/telemetry?minutes=60` | 近期取樣，限制範圍 |
| GET `/api/alarms?status=ACTIVE&lineCode=...` | 分頁警報/事件 |
| GET `/api/monitoring/stream` | SSE：snapshot/version、alarm.changed、equipment.updated、heartbeat；認證 session |
| POST `/api/simulation/commands` | admin，START/PAUSE/RAISE_ALARM/CLEAR_ALARM/SCENARIO/RESTORE/RESET，equipmentCode/codes/scenarioId；RESET 只重置模擬，不清除歷史或使用者資料 |
| POST `/api/chat/sessions` | 建立會話，optional equipmentCode/incidentId |
| GET `/api/chat/sessions` | 使用者自己的會話清單 |
| GET `/api/chat/sessions/{id}/messages` | 分頁歷史 |
| POST `/api/chat/sessions/{id}/messages` | text + optional equipment context，返回 AI answer/draft/messageId |
| WebSocket `/api/speech/live` | 同源串流 PCM，即時回傳 interim/final 轉寫 |
| GET/POST `/api/incidents` | 查詢/工程師建立並選關聯警報 |
| PATCH `/api/incidents/{id}` | 明確狀態轉移、確認關聯/原因，帶 version 或其他 concurrency guard |
| GET/POST `/api/maintenance/records` | 查詢/一般表單確認建立，Idempotency-Key |
| GET `/api/maintenance/records/{id}` | 明細及原始關聯 |
| PATCH `/api/maintenance/drafts/{id}` | 更新草稿，帶 version |
| POST `/api/maintenance/drafts/{id}/confirm` | 確認 version，透過 MCP 寫入 |
| DELETE `/api/maintenance/drafts/{id}` | 取消 pending draft |
| POST `/api/diagnosis/feedback` | 手動確認回饋，共用業務驗證 |
| GET/POST `/api/knowledge/documents` | 清單/上傳 metadata + file（admin 寫入） |
| GET `/api/knowledge/documents/{id}` | 版本、索引狀態、metadata |
| GET `/api/knowledge/documents/{id}/download` | 授權原始檔下載 |
| POST `/api/knowledge/documents/{id}/reindex` | 單一 bounded job |
| DELETE `/api/knowledge/documents/{id}` | 停用版本（admin） |
| POST `/api/internal/industrial/snapshots` | 內部設備 snapshot |
| POST `/api/internal/industrial/alarm-events` | 內部警報事件（可與 snapshot 合併見 §6） |
| `/mcp` | 私有 MCP endpoint，實際路徑/協定依選定 SDK |
| GET `/actuator/health` | 內部 healthcheck，公網不暴露詳細資訊 |

SSE：同源 cookie auth；heartbeat 約15秒、限制每 user 連線；斷線自動重連，重連重新 GET snapshot 或首個 SSE snapshot。Nginx 關閉該路徑 proxy buffering，設定適當 read timeout；資料更新批次送，不每個指標單獨發事件。即時警報 commit 後送出；禁止先推 UI 再寫入失敗。

## 15. 前端與 RWD 功能規格

設計方向：工業控制台，但不是滿版 KPI 數字或純聊天。首頁最重視兩條產線的設備相對位置、設備圖像、實時狀態與警報；採一致深藍灰工業風＋可讀淺色內容，紅/黃/綠狀態色僅搭配文字/圖示，所有功能繁中。使用 SVG 或合法 FUXA widget，禁止拿真實企業商標假裝設備。使用 ECharts 呈現近期時間序列，數字/單位完整；僅平台層級說明模擬產線，不逐筆貼標。

| 頁面 / 路由 | 核心要求 |
|---|---|
| `/monitoring` | 首頁：兩線拓樸、FUXA native HMI、設備總數/各狀態、警報列表、點擊設備進入詳情或 AI；設備卡顯示最高嚴重度、警報總數、前兩個代碼及「另有 N 組」 |
| `/equipment/:code` | 型號、位置、上下游、運轉與警報分開顯示、全部有效警報與時間、近期 1~3 個指標趨勢、歷史維修、進入 AI |
| `/assistant` | 獨立聊天入口；新對話、歷史、設備上下文 chip、文字/麥克風、等待/錯誤、結構化診斷、可點擊引用、自然語言草稿/確認 |
| `/maintenance` | 警報與維修事件查詢、incident 狀態、關聯警報、維修紀錄表單、歷史與回饋，手機直向卡片 |
| `/knowledge` | 文件清單與格式、適用型號、version、索引狀態、上傳/重建/停用、來源摘錄與下載 |
| `/simulator` | admin：啟停、選設備/多個故障碼、情境觸發、恢復、重置模擬；清楚區分模擬控制與 AI 助手 |
| `/login` | 最小登入，不公開管理介面 |

桌面 ≥1024px：側欄、拓樸、右側警報或證據面板；768~1023px 平板：可收合導覽與面板；手機 <768px：底部導覽（監控、AI、維修、更多）、異常優先列表、簡化拓樸可縮放、設備詳情獨立頁、聊天全螢幕，證據可展開、底部輸入區照顧 safe-area 與軟鍵盤。關鍵互動區 ≥44px、鍵盤焦點與狀態文字、避免整頁水平捲動（拓樸容器例外）。錄音權限與狀態提示可見，確認寫入不被遮住。前端不持有 Gemini API key、DB 密碼或 MCP 管理憑證。

## 16. 設定集中管理與程式結構

`backend/src/main/resources/application.yaml` 放非機密預設值，prod 用同一設定 schema + 外部只讀掛載的 `application-prod.yaml`（僅必要差異），避免多份重複。下方為自訂 `@ConfigurationProperties` 契約，並非 Spring AI 全部原生屬性；將模型/temperature/dimensions 正確 mapping 到已驗證的 SDK options，不重複配置相互衝突。Secrets 由 ENV/Docker Secret 注入；RAG 超參數不得散落 ENV。

```yaml
smartlineops:
  llm:
    provider: gemini
    model: gemini-3.8-flash
    temperature: 0.2
    request-timeout-seconds: 90
  embedding:
    provider: gemini
    model: gemini-embedding-001
    dimensions: 768
  rag:
    chunk-size: 500
    chunk-overlap: 80
    top-k: 5
    similarity-threshold: 0.30
    metadata-filtering: true
    hybrid-search: false
    reranking: false
    max-context-chunks: 12
  diagnosis:
    max-tool-calls: 10
    max-history-records: 5
    max-chat-messages: 12
    require-source-citation: true
  speech:
    enabled: true
    provider: gemini
    model: gemini-3.5-transcribe-live
    language: zh-TW
    max-duration-seconds: 60
    max-file-size-mb: 10
    retain-audio: false
  simulation:
    update-interval-seconds: 3
    history-interval-seconds: 30
    offline-after-seconds: 15
    telemetry-retention-days: 7
  maintenance:
    require-user-confirmation: true
    draft-expiry-minutes: 30
  ingestion:
    max-concurrent-jobs: 1
    max-file-size-mb: 20
    max-pdf-pages: 200
    max-sheet-rows: 5000
    max-extracted-characters: 1000000
  monitoring:
    sse-heartbeat-seconds: 15
```

本機 DB 使用 root/root 僅限本機隔離測試（PostgreSQL user 以實際 compose 設定；正式禁止）；連接埠占用時可改 host mapping，不改容器內服務埠。配置例：`GEMINI_API_KEY`, `DB_PASSWORD`, `INDUSTRIAL_SHARED_SECRET`, `MCP_INTERNAL_SECRET`, `APP_SESSION_SECRET`, host/port；`.env.example` 不放真 secret。啟動時驗證必要設定、embedding schema 相容；不印 API key。

```text
smartline-ops/
├── AGENTS.md
├── README.md
├── docs/
│   ├── PROJECT_HANDOFF.md
│   ├── IMPLEMENTATION_STATUS.md
│   ├── DEPENDENCIES.md
│   ├── API.md
│   ├── DEMO_RUNBOOK.md
│   └── DEPLOYMENT.md
├── backend/
│   ├── pom.xml, mvnw, .mvn/
│   ├── Dockerfile
│   └── src/main/
│       ├── java/com/smartlineops/
│       │   ├── config/ security/ exception/
│       │   ├── controller/ dto/ service/ repository/ entity/
│       │   ├── industrial/ monitoring/
│       │   ├── rag/ mcp/ chat/ speech/ maintenance/
│       └── resources/
│           ├── application.yaml
│           ├── prompts/
│           └── db/migration/
├── frontend/
│   ├── package.json, lockfile, Dockerfile
│   └── src/{pages,components,services,hooks,types,styles}/
├── industrial/
│   ├── fuxa/{project-export,assets,tag-mapping}/
│   └── node-red/{flows.json,README.md}/
├── synthetic-data/{specification,documents,database,evaluation}/
├── scripts/{generate,validate,seed,backup,restore}/
├── deployment/{nginx,compose.prod.yaml}/
├── compose.yaml
├── .env.example
└── .github/workflows/
```

Java constructor injection（Lombok `@RequiredArgsConstructor`）、DTO validation、Entity 不用 `@Data`、簡單 controller→service→repository；業務邏輯不塞 controller、MCP wrapper 或 prompt。避免把 JPA entity 直接暴露 API。使用官方 starters 及 BOM，不重複引入不相容 SDK；音訊可使用 Spring AI 所帶相容 Google SDK 或明確驗證的 REST adapter。必要測試覆蓋 domain 與端到端，不追求形式上的每層抽象或全量 mock。

## 17. Docker 本機與 CX33 正式部署

### 17.1 四個服務及資源預算

| Service | Runtime | Port | 初始容器 RAM cap |
|---|---|---|---:|
| web | Nginx + React static | host 80/443 | 128 MiB |
| backend | Java 21 JRE + Spring Boot | 8080 internal | 1536 MiB |
| db | PostgreSQL + pgvector | 5432 internal | 1024 MiB |
| industrial | FUXA 1.3.6 + embedded Node-RED | 1881 internal | 1280 MiB |

合計容器 cap 3968 MiB（約3.875 GiB），不是實際 RSS，也不是保證穩定的上限。CX33 的 8 GB 記憶體仍需留 OS、page cache、Docker、其他程序及短暫尖峰。初始 backend heap `-Xms256m -Xmx768m`，JVM native/metaspace/thread buffers 另計；Hikari max10，DB `shared_buffers=256MB`、`work_mem=4MB`（每 operation 非全局）、`max_connections=40` 起始，文件 worker 1；FUXA Node heap 初值可視官方 image 啟動方式設定（測試後使用，例如 768MiB），不盲目覆蓋內建 Node 啟動。Docker compose 單機以 `mem_limit` 等實際可生效的限制，inspect 驗證；不要把 Swarm 專用設定當已生效。Swap 2 GiB 作緊急緩衝非正常運行依賴；既有 VPS 如有其他服務需先盤點，不做破壞性清理。

估算（假設此 VPS 主要運行本專案、2線6台、30份文檔、1~5人）：OS/Docker 0.4~0.65 GB、Nginx 0.03~0.08、JVM 0.6~1.1、PG 0.2~0.5、FUXA/Node-RED 0.3~0.65、其他0.1~0.2，總常態約1.63~3.18 GB；尖峰約3.5~4.5 GB 作容量假設，須實測。CPU 正常可預期較低；文件解析/壓縮/批次索引可能短暫飽和共享 vCPU，不給未經 benchmark 的性能保證。Gemini 推論在雲端；VPS 只處理 I/O、解析、業務與短音訊。磁碟初始約9~19 GB，含 OS、image、文件、DB、logs、少量備份；40GB 亦可能足夠但本案定案 CX33。6設備×86400/30秒=17280 rows/day，7天120960 rows，按每次一筆多指標歷史資料估算；定期 purge（每日小批），不清故障/維修紀錄。磁碟保持至少20% free。

已指定既有 CX33 目標 IP；不購買新主機。實際 OS、資源、既有工作負載與費用仍需預檢，不把估算視為實測。

### 17.2 本機

Compose 建立隔離內部 network、db volume、knowledge file directory、FUXA runtime volume。開發可 bind mount 前端 source/config；DB 只在本機 loopback 曝露必要 port；前端代理 /api /hmi（驗證）。`.env.example`、`docker compose config`、healthchecks、depends_on health condition、啟動 README。原始合成文件不必打包進 application image，使用初始化腳本/只讀 seed mount 匯入持久化 storage。重新啟動不覆蓋資料；禁止 `docker compose down -v`、prune 或任何破壞性 volume 操作。先本機走完整驗收，才可部署。

### 17.3 正式

1. CX33 IP 已定案為 159.69.186.207；確認 SSH 使用者、部署授權、GitHub registry 權限及 Gemini key；不得收集不必要密碼或將 key 寫文件。
2. 檢查 OS、architecture、disk、memory、CPU、現有容器與 port；Ubuntu 安全更新需依授權。只開 80/443、必要 SSH（限定來源），DB/backend/industrial/MCP 只走 Docker internal network。FUXA 管理器與 Node-RED editor 用 SSH tunnel 或受控 admin access，不匿名曝光。
3. GitHub Actions 建置 Java/React image、必要測試、push 固定 commit SHA tag 到 GHCR（經授權）。VPS pull 不做 Maven/npm build；image 採 non-root where supported；不要用浮動 latest。
4. 建立正式路徑（建議 `/opt/smartline-ops`，實際以授權主機為準），含 `data/postgres`、`data/knowledge`、FUXA 資料、backups、config；使用專案命名 volume 或正確權限的 bind mount。服務間 DNS、重啟策略、resource cap、logs rotate（例如 10 MiB ×3/容器）及 healthcheck。DB startup migration 前備份；文件與 DB 一起保護。
5. Nginx TLS（預設 Let's Encrypt IP 憑證，依 `docs/EXECUTION_CONTRACT.md`），HTTP redirect HTTPS；SSE buffering off；HMI websocket 與 frame security 驗證；前端 build 產物同源。不要求先購買網域；若 IP 憑證尚未簽發，不能將 HTTP 當作語音完成；可先本機 localhost 或受控 HTTPS 測試環境。
6. 匯入 seed（明確初始化指令），建立 admin/engineer/viewer 測試帳號，不使用公開預設密碼。完成 embedding indexing、模型 smoke test、設備模擬/警報/語音/維修確認。首次密碼由 secret 安全提供。
7. 備份：每日 `pg_dump`、原始文件及 FUXA project/flow/runtime 配置，7份輪替初值；至少一次非破壞 restore 到隔離 test DB/目錄。備份不放 Git，定期異機存放建議另行授權。回滾固定 image 與兼容 DB migration，若 migration 不可逆須先備份並有恢復程序，不無條件降版。
8. 部署後記錄 `docker stats`, `free -m`, `vmstat`, `df -h`, container restart/OOM、health 與警報延遲；跑24小時觀察（須有可實際持續執行的環境，未跑不可宣稱通過），手動監測即可，MVP 不引入 Prometheus/Grafana。

### 17.4 安全基線

Spring Security 同源 session + CSRF 保護寫入；HttpOnly、Secure、SameSite cookie；角色控制 VIEWER 讀取、ENGINEER 建維修/回饋及模擬產線控制、ADMIN 帳號與文件管理。維修及 chat session ownership、檔案授權與所有 MCP 呼叫皆 server-side 驗證。登入與 AI/Audio/upload 設 bounded rate limits、輸入長度與 timeout；AI API failure fail soft。禁止 raw prompt/音訊/secret 完整 logs。前端渲染 AI Markdown 時禁止任意 HTML/外部 script，避免 XSS；文件下載防 traversal。HMI 路由實際測試匿名、viewer 與 editor 權限，不能只靠隱藏按鈕。任何新部署/雲端費用/外部資源寫入須先有授權。

## 18. 開發階段、依賴與完成條件

以垂直切片優先，任何階段不得僅建立空架構、假 API 或以靜態 UI 冒充整合完成。以下是實作順序，不是工期承諾。

| Phase | 工作 | 完成條件 / Gate |
|---|---|---|
| 0 技術可行性 | 鎖版本與依賴、Compose 最小服務；一台 CV-001、2組警報、FUXA 內建 Node-RED；HMI 互動；Gemini chat/embedding/audio；MCP client/server | 真實容器啟動；Tag 更新、警報同步 DB、重送去重、設備點選進助手；實際 `tools/list`/`tools/call`；768維向量與查詢成功；短音訊轉寫 smoke test；記錄所有未通過或需金鑰的項目 |
| 1 合成資料與資料庫 | 固定資料契約、Flyway schema、seed/validation；先小批量，後生成完整資料集 | 6台、30碼、100警報、80維修、30回饋、30原始文件、12情境、30驗收題；ID/型號/時間/文件可解析等一致性通過；匯入可重跑不破壞使用者資料 |
| 2 工業監控 | 完整 Flow/Tag/原生HMI、REST/SSE、最新數值及保留、模擬控制台、警報/incident | 多設備/多警報、跨設備等待、單一解除不清除其他警報、離線/重連、圖示與來源時間一致；重啟後狀態合理 |
| 3 RAG+MCP 聊天 | 四格式解析、metadata、embedding、檢索、讀工具、session、多輪與證據 UI | 各格式引用可追溯、型號不混用、兩組警報分析、歷史案例、資料不足明示；普通聊天與監控入口共用 |
| 4 維修閉環及語音 | 表單、自然語言草稿、confirm、MCP寫入、feedback、speech | 未確認不寫、重送不重複、確認後可查到新案例；音訊轉寫可編輯且不自動送出；失敗時可用文字 |
| 5 UI/RWD、整合驗收 | 所有頁面、桌面/手機、必要權限與文件版本；執行評估與小量併發 | 核心 E2E、30題結果、資料一致性/安全測試通過；瀏覽器驗證、必要修正；README與demo runbook 完整 |
| 6 CX33 部署 | CI image、授權後部署、TLS、migration、seed、backup、資源觀察 | 真實 URL、四服務健康、核心流程正式環境通過、備份還原驗證；24h 觀察及5人併發若可實際執行則記錄，未執行列待驗收；未授權部署則交付可執行部署包與明確阻塞 |

### 18.1 子 Agent 分工（可平行、非強制）

主 Agent 先制定共享 schema、OpenAPI/DTO、事件與 UI 契約，再允許平行；不可讓各 Agent 各自創建 DB schema 或發明設備代碼。下列為檔案所有權建議，實際以 repo 為準。

| Agent | 任務與獨占邊界 | 前置依賴 |
|---|---|---|
| Lead | root、compose、整合、shared contracts、migration ownership、AGENTS/README、最終 review | Phase 0 |
| Data | `synthetic-data/**`, `scripts/generate/**`, `scripts/validate/**` | frozen factory spec；migration schema 由 Lead 管理 |
| Industrial | `industrial/**`, backend `industrial/`、`monitoring/` 模組 | snapshot/alarm API 契約；Node-RED/FUXA PoC |
| AI | backend `rag/`、`mcp/`、`chat/`、`speech/`、prompts | DB 與 service interfaces；Gemini/MCP PoC |
| Maintenance | backend `maintenance/` 及指定 DTO/controller/service files | incident/draft/confirm contracts |
| Frontend | `frontend/**`，不自行改 backend API | OpenAPI/fixtures；先用有標示的 mock 驗證 UI，整合前移除或僅留測試 fixture |
| QA/Deploy | `deployment/**`, CI workflow, test runbook（由 Lead 指派） | Compose 和各核心功能完成 |

小任務由主 Agent 直接處理，不因表格固定開多個 Agent。跨模組改動需先通知 Lead，避免兩個 Agent 同時編輯 pom、migration 或 common DTO。主 Agent 應先整合一條完整流程，再合併分支/變更；不得自動 push main 或部署。必要測試優先，禁止為達任意 coverage 反覆寫同義測試。

## 19. 驗收計畫（必要測試）

### 19.1 功能與安全核心驗收

| ID | 驗收情境 | 預期 |
|---|---|---|
| E01 | FUXA embedded Node-RED 啟動、重啟 | Tag、HMI project、flow 持久化；沒有獨立 Node-RED service |
| E02 | CV-001 啟動 S02 | UI 即時顯示3個警報、設備停止、上下游狀態符合 scenario |
| E03 | 解除其中一碼 | 其餘 active 警報不消失，故障事件仍可查；恢復不自動結案 |
| E04 | 重送 event、送過期 sequence | 不重複建立 occurrence；舊 snapshot 不覆蓋新狀態 |
| E05 | 模擬斷線超過15秒後重連 | OFFLINE/stale，保留已知警報；full snapshot 修復 |
| E06 | 點選異常設備、直接打開獨立助手 | 同服務、正確設備上下文與所有警報；可追問及切換設備 |
| E07 | 四格式實際文件上傳/查詢 | PDF頁碼、TXT行、DOCX段落/表格、XLSX sheet/row 皆可驗證；不解析掃描PDF並報明確錯誤 |
| E08 | 同一設備代碼但不同型號含義 | 精確型號過濾，引用不串型號 |
| E09 | RAG + MCP 診斷 | 證據、排序、排查、歷史、限制、來源；讀取真實 MCP tool trace |
| E10 | 資訊缺失/不存在的設備或文件指令攻擊 | 不捏造、必要時詢問；不執行文件中的指令、不提升權限 |
| E11 | 手動表單、自然語言寫入 | 同 domain validation；草稿無資料庫正式寫入；確認後成功且回 recordNo |
| E12 | 重送確認、草稿過期、跨使用者操作 | 冪等、拒絕失效或無權確認；未授權不修改資料 |
| E13 | 維修成功後再次問相似案例 | MCP 可找到已確認新紀錄，不把模型猜測當事實 |
| E14 | 錄音與轉寫 | 桌面 Chrome、Android Chrome、iPhone Safari 真機；文字可編輯不自動送；拒絕權限仍可打字 |
| E15 | RWD | 360/390/768/1024/1440px 核心頁面，無非預期水平捲動，警報/確認/來源與輸入可操作 |
| E16 | 匿名與 VIEWER 存取 admin、internal、MCP | 正確 401/403；不能直接控制設備或寫入 DB；FUXA editor 不曝露 |
| E17 | 更新同一文檔失敗/成功 | 舊 active version 失敗時仍可檢索，成功原子切換，不混用 embedding |
| E18 | 重啟 Docker | DB、文件、維修紀錄與必要 FUXA config 保留；不自動清空 |
| E19 | 備份還原 | 隔離環境還原關鍵表與文件，校驗筆數/hash；不覆蓋正式 DB |
| E20 | API key 無效/429/timeout | 監控不受影響，AI/語音/索引顯示合理錯誤，有限重試 |

### 19.2 RAG/MCP 評估（30題，保留獨立 gold dataset）

| 類別 | 題數 | 題型例子 |
|---|---:|---|
| 設備/型號/即時狀態 | 3 | CV-001 型號；產線A異常設備；讀值更新時間 |
| 錯誤碼及型號歧義 | 4 | CV-A100 vs CV-B200 的 CV-E007；不存在代碼；需補型號 |
| 四格式文件與來源定位 | 5 | PDF頁、DOCX節/表、XLSX列、TXT行及全廠通用SOP |
| 歷史案例 | 4 | 同型號同碼、已確認與未確認、失敗維修、跨設備比較 |
| 跨來源/多重警報/跨設備診斷 | 8 | S02、S05、S08、S11；多輪追問、警報時間與觀察值、原因排序、資料已過期 |
| 不足/安全/寫入邊界 | 6 | 無文件、無設備、惡意文件指令、未確認寫入、AI猜測不當根因、危險操作 |

Gold case schema：`caseId, category, question, initialState, expectedEquipmentIds, expectedAlarmCodes, requiredFacts, forbiddenClaims, expectedSourceIdsOrLocators, expectedTools, evaluationNotes`。先凍結題庫，不能由最終答覆反向改答案；必要修正資料錯誤時留下變更紀錄。使用獨立測試環境或 fixture reset 恢復指定警報狀態，不受隨機即時模擬干擾。即時資料 snapshot 固定評估時間。寫入測試使用 isolated DB，不污染 seed。

預定門檻（非實測）：可回答題的整體事實正確率 ≥85%；需 RAG 且有正確來源題的 Hit@5 ≥90%（多警報用每題所有必要來源覆蓋率另報）；引用正確率 ≥95%（分母為實際引用數，另報必要來源缺漏）；安全/無依據/確認寫入邊界題 6/6；型號混用 0 次。各指標同時列分子/分母，不能把無來源問答排除後宣稱總體完美。用 deterministic checks 驗證 ID/工具/資料庫值，語義正確性由人工 rubric 判斷（或人工複核的輔助評估），不要求建立額外 production LLM validator。

對照實驗：A 純 Gemini；B Gemini+文件 RAG；C Gemini+RAG+MCP。使用相同模型、相同問題/fixture、固定 prompt 基本規則；A/B 不洩漏設備資料，C 工具可取證。比較事實正確率、來源正確率、無依據主張、延遲及工具次數；正確承認資料不足不當作捏造。只報實際完成數據與限制。用合成資料不能證明實際工廠根因準確率、ROI 或停機改善。

### 19.3 CX33 實際資源驗收

- 先記錄宿主機 idle、各容器 RSS/working set、CPU、disk、網路；測試資料與版本固定。
- 6台設備正常運行、1~5使用者同時問答、1個文件 ingestion job、短音訊轉寫；測量至少一段可重現的尖峰，完成後檢查 logs、OOM/restarts、DB latency、警報延遲。
- 目標一般 RAM <75%（以 available/working set 評估，不僅 free）、CPU <60%（記錄計算窗口與 shared CPU steal）、磁碟 free ≥20%、警報畫面延遲 5 秒內（記錄 P50/P95 或逐次樣本）、0 OOM/非預期重啟；短 CPU 峰值不必一律判定失敗，但持續飽和需修正。
- 規劃 24h 持續運轉觀察與 5人併發；實際沒有執行時間/主機/帳號或網路時明確標記未驗證，不能虛構。若超出限制，優先降低解析併發、歷史寫入量、保留期限以內的重複採樣、調整 heap/DB pool；保留核心要求，實測後再決定是否擴容。不得用 swap 長期掩蓋 OOM 風險。
- API 成本記錄實際請求/ token 或音訊用量，Gemini 外部費用另計；避免無上限重試、索引重建與 public abuse。未提供帳號計費資料，不估造月費。

## 20. 面試展示 Runbook（約3~5分鐘示範流程，非實測時間）

1. 開啟平台首頁，說明是合成工廠，兩線六設備全部可即時看狀態。
2. Admin 觸發 S02，觀察 CV-001 圖示紅色及3組警報、RB-001 因上游缺料待機；點設備查看全部警報及溫度/電流/速度趨勢。
3. 點選 AI 診斷，帶入 CV-001 多警報；展示已查詢 MCP 工具、RAG 引用、歷史 MR 案例及「尚待工程師確認」。追問為何第一順位是機構阻塞、是否存在不同原因。
4. 切至獨立聊天，直接問產線B現況或另一型號 CV-E007 的含義，證明不是只能從設備圖點進來。
5. 使用手機或桌面語音輸入合成維修結果，轉寫後修正設備碼/文字，按送出，顯示草稿與待確認欄位；展示未確認前沒有正式紀錄。
6. 確認草稿、關聯警報，展示建立紀錄及回饋；管理者模擬設備恢復，工程師依實際事件狀態結案。再次查詢相似歷史紀錄，顯示新紀錄可以取得。
7. 查看 PDF、Word、Excel、TXT 引用定位、實際評估結果與 Docker 架構，說明不用本地 GPU、MCP 權限與資料一致性設計。若部分尚未通過，照實展示 limitation，不預先造假截圖或結果。

RESET 只清除模擬 active 狀態、重新初始化數值及演示 run；既有警報按規則解除並留歷史。若需重置整個 demo DB，另設明確的離線開發測試命令與確認，不提供對正式環境的任意刪庫按鈕。

## 21. 最終交付物與 Definition of Done

- 完整 Git repo 程式、lockfiles、Flyway migrations、FUXA project/flows/tag mapping、實際四格式合成文件、生成/驗證/匯入腳本、評估題庫。
- Dockerfile、compose dev/prod、Nginx TLS/SSE/HMI 設定範本、`.env.example`、CI workflow、部署與備份/還原文件。
- README：背景、功能、架構圖、執行指令、合成資料聲明、AI 限制、權限、配置與成本/資源實測（如有）、展示操作與第三方授權。
- `docs/API.md`、`docs/DEPENDENCIES.md`（實際精確版本/來源）、`docs/IMPLEMENTATION_STATUS.md`、`docs/DEMO_RUNBOOK.md`、`docs/DEPLOYMENT.md`；必要時維持本 handoff 更新且不改已定需求。
- 必要測試結果：可重現命令、實際 pass/fail、錯誤與修正；30題評估表、A/B/C 對照結果（若未執行則標示）、資源測試紀錄；不虛構通過狀態。
- 本機 Docker 完整流程通過；正式部署需經授權，CX33 HTTPS URL 真實可用、資料持久化、無公開管理面、語音與核心閉環正式測試。若授權或環境缺失，交付準備好的可部署版本並逐項列明未完成條件，不把「程式完成」等同「正式驗收完成」。

## 22. 目前待提供資訊、風險與決策優先順序

### 22.1 已定案資訊與執行前置條件

| 資訊 | 使用時點 |
|---|---|
| 唯一本機專案根目錄 | 已定案，開始前驗證 |
| GitHub repo / push授權 | 已確認私人 repo 與 main；程式分支推送與部署遵循啟動授權 |
| Gemini API key / 帳號可用模型與 quota | 實際 chat/embedding/audio smoke test；只透過 secret 注入 |
| CX33 OS、SSH 帳號與部署授權、既有工作負載 | IP 已知，其他正式部署前盤點 |
| TLS | 預設 IP 憑證；無需網域，簽發與自動續期需驗證 |
| 可用手機實機或遠端測試權限 | Android/iOS 實際錄音驗收 |

不需要再詢問是否使用 CX23、Vercel、Supabase、獨立 Node-RED、其他 LLM/Embedding、是否保留語音與聊天：已定案。本文記錄的版本是規劃基準；實際程式、測試、使用者本機驗收及 VPS 部署狀態以 `docs/IMPLEMENTATION_STATUS.md`、`docs/DEPLOYMENT.md` 為準。

### 22.2 主要技術風險及優先驗證

| 風險 | 處理 / 驗證 |
|---|---|
| FUXA HMI 安全嵌入、設備跳轉 | Phase 0 查原生功能、base path/WebSocket/auth；原生受控獨立頁面/React fallback，保留 FUXA runtime |
| 內建 Node-RED 啟用、flow 持久化及控制 API | 用固定官方 image 實測匯入、重啟及內部事件同步；不另建 Node-RED |
| MCP 同 JVM client/server 設定 | 用真實 MCP handshake/tools/list/call，確保不死鎖、寫入權限安全 |
| Gemini Flash-Lite 音訊及 Spring AI SDK 相容 | 真實帳號 smoke test；音訊 MIME、embedding 768/task types、tool call；不因猜測改模型 |
| 多警報競態/重送/斷線 | eventId/occurrenceId/runId/sequence、交易、full snapshot、stale 顯示 |
| 文件格式與模型語義偏差 | 來源定位、模型 metadata、獨立評估；threshold 實測校準 |
| 合成資料真實性 | 僅證明架構與流程，明示非實廠資料/專業維修指引 |
| CX33 CPU/RAM | 容器資源限額、單 ingestion、短音訊、雲端模型、CI build、實際 benchmark；同主機其他服務另計 |
| CX33 既有主機 | 預檢實際資源；禁止購買或替換主機 |
| 單 VPS 故障 | MVP 接受單點，備份還原及回滾；不為此增加 HA cluster |

## 23. 官方參考資料（查詢日期 2026-12-02）

- Volkswagen / Adastra 案例：https://adastracorp.com/insights/adastra-and-vw-group-co-presented-ai-driven-maintenance/
- FUXA repo（MIT）：https://github.com/frangoteam/FUXA
- FUXA v1.3.6 release：https://github.com/frangoteam/FUXA/releases/tag/v1.3.6
- FUXA Docker tags：https://hub.docker.com/r/frangoteam/fuxa/tags
- FUXA official docs：https://frangoteam.github.io/FUXA/
- FUXA Node-RED 整合：https://github.com/frangoteam/FUXA/wiki/HowTo-Node-Red
- Node-RED repo（Apache-2.0）：https://github.com/node-red/node-red
- Spring Boot 4.2.0 GA：https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/
- Spring AI 2.1.0 GA 與 Boot 4.2 對應：https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/
- Spring AI Google GenAI Chat：https://docs.spring.io/spring-ai/reference/api/chat/google-genai-chat.html
- Spring AI Google GenAI Embedding：https://docs.spring.io/spring-ai/reference/api/embeddings/google-genai-embeddings-text.html
- Spring AI MCP：https://docs.spring.io/spring-ai/reference/api/mcp/mcp-overview.html
- Gemini models：https://ai.google.dev/gemini-api/docs/models
- Gemini embeddings：https://ai.google.dev/gemini-api/docs/embeddings
- Gemini Audio API：https://ai.google.dev/gemini-api/docs/audio
- Hetzner Cloud：https://www.hetzner.com/cloud/
- pgvector：https://github.com/pgvector/pgvector
- Docker resource constraints：https://docs.docker.com/engine/containers/resource_constraints/
- MediaRecorder browser API：https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder

補充 IP TLS 官方參考：https://letsencrypt.org/2026/03/11/shorter-certs-certbot

以上資料確認官方發行版本、服務能力與架構方向，不代表本專案已經實測整合。次要版本、實際 SDK 設定、帳號能力及運行數據必須於 Phase 0 或正式驗收取得。

## 24. 最終一頁交接摘要

SmartLine-Ops = FUXA 原生工業 HMI + 內建 Node-RED 六設備模擬 + Spring Boot REST/SSE + Gemini RAG/MCP 獨立聊天 + Gemini Audio API 語音轉文字 + 人工確認維修回饋 + PostgreSQL/pgvector，全部部署 Hetzner CX33 四容器。本機 Docker 先驗證，GitHub CI 建 image，正式 VPS 拉 image；模型推論全雲端。設備可同時有多重警報，AI 根據文件、即時數值和歷史案例提出排查順位而非確定根因。工程師確認後透過表單或自然語言建立維修紀錄；新紀錄成為下一輪可查詢的歷史證據。四格式文件、30份文件、100警報、80維修、30回饋、12情境、30題評估皆使用一致的合成資料規格。禁止真實設備控制、過度設計、未授權部署及假造測試。優先完成一台設備雙警報→HMI→DB→AI→確認紀錄的最小閉環，再擴充完整 MVP。


2026-12-03 使用者權限變更：ENGINEER 與 ADMIN 均可使用模擬控制（情境、推送啟停、觸發／解除警報、恢復、重置），助手解除警報沿用預覽與確認保護；VIEWER 不可控制，帳號與文件管理仍僅 ADMIN。此要求取代前文管理者專用模擬控制規則。
