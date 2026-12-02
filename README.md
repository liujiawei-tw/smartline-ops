# SmartLine-Ops

智慧產線監控與 AI 設備維修平台｜MVP V5.0

整合 FUXA 原生工業 HMI、內建 Node-RED、Java/Spring Boot、Gemini RAG/MCP、語音轉文字、維修紀錄與 PostgreSQL/pgvector。兩條產線六台設備，支援多重告警、獨立 AI 聊天及工程師確認後的維修知識閉環。

**目前狀態：等待使用者本機驗收。** Docker Compose、S02/RESTORE 跨容器流程、管理者/檢視者權限、備份還原筆數比對、重啟持久性、Gemini 聊天/嵌入/語音及 FUXA/Node-RED smoke 已有實測紀錄。E01–E20 全表、30 題及 A/B/C 評估、手機真機操作與使用者瀏覽器核心流程仍有未完成項目，詳見 [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)。正式 VPS 尚未連線或部署；必須先由使用者親自操作本機版本並確認無問題，才會開始正式主機部署。此為模擬產線作品集環境，資料依統一虛構設備規格建立，不連接實體工業控制系統，不能作為實廠維修操作指引。

聊天模型預設為 `gemini-3.5-flash-lite`；可在 `backend/src/main/resources/application.yaml` 修改 `smartlineops.llm.model`，API key 等秘密則只放在 Git 忽略的 `.env`，不寫入 YAML 或程式碼。

## 本機啟動

需要 PowerShell 與 Docker Desktop。首次設定請執行 `pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-env.ps1`，再於專案根目錄 `.env` 填入 `GEMINI_API_KEY`。該檔含服務密碼並已列入 Git 忽略，不要提交或貼到對話。

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)。本機登入帳號如下：

| 系統/角色 | 登入網址 | 帳號 | 密碼查閱位置 |
|---|---|---|---|
| 平台管理者 | [http://localhost:18080](http://localhost:18080) | `admin` | 專案根目錄 `.env` 的 `INITIAL_ADMIN_PASSWORD` |
| 平台工程師 | [http://localhost:18080](http://localhost:18080) | `engineer` | 專案根目錄 `.env` 的 `INITIAL_ENGINEER_PASSWORD` |
| 平台檢視者 | [http://localhost:18080](http://localhost:18080) | `viewer` | 專案根目錄 `.env` 的 `INITIAL_VIEWER_PASSWORD` |
| FUXA HMI（僅啟用本機 override） | [http://127.0.0.1:1881](http://127.0.0.1:1881) | `admin` | 專案根目錄 `.env` 的 `FUXA_ADMIN_PASSWORD` |

實際密碼由本機 `.env` 保存；此 README 只列出對應變數名稱，不存放密碼值，避免憑證被提交或推送到 GitHub。完整驗收步驟與 FUXA 本機啟用方式見 [DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md)。

聊天模型由 [application.yaml](backend/src/main/resources/application.yaml) 的 `smartlineops.llm.model` 設定；修改後執行 `docker compose up -d --build backend` 套用。Gemini API key 僅從 `.env` 的 `GEMINI_API_KEY` 注入。暫停服務使用 `docker compose stop`；本機 PostgreSQL 資料留在 `data/postgres`，不要刪除該目錄。

## 開發入口

| 文件 | 用途 |
|---|---|
| [AGENTS.md](AGENTS.md) | Codex Luna 必遵守的實作及安全規則 |
| [EXECUTION_CONTRACT.md](docs/EXECUTION_CONTRACT.md) | 已收斂的決策、實作細節、fallback、部署及驗收 |
| [PROJECT_HANDOFF.md](docs/PROJECT_HANDOFF.md) | 完整產品規格、架構、工業資料、RAG/MCP、API 及 Phase 0–6 |
| [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) | 真實進度、阻塞及驗收紀錄 |
| [API.md](docs/API.md) | API/DTO、權限及事件契約 |
| [DEPENDENCIES.md](docs/DEPENDENCIES.md) | 固定版本線與 Phase 0 相容性驗證 |
| [DEPLOYMENT.md](docs/DEPLOYMENT.md) | CX33、TLS、備份、回滾 |
| [DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md) | 最小閉環及展示驗收流程 |

規格與驗收結果以各文件的實際紀錄為準；未執行的檢查會標為 `NOT_RUN`。正式部署網址只有在使用者完成本機驗收、部署實際完成並驗證後才會提供。
