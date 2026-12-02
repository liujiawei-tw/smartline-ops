# SmartLine-Ops｜實作狀態與驗收紀錄

更新日期：2026-12-02。功能分支 `feature/smartline-ops-mvp`。本機 Docker/API 核心流程已驗收，等待使用者親自操作；正式主機尚未連線。使用者確認無問題後，才可開始正式部署。

| Phase | 狀態 | 已知驗收狀態 |
|---|---|---|
| 0 | PASS | 固定依賴、全 Compose、FUXA/Node-RED、Gemini、MCP/RAG 與跨容器命令皆有本機通過紀錄。 |
| 1 | PASS | 固定合成資料生成及驗證通過；資料庫已套用 Flyway 並匯入 seed。 |
| 2 | IN_PROGRESS | S02、單碼解除/保留其他告警、OFFLINE/stale、重連快照與 RESTORE 後端 API 通過；完整 E01–E20 尚未全部完成。 |
| 3 | IN_PROGRESS | 文件解析、索引、Gemini RAG 與 MCP 聊天已通過代表性真實呼叫；30 題完整評估未執行。 |
| 4 | IN_PROGRESS | Gemini 語音轉寫已通過；維修草稿/確認/回饋全閉環尚未完成驗收。 |
| 5 | IN_PROGRESS | 前端 production build、登入狀態、管理/檢視者權限 API 通過；本機 FUXA loopback HMI 可供展示。Nginx 同源 authenticated read-only HMI route/React link 尚未完成且 `/hmi/` 仍封鎖；登入後核心瀏覽器流程、完整 RWD 與全部安全案例未完成。 |
| 6 | GATED_ON_USER | 本機 DB 備份還原筆數比對通過；使用者本機操作確認前，正式 VPS、TLS、GHCR 及正式環境測試均 NOT_RUN。 |

## 已確認環境與安全狀態

- 工作根目錄與 GitHub remote 已確認；目前工作分支為 `feature/smartline-ops-mvp`。`.env` 由 Git 忽略，且不會輸出其內容。
- 預設 Docker Compose 僅將 web 綁定本機 `127.0.0.1:18080`；PostgreSQL、backend、industrial 均不發布 host port。若使用 `industrial/compose.hmi-local.yaml`，FUXA 另綁 `127.0.0.1:1881` 作本機展示，詳見 `DEMO_RUNBOOK.md`；不得在正式部署套用。PostgreSQL 使用 `data/postgres` 持久目錄，禁止清除或重建該資料目錄。
- 模型可由 `backend/src/main/resources/application.yaml` 的 `smartlineops.llm.model` 更換，預設 `gemini-3.5-flash-lite`；API key 只由 `.env` 注入。
- 正式主機 SSH/既有服務、GHCR 發布憑證、IP TLS 簽發/續期尚未查驗。未連線或變更正式 VPS。

## 已執行檢查

- 前端 `npm run build`：PASS，TypeScript 與 Vite build 成功（707 modules）；ECharts 裝置趨勢 chunk 約 532.72 kB，仍有 Vite 500 kB 提醒。`npm audit`：0 vulnerabilities。
- 後端 `& .\backend\mvnw.cmd -f backend/pom.xml -B -ntp package`：PASS，22 tests、0 failures/errors/skipped，Boot JAR repackage 成功。涵蓋工業 HTTP request factory、未登入 401、角色/CSRF 403、密鑰/短效 scope、音訊檔案限制、資料庫查詢邊界、run UUID 永久退役與序列/執行批次缺口證據；`SmartLineOpsPropertiesTest` 驗證自訂 `application.yaml` 組態綁定。
- `powershell -ExecutionPolicy Bypass -File .\scripts\validate\validate.ps1`：PASS。核對固定資料筆數、FK、時間順序、四種文件解析、繁中 PDF 抽取、hash/manifest、12 情境與 30 題 gold 結構。生成前後 manifest SHA-256 相同：`42A2D01E7540328155C326D712C86BD4CF4216A6D75A0DD05FA8405C65D9EE25`。
- `pwsh.exe -NoProfile -ExecutionPolicy Bypass -File industrial\fuxa\smoke-local.ps1 -KeepArtifactsOnFailure`：PASS。涵蓋安全初始化、FUXA roles/secure mode、73 個 HMI tags、Node-RED 服務密鑰、S02 六設備快照、多告警、Tag 讀回、告警解除及重啟復原。
- `docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml up -d --build industrial`：PASS。僅重建 industrial 並沿用既有 bind mounts；`port industrial 1881` 實際回 `127.0.0.1:1881`，FUXA `/` HTTP 200。從本機 `.env` 驗證 admin 登入成功，讀到 1 個原生 HMI view、73 個 Server Tags，4/4 個抽樣即時 Tag 值可讀；匿名 `GET /api/project` 為 200 但不含 Server Tags，匿名 `GET /api/getTagValue` 為 401。Nginx `/hmi/`、`/api/project`、`/nodered/flows` 均為 404；直連 loopback FUXA `/nodered/flows` 為 401。
- `docker compose up -d --build backend`：PASS，backend 與 industrial 重建、db/web 保持運作。Flyway V3 永久 run registry migration 成功；`flyway_schema_history` 最新成功版本為 3。升級前後資料仍為 2 lines、6 equipment、80 maintenance records、30 READY documents、429 document chunks；registry 包含升級前 receipts/status/telemetry run UUID，並保留後續退役 run。Spring Boot 4 需明確加入 `spring-boot-starter-flyway`，已納入後端依賴。
- 本機 DB 觀察：2 條線、6 設備、30 故障碼、70 incidents、80 維修、72 telemetry、30 READY 知識文件及 429 chunks；最新重啟後目前 sequence 24，active 告警 0。先前同一 run 測試曾到 sequence 1,064。這是本機合成資料，不代表正式資料。
- 本機 API：管理者登入及監控/設備/告警/維修/文件查詢通過；檢視者登入及唯讀查詢通過，送出模擬控制回 403。Gemini 真實 API：嵌入、含 MCP/RAG 診斷聊天、無設備聊天及語音轉寫均有成功紀錄。未保存測試音檔。
- 跨容器 S02/RESTORE：管理者登入後 `POST /api/simulation/commands` S02 回 accepted；CV-001 後續 API 快照為 3 個 active alarms。RESTORE 回 accepted，後續快照為 0 個 active alarms。修正工業 `RestClient` 使用 `SimpleClientHttpRequestFactory` 後已重建 Compose 並通過。V3 套用後再次實測管理者登入 PASS、S02 後 3 個 active alarms、RESTORE 後 0 個 active alarms。
- E03/E05 本機整合：S02 的 `CV-E007` 單碼解除後剩餘兩個 active alarms；industrial 停止 18 秒時 CV-001 為 `OFFLINE`、`stale=true` 且保留兩個告警；重連完整 snapshot 後恢復為 `STOPPED`、`stale=false`。最後 RESTORE 成功接受。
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
| E02 | PARTIAL | S02 API 後 CV-001 3 告警通過；首頁畫面與使用者操作待驗收。 |
| E03 | PASS | 單碼解除後另兩個告警保留；RESTORE 清除模擬告警通過。 |
| E04 | PARTIAL | 單元測試覆蓋 event 重送、舊 sequence、退役 run ID 與缺口證據；未另做完整 HTTP 延遲/重送 E2E。 |
| E05 | PASS | industrial 停止 18 秒後 OFFLINE/stale 並保留告警；重連完整快照復原通過。 |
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
