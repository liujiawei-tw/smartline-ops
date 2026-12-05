# SmartLine-Ops｜V5.0 強制實作契約（Codex Luna）

## 2026-12-05 最新 MCP／RAG 查詢調度決策（優先適用）
依使用者明確指示，查詢語意、RAG/MCP 分流、查詢工具與參數選擇、補查均由 LLM 自主決定；Java 只提供工具定義、會話及經認證上下文，執行 LLM 明確請求的工具，驗證參數、讀寫權限及安全條件，回傳工具證據。保留既有 quickRead() 精確唯讀快速路徑（使用者最後指示）；除此之外不允許設備/事件預取、固定 RAG 檢索、Java 意圖分類或依問題文字選工具。保留既有 UX、寫入安全、人工確認及真正私有 MCP Streamable HTTP。完整規格：[LLM_DRIVEN_MCP_REDESIGN.md](LLM_DRIVEN_MCP_REDESIGN.md)。狀態：已提交 LLM 主導查詢改版；真實模型執行未驗證。唯一分支 feature/frontend-ux-refinement；main 不動、不部署，僅必要靜態與編譯檢查。


## 現場 UX 最新規格（2026-12-05）
本分支依 docs/ui-ux/FIELD_UX_REDESIGN_PLAN.md 執行；新維修不再使用獨立故障原因／已核實原因或原因衍生與確認；舊相容欄位保留，歷史不回寫。AI 整理直接更新同一正文並可復原。完成維修及設備交付就地引導，文字、語音可獨立使用。使用者最新要求只做必要靜態檢查與編譯，不做截圖、錄影、操作計時、逐案例結果表、瀏覽器 E2E 或第五階段驗收；不部署、不改 main。此段優先於舊原因、AI 候選與本輪驗收規定。


## 2026-12-05 現行增量契約 — Fluid Workspace

本段優先於下方較早的 UI/UX、分支及維修報告設計規則。使用者已明確確認情境式導覽、持續累積最後核對、允許重建前端及必要 API 調整；以核准示意圖為最低視覺目標，不以過時 V1 HTML 原型或舊規格比對。本輪既有功能分支 `feature/maintenance-workflow-refinement` 已獲使用者明確授權整合 main；後續開發以整合後 main 為基準，遵守功能分支與授權規範，不部署 VPS。保留既有技術棧、資料、角色權限、MCP、監控、警報關聯、復機及結案安全規則。角色首頁與視覺依 [UI_UX_SPEC.md](ui-ux/UI_UX_SPEC.md)，API 依 [API.md](API.md)。

正文只維護同一份可核對內容；AI 為選用工具、只整理當前正文；故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。正式紀錄經草稿確認建立，不使用已移除的直接 POST API。清理確認無呼叫依賴的前後端程式，不刪除既有 migration、歷史資料或仍被 MCP／聊天／驗收使用的入口。以真實任務及實際 React／API 驗收為完成門檻，CI 不能替代視覺驗收。2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

原始契約日期：2026-12-02。下方為原始規劃，與上方增量契約衝突時以 2026-12-05 更新為準。此文件將 PROJECT_HANDOFF.md 的選項收斂為執行規則；若兩者衝突，本文件優先。AGENTS.md 定義操作安全邊界。使用者後續明確指令優先於本規格。

2026-12-02 使用者後續變更：平台帳密改由資料庫管理，移除 ENV 平台登入密碼及其同步功能。首位管理員由受控主機 CLI 在空資料庫建立；既有管理員從使用者管理新增帳號、調整角色／啟用狀態與重設密碼。session／CSRF／BCrypt 保留；密碼與權限異動須撤銷舊登入並留無密碼內容的稽核。後續登入與管理 API 以 `docs/API.md` 的新契約執行。

## 1. 權責及執行方式

- GPT 是架構及產品決策者；Codex Luna 是實作者、整合者、測試者、部署執行者。禁止再次提出技術方案供選擇、重新寫 PRD、要求使用者選擇一般工程細節。照規格開始修改程式，不只輸出計畫。
- 使用者指定：SmartLine-Ops、唯一 Windows 工作根目錄 `C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`、私人 GitHub `liujiawei-tw/smartline-ops`、正式 CX33 `159.69.186.207`。正式服務根目錄 /opt/smartline-ops，Compose project name smartline-ops，Java base package com.smartlineops，config prefix smartlineops，容器服務 web/backend/db/industrial。
- 無法取得 SSH、Gemini key、私有 GHCR 權限、必要使用者授權，或會修改其他專案/造成不可逆資料損失，才向使用者提出具體一次性需求。可獨立完成的工作先完成，不因局部阻塞停掉全部。架構相容性超出預定 fallback 時交回 GPT 作決策，不能直接讓使用者在技術方案中選擇。
- 程式碼所有非顯而易見的業務規則、狀態轉移、演算法、安全及整合處均使用台灣繁體中文註解；JavaDoc 及必要前端/Node-RED flow 註解同樣繁中。避免逐行重複語法、英文制式註解、生成碼及第三方程式碼的無意義翻譯。
- 不變更其他 repository、主機服務、金鑰或既有資料。禁止 git worktree、reset --hard、clean、強推、直接推程式到 main。功能分支由文件 commit 的最新 main 建立，分支名稱 feature/smartline-ops-mvp。若遠端已存在則查明內容並安全續作；禁止覆蓋別人的未提交變更。
- 本次文件發布不代表實作、付費、主機變更已授權。實作啟動指令若明示允許 push 功能分支與部署既有 CX33，則可在指定專案內執行，不必每階段再問；不得購買其他資源、合併 main 或公開 private repo。必要 secrets 僅從本機安全環境或使用者授權的 secret store 取得。
- 可使用子 Agent；同一工作根目錄，無 worktree，各自獨占檔案，禁止子 Agent 修改決策文件/共享 schema。Lead 先按本契約建立 DTO、schema、事件契約；子 Agent 回報 diff 與測試，只有 Lead 整合、commit、push、部署。

## 2. 固定技術選型與相容性處置

Java 21 LTS、Spring Boot 4.2.0、Spring AI BOM 2.1.0、Maven Wrapper、Lombok；React 19 + TypeScript + Vite + React Router + ECharts + CSS/SVG（不額外引進 UI framework），Node.js 24 LTS、npm lockfile；PostgreSQL 17 + pgvector 0.8；FUXA 1.3.6 官方 image + 內建 Node-RED；PDFBox 3、POI 5；Docker Compose、Nginx stable、Ubuntu 既有 LTS。所有依賴採上述版本線中官方可取得的安全 stable patch；固定完整 tag/digest/lockfile，禁止 latest、SNAPSHOT、預覽及未確認存在的版本。此為機械式解析及相容驗證，不是重新選型。記錄確切依賴、網址、artifact/tag/digest、驗證日期。已查證 Boot、AI 與 FUXA 發行版本：
- https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/
- https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/
- https://github.com/frangoteam/FUXA/releases/tag/v1.3.6
- https://ai.google.dev/gemini-api/docs/models
- https://ai.google.dev/gemini-api/docs/audio
- https://ai.google.dev/gemini-api/docs/embeddings

Gemini Developer API：Chat `gemini-3.8-flash`、即時聽寫 `gemini-3.5-transcribe-live`，embedding `gemini-embedding-001`（768 維）；模型/參數集中 application.yaml，可外部覆蓋非機密設定；不改為其他供應商、不自建模型。即時聽寫透過官方 Gemini Live API 雙向 WebSocket，後端持有 API key，輸入 PCM 16kHz mono，語言提示及系統指令指定台灣繁體中文（zh-TW）。Chat 使用 Spring AI Google GenAI starter，embedding 若該 starter 無法正確傳遞 outputDimensionality/task type，使用官方相容 Google GenAI SDK adapter 保持同 API/model，不改維度、不混索引。Chat 使用 JSON schema structured output 產生答案、診斷、澄清或操作意圖；後端驗證欄位、原句依據、設備／案件、權限及領域狀態，最多一次結構化修正，不增加獨立 LLM validator；來源由後端資料重建。

MCP 固定為 Spring AI WebMVC Streamable HTTP，同一 JVM client/server loopback；不將普通方法直接調用稱 MCP。先依官方 starter 試驗；若 auto-config 衝突，採明確建立 SDK client/server beans，使用獨立 executor/HTTP threads，至少 8 server threads，AI 外部請求與 tool 執行不共用 bounded pool；同 JVM 無法以真實 tools/list/call 完成時，停止該整合、保留其他工作、記錄重現交 GPT，不自行增加第五容器。MCP 不對公網；使用 internal secret + server-issued 短效 user scope，寫入能力另加確認 token。業務 service 共用，不把 LLM 提供的角色/權限當真。

## 3. 資料規則及固定資料生成基準

所有 seed 資料須與主規格 §5、§6、§8、§9 一致。使用者要求自然、正確的資料呈現，故 UI、檔名、手冊標頭、維修紀錄及 AI 一般回答不得逐筆加「虛假」「假資料」「synthetic」字樣；以一個平台層級「模擬產線」提示與 README 清楚說明為作品集模擬環境、不連實體機台、不代表實廠成效。DB synthetic/source 欄位、內部 manifest 與生成器保留，以免混淆資料來源。不得假冒真實廠商手冊、虛構真實認證、真實工程師或實際工廠數據；安全提示仍保留。資料正確指內部規格、關聯、時間、單位、內容均可驗證，不是宣稱真實量測。

- 固定 2 產線、6 設備、6 型號、30 型號故障碼（同字串跨型號可有不同含義），主規格表為唯一 code/name/severity 清單。
- 固定 70 incidents、100 歷史警報、80 維修紀錄、30 回饋、30 文件（PDF10/DOCX8/XLSX6/TXT6）、12 情境、30 評估題。歷史 60 incidents 單次維修、10 incidents 各兩次維修；其中 30 incidents 各兩筆警報，其餘單筆；允許先失敗後成功。每筆事件/紀錄/回饋 FK 必須匹配。seed 固定 20261202，時間 anchor 2026-12-02T00:00:00Z，歷史分散於此前 90 天，全部使用 UTC。歷史事件不得污染即時 active 狀態。
- 虛構型號模擬正常範圍（非設備真實安全門檻）：CV motorTempC 42–58°C / motorCurrentA 3–6 A / speedMps 0.65–0.85 m/s；RB servoLoadPct 30–60% / cycleTimeS 4–6 s / positionDeviationMm 0.1–0.5 mm；VS cameraConnected true / inspectionCount 非負單調整數 / imageQualityPct 90–99%。A/B 型號基準共用此範圍，故障代碼語義依型號表。警報由固定情境/管理者觸發而非隨機噪音觸發。停機輸送速度為0、RB週期停止以 null 表示、AOI停機不增加計數；OFFLINE 保留上次量測及 timestamp。
- S02 CV-001 指標 82–90°C、停止後電流回落至0–2A、速度0；警報前觸發過載峰值可用歷史事件 evidence（12–14A），禁止將停止後電流冒充實際過載峰值。RB-001 因缺料 IDLE（不自動產生未定義警報）；恢復上游時僅在其自身無停機故障時恢復。S05 B型號高溫解釋為驅動器，若需要證據，在 CV-B200 加 driveTempC 指標並定義正常45–60°C、情境75–85°C。S12 固定 CV-002 heartbeat 中斷；其他設備正常上報。
- 12 情境採手動持續至管理者 CLEAR/RESTORE/RESET；正常數值確定性小幅波動；可疊加同設備警報但同碼只一筆 active。START/PAUSE 控制資料推送；PAUSE 使 freshness 依既定規則變 stale。RESET 不刪 DB 任何已確認紀錄。
- 工業原因/SOP 文字以常見高階診斷方向撰寫，不提供真實品牌專用電氣參數或危險操作；禁止用 LLM 自由生成關聯 ID、數值、時序及 gold 答案。原始文件採 generator 產出可解析格式，繁中 PDF 使用合法可嵌入 CJK 字型；測 PDF 文字抽取而非只檢查開檔。固定內容的資料檔與 generator 一起提交。
- 評估題先凍結，hidden scenario truth、gold dataset 不進 runtime RAG/index，不由模型取得。

## 4. 資料庫、事件與 API 細節（固定）

- Flyway migration V1 schema/V2 indexes-constraints（可因依賴拆成相鄰 migration，不改語義）；JPA ddl-auto validate；UUID 主鍵，業務代碼 VARCHAR(64)，描述 TEXT，時間 timestamptz。enum 存 STRING + check，JSONB 只存 metrics/evidence/payload/locator 等彈性資料，不拿來取代 FK。必要 optimistic version 欄位：maintenance_incidents、maintenance_drafts；app_users 密碼 BCrypt。DB 僅 migration 建 schema，不啟用 Spring AI 自動建 vector store。
- 文件 status：PENDING/PARSING/EMBEDDING/READY/FAILED/INACTIVE，logical_document_id + version 唯一，partial unique current=true；舊版本保留供引用。向量 exact cosine、先型號過濾、Top5、threshold0.30、max context12；不建 ANN index。上傳限20MiB，檔案依 UUID 儲存，原始檔不入 image。
- snapshot 合約採單一 POST /api/internal/industrial/snapshots，不另建 alarm-events endpoint（主規格允許合併）；每次送所有有新鮮資料設備或即時有變化的設備，遺漏不代表清除/離線，個別 freshness 判斷。runId/eventId/occurrenceId 均 UUID；sequence 為全 run 單調 long >=1；observedAt ISO UTC；alarm 的 raisedAt <= observedAt。控制輸入時立即送 snapshot；平常3秒一批；每30秒保存 telemetry。DB 加 industrial_run_state singleton 記錄 current run_id、last_sequence、updated_at；以 DB transaction lock 序列化 snapshot，已處理 eventId 回原成功 ACK，過期/已退休 run 不覆蓋。run 由 Node-RED 啟動時經專用內部 POST /api/internal/industrial/runs 註冊；新 run 註冊為 current，舊 run 永久拒絕至必要保留期限；運行中禁止重新註冊同 run 為 current。重啟時先恢復 active occurrence 持久化狀態，再送完整 snapshot；如果遺失，重連時用已知 active 集合對帳、標資料缺口，不創造虛假精確發生時間。
- activeAlarms 陣列為該設備觀察時的完整集合。先檢查 model/code，raise/clear 與狀態同交易；同碼持續存在保持 occurrenceId，解除後重新 raise 新 ID。資料過期顯示 OFFLINE，保留已知 alarms；不因缺少 heartbeat 自動 clear。clear 時間採真正接收的觀測時間，資料缺口使用 evidence 標註。警報級別由 DB active 集合推導；FAULT 對應停止，但通訊不可靠時 OFFLINE 優先。已確認維修記錄與警報清除互不隱式觸發。
- 所有 REST 以主規格 §14 為準；統一 error {code,message,requestId,fieldErrors?}。list 回 {items,page,size,totalElements,totalPages}；成功建立 201、讀取及確認重送 200、取消/登出 204。ID path 使用 UUID；equipment path 使用 code。建立/更新 DTO 明確禁止未知 enum、過長字串、未授權字段；查詢 owner/role server-side。Idempotency-Key 由 client 產 UUID、相同 key 不同 payload 回409。草稿 version conflict 回409；草稿 confirm 一次性 token 不交給 LLM；同次 retry 回既有 record。
- POST /api/chat/sessions/{id}/messages 輸入 {text,equipmentCode?,alarmOccurrenceIds?}；text 1–4000字，選定 alarms 僅限指定設備的 active 或合法歷史 occurrence。沒有選擇則全 active；SSE 僅監控，AI 回答 P0 採同步 JSON（90秒 timeout），不做 token streaming。回 {messageId,sessionId,result,sources,toolTrace,draft?}；result type ANSWER/DIAGNOSIS/NEEDS_INFO/DRAFT。來源 ID 使用後端 canonical ID（doc:<chunk UUID>、record:<record UUID>、equipment:<code>、alarm:<occurrence UUID>、telemetry:<sample UUID>）；後端僅重建本輪合法 sources。模型返回來源 ID 不存在則移除並明確標示證據不足，不生成不存在的來源。
- MCP 讀取工具精確沿用 §11.2；讀寫 tool schema 固定，所有維修操作由 shared service transaction 完成。歷史排序：同 model +100、每交集 fault code +10、confirmed +5、同設備 +3，時間 desc 再 UUID asc；優先同 model，無同型號則跨型號結果需明確區分且不直接套用。
- 維修事件 OPEN→DIAGNOSING→IN_REPAIR→RESOLVED→CLOSED；RESOLVED 可重開 IN_REPAIR，CLOSED 不改；incident 可關聯同設備多碼；不可把其他設備警報合併。表單直接確認、聊天先 draft（30分鐘）；確認需要 ENGINEER/ADMIN、草稿 owner、版本與有效欄位；原因未確認可空，不能把 AI 推測當已確認；已知關聯警報存在衝突則警告。停機時間若有起訖由差值驗證；不可負值。回饋寫入可關聯 message/record/incident，不將文字自動當根因。
- 登入採 Spring Security session cookie + CSRF token endpoint GET /api/auth/csrf（前端先取 token、所有非安全 method 加 X-CSRF-TOKEN，登入後更新），不實作 JWT 或 OAuth。VIEWER 可監控/查詢/聊天，ENGINEER 可維修、回饋與模擬產線控制，ADMIN 可管理帳號與文件並包含前述能力。預設單 JVM session，重啟需登入，允許此 MVP 限制。所有端點 deny-by-default；內部 industrial/MCP 用 service secret，不經 Nginx 公開。API key 不存在時監控與其他非 AI 功能仍正常，AI/語音/索引回503；不因缺 key 啟動整體失敗。

## 5. FUXA、UI 與音訊執行順序

FUXA 原生專案、Tag、嵌入式 Node-RED 是必做，不以 React 假裝 FUXA。優先 Nginx 同源受控 viewer HMI；若原生路徑安全不能成立，固定保底：React SVG 即時拓樸作公開監控，FUXA native viewer/editor 經 SSH tunnel 供授權工程人員展示，不能公開 editor/Node-RED。保留原生 project export、flow JSON、tag mapping、重啟可還原驗證；不建第二個 Node-RED。所有 public UI 的設備點擊從 React API/後端取 active alarms。禁止前端任意自訂工業控制 URL。桌面側欄、手機底部導覽；RWD 規格 §15；不增加另外的 dashboard 或設計系統。首頁直接展示兩條線及設備、警報清單與診斷入口。

即時聽寫由瀏覽器取得麥克風，重採樣為 16kHz mono PCM，經同源 WebSocket 傳後端，再由 Gemini Live API 即時串流轉寫；最長60秒。Interim 文字即時預覽，final 句子即時加入可編輯欄位，使用者確認送出，不自動寫入。拒絕錄音仍可文字。無實機如實記錄。

## 6. 發布與部署契約（固定 IP、無網域也可）

- 本機先 Docker Compose：web 127.0.0.1:5173（可因占用改 host port）、DB 127.0.0.1:5432/root/root 僅開發且不得對外；backend 8080、FUXA 1881 內部。開發 HMI 若需 editor 用 localhost 專用 profile，不在 prod 開 port。
- 既有 VPS 先以現有授權 SSH profile 確認指紋與主機、sudo、CPU/RAM/disk、OS、現有容器、80/443占用；不得猜 SSH 密碼、關閉 host key checking、停止其他服務。若既有 reverse proxy 佔埠，僅在明確授權且能安全隔離時整合既有服務；不可直接搶 port。主機資料 /opt/smartline-ops/data/{postgres,knowledge,fuxa}，config、backups、acme；volume 綁定及權限正確，禁止 down -v/prune。
- private GHCR：CI 只建置測試及 image，發布 tag=git full SHA、部署以 digest；push 功能分支需啟動授權；workflow packages:write 僅發布 job，token 最小權限；VPS 使用授權 read:packages 或既有授權 registry 憑證，禁止明文提交。若無 GHCR 權限，固定 fallback 為本機 build 完後 docker save + SSH/scp 安全傳送 + docker load，核對 SHA/tag，VPS 不直接 build，記錄採用 fallback。
- TLS 預設公開 IP 159.69.186.207 的 Let's Encrypt 短效憑證（免先購買網域），Certbot >=5.4 webroot + shortlived profile；先 HTTP challenge Nginx bootstrap，不對外開登入；staging 驗證後正式簽發。官方說明：https://letsencrypt.org/2026/03/11/shorter-certs-certbot 。執行例（須先確定主機及 webroot 權限、80 ingress 可驗證）：
  `certbot certonly --staging --preferred-profile shortlived --webroot --webroot-path /opt/smartline-ops/acme --ip-address 159.69.186.207`
  staging 通過後用獨立正式憑證名稱或移除 staging flag 簽發受信任憑證；Nginx readonly mount /etc/letsencrypt（含 live/archive symlink），讀取對應 fullchain.pem/privkey.pem；HTTP challenge 保持可達、其他請求轉 HTTPS，目標 https://159.69.186.207/。憑證約6天，開啟 certbot renew timer、自動 deploy hook 驗 nginx -t 再 reload，檢查實際 renewal/dry-run、到期監測；不可用自簽憑證冒充正式語音 HTTPS。若驗證失敗，保留本機及其他工作，記錄 blocker；不擅自購網域。
- 服務 RAM cap web128/backend1536/db1024/industrial1280 MiB；JVM Xms256m Xmx768m；DB Hikari10、shared_buffers256MB、work_mem4MB、max_connections40；歷史7天；容器 log 10MiB×3；VPS 保持20% free；不安裝其他監控堆疊。
- 首次部署前驗證 config、備份已有資料，migration、seed、健康檢查、核心流程、角色限制、實際 TLS/Audio；每日備份/7份留存、一次隔離還原。回滾 image tag/digest；DB migration 若不相容採備份恢復方案，不擅自降 DB schema。正式使用者資料不做 destructive reset。
- 金鑰、SSH 資訊與帳號密碼只用 secret，不填入任何 MD、log、Git。正式端首次登入密碼隨機安全產生並由授權安全渠道交付；拒絕匿名公開所有功能。

## 7. 固定實作批次、子 Agent 分工及 Gate

Lead 先完成 repo 安全檢查、共用 schema/DTO、配置、基礎 Compose。Phase0 先做一台設備雙警報的真實最小切片：FUXA→Node-RED→DB→REST/SSE→Gemini/MCP，且驗證語音與各文件格式的最小範例。無 key 時不偽造真實 API，建立可重現 smoke 指令、先做不依賴 key 的工作。然後：
1. Batch A：Data Agent 生成並驗證 specification/seed/documents/evaluation；Industrial Agent 建 FUXA/flow 及 industrial/monitoring packages；Lead 負責 migrations 與共用 repository/DTO。Frontend Agent 可依 frozen DTO 建基礎頁面，mock 僅測試。
2. Batch B：AI Agent 負責 rag/mcp/chat/speech/prompts；Maintenance Agent 負責 incident/record/draft/feedback 專屬 package；Lead 固定 shared service 接口後才開始平行。不得雙方同改 pom、migrations、DTO。
3. Batch C：Frontend Agent 完成真實 API 串接及 RWD、移除 runtime mock；Lead 完成 E2E 測試及文件；Deploy Agent 建 CI、Docker、Nginx、backup/restore，除 Lead 授權不得改 runtime 或推送。
4. Batch D：Lead 逐項執行必要驗收、修復、重測，產生實測證據；依啟動授權 push feature branch 並建立 PR（不合併）；部署已授權 VPS 時用同一驗收通過 commit 的 image；完成後一次交付。每批更新 IMPLEMENTATION_STATUS，不等使用者逐階段同意。無子 Agent 功能時由 Lead 按相同批次依序實作。

禁止「所有模組骨架完成」當成功。必要測試只覆蓋主規格 E01–E20、30 題評估、三組比較與正式資源驗收，不做任意 coverage target、重複 mock、額外負載平台。合併相同流程的測試以最少執行成本覆蓋所有 gate；三組對照 A/B/C 可先各跑30題，若實際 quota 不足列出未執行，不虛構。資源測試 5 並發/單 ingestion/錄音、至少15分鐘可重現採樣；24h 觀察與實機驗收如環境可實際持續執行才報 pass，否則明列 pending，不阻塞其他部署交付。核心安全、資料一致性、真實 MCP、TLS、AI 與來源不可省略。最終報告必須區分 PASS/FAIL/BLOCKED/NOT_RUN。

## 8. 最終交付要求

README、AGENTS、PROJECT_HANDOFF、EXECUTION_CONTRACT 為規格與入口；實作期間更新 IMPLEMENTATION_STATUS、DEPENDENCIES、API、DEMO_RUNBOOK、DEPLOYMENT，附具體命令、實際版本、commit SHA、測試分子分母、已知限制。最終提供分支/PR、已部署 URL（僅真實驗證後）、image digest、實際資源、測試結果與唯一需要使用者處理的事項。不宣稱未執行或無法執行的結果。不得因實作困難偷偷降低規格；規格外必要變更記錄重現步驟、影響、最小替代並交回 GPT 決策。

### 自然語言解除模擬警報（2026-12-03）

管理員可說「請解除 CV-001 的 CV-E003 警報」或「請解除 CV-001 的全部警報」。助手回覆設備／代碼預覽，五分鐘內回覆「確認解除警報」後，由後端呼叫既有工業控制 CLEAR_ALARM。未明確指定、疑問／否定、多設備歧義均不執行。維修紀錄保存或結案不會自動解除警報。保留管理員權限，助手不開放恢復／重置命令。預覽及命令寫入原對話，工業快照才是實際解除的依據；工業端驗證 occurrenceId，拒絕舊預覽清除復發警報。此流程為原 AI 不操作設備規則的明確模擬環境例外。


2026-12-03 使用者權限變更：ENGINEER 與 ADMIN 均可使用模擬控制（情境、推送啟停、觸發／解除警報、恢復、重置），助手解除警報沿用預覽與確認保護；VIEWER 不可控制，帳號與文件管理仍僅 ADMIN。此要求取代前文管理者專用模擬控制規則。

2026-12-03 自然語言維修與警報操作調整：依使用者明確同意，聊天模型改用 `gemini-3.8-flash`；使用者後續指定語音調為即時聽寫 `gemini-3.5-transcribe-live`，輸出台灣繁體中文。新增 JSON schema structured output；模型只輸出候選意圖／資料，不持有寫入工具或操作憑證。後端驗證當輪原句、設備與案件上下文、權限及領域狀態後，透過私有 MCP 寫入工具執行新增報修、保存草稿、更新報修狀態、預覽警報解除與確認警報解除；各工具使用綁定帳號、工具及參數的一次性短效授權。草稿按本人及 incident 綁定並跨聊天延續，未關聯案件時依原聊天 session 隔離；正式維修紀錄仍使用既有人工確認 token／冪等流程。警報解除必須先預覽並在有效期限內確認，重新驗證 occurrence，維修結案不會自動清警報。

## 最新表單與來源契約

全站表單由 `frontend/src/ui/tokens.css` 與 `frontend/src/ui/controls.css` 定義共同視覺，`styles.css` 使用 app cascade layer 管理頁面版型；頁面不得另造控制項配色、字級、圓角或焦點樣式。輸入框、textarea、select、搜尋、檔案上傳及勾選元件沿 Fluid Workspace 配色，控制項圓角 10px、手機文字 16px，支援 disabled、readonly、focus、invalid、hover；實際畫面保真度仍需核對。
