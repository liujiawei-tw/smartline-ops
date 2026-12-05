# SmartLine-Ops｜依賴版本與實際驗證

> 2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。 本輪沒有新增依賴或變更版本；新增 Node 24 原生 `node --test test/report-content.test.mjs` 回歸測試。舊日期的本機測試屬歷史證據。

更新日期：2026-12-03。核心版本依規格鎖定；模組與全 Compose 曾建置啟動。Gemini 3.5 chat/embedding/audio、MCP/RAG、FUXA/Node-RED 及 S02/RESTORE 後端模擬控制皆有歷史本機通過紀錄；本輪將 chat 切換至 Gemini 3.8 Flash，但其真實 API／structured output 尚未連線驗證。

| 元件 | 固定版本線 | 查證／參考 |
|---|---|---|
| Java | 21 LTS；容器 JRE `21.0.10_7` | `eclipse-temurin:21.0.10_7-jre-noble@sha256:420374e45e8e9dce3057e768c87a3e8ba58e815049511d8df95ca88a041ec82b`；Maven image 另見下方 |
| Spring Boot | 4.2.0 | https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/ |
| Spring AI BOM | 2.1.0 | https://spring.io/blog/2026/11/20/spring-ai-2-1-0-GA-available-now/ |
| FUXA | 1.3.6 | https://github.com/frangoteam/FUXA/releases/tag/v1.3.6 |
| PostgreSQL / pgvector | 17 / 0.8.7 | `pgvector/pgvector:0.8.7-pg17@sha256:b513c48566e4777cd3370451400000c78eda6a08131d68f4c31d4a76f27bd8fd`；https://github.com/pgvector/pgvector |
| Node.js | 24.15.0 | `node:24.15.0-alpine@sha256:d1b3b4da11eefd5941e7f0b9cf17783fc99d9c6fc34884a665f40a06dbdfc94f`；https://nodejs.org/en/about/previous-releases |
| React / TypeScript / Vite / Router / ECharts | 19.3.1 / 7.0.2 / 8.4.1 / 8.5.3 / 6.1.0 | `frontend/package-lock.json`；前端 TypeScript + Vite build PASS（707 modules）；npm audit 報告 0 vulnerabilities（2026-12-02） |
| PDFBox / POI | 3.0.8 / 5.5.1 | 四格式文件實際解析通過；PDF 繁中內容可抽取。https://pdfbox.apache.org/download、https://poi.apache.org/download.html |
| Google GenAI Java SDK | 2.6.0 | Maven dependency；本機 Gemini chat、768 維 embedding 與 audio transcription 真實呼叫通過；https://github.com/googleapis/java-genai |
| Nginx | 1.30.8-alpine | `nginx:1.30.8-alpine@sha256:8eb04fe3b385090e9aa02961f77398ad09b6bf33ab07f6669a5bb7acce22c0d3`；https://nginx.org/en/download.html |
| Maven builder | 3.9.16 / Temurin 21 | `maven:3.9.16-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320` |
| Maven Wrapper | 3.9.16 | `backend/.mvn/wrapper/maven-wrapper.properties`; `mvnw.cmd` compile PASS |
| Gemini chat | gemini-3.8-flash | https://ai.google.dev/gemini-api/docs/models |
| Gemini audio transcription | gemini-3.5-flash-lite | https://ai.google.dev/gemini-api/docs/models |
| Gemini embedding | gemini-embedding-001 768維 | https://ai.google.dev/gemini-api/docs/embeddings |
| Certbot | >=5.4 stable | https://letsencrypt.org/2026/03/11/shorter-certs-certbot |

2026-12-03 變更驗證：`gemini-3.8-flash` 已列入 Chat 設定，語音模型仍是 `gemini-3.5-flash-lite`；編譯與 85 項後端單元測試通過，前端 Vite build 通過。Docker Engine 當下未啟動，故本輪未實際呼叫新模型、套用 V6 migration 或進行 Gemini + DB + MCP 整合測試；這些項目維持 `NOT_RUN`。

目前實際檢查：`& .\backend\mvnw.cmd -f backend/pom.xml -B -ntp package` PASS（22 tests，0 failures/errors/skipped）；`Set-Location frontend; npm run build` PASS（TypeScript + Vite 8.4.1）；`node --check industrial/fuxa/start.cjs` PASS；`powershell -ExecutionPolicy Bypass -File .\scripts\validate\validate.ps1` PASS（固定資料/FK/時間/四種原始文件解析與繁中 PDF 文字抽取）；`pwsh.exe -NoProfile -ExecutionPolicy Bypass -File industrial\fuxa\smoke-local.ps1 -KeepArtifactsOnFailure` PASS（FUXA/Node-RED 獨立 Docker smoke）；`docker compose config -q` 與完整 `docker compose up -d --build` PASS；最新 `docker compose up -d --build backend` 亦 PASS，Flyway V3 已套用且持久資料筆數維持。四服務啟動、資料 seed、Gemini 聊天/embedding/audio、MCP/RAG、V3 後 S02 3 警報/RESTORE 0 警報、單碼解除/OFFLINE 重連、未登入 401/角色權限 403 及 Compose restart 均已實測；本機 pg_dump/restore 關鍵表筆數一致。30 題完整品質評估、A/B/C 對照、手機真機、CX33 資源及正式環境測試尚未執行。

Phase 0 補充欄位：實際版本、artifact/image tag/digest、官方來源、解析命令、日期、相容性結果 PASS/FAIL/BLOCKED/NOT_RUN。特別驗證 FUXA 內建 Node-RED 啟動及持久化、MCP 真實 handshake、Gemini chat/embedding/audio 實際帳號，不能把發行頁面當成整合測試。

`af775c3`、`b39d9c5` 未新增前端 UI 套件或 Java 擷取依賴；CSS 使用原生 cascade layer，原因擷取採原生文字規則。最新後端 CI 未完整通過，既有依賴版本的歷史成功不能替代本輪結果。
