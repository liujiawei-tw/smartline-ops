# SmartLine-Ops

智慧產線監控與 AI 設備維修平台｜MVP V5.0

整合 FUXA 原生工業 HMI、內建 Node-RED、Java/Spring Boot、Gemini RAG/MCP、語音轉文字、維修紀錄與 PostgreSQL/pgvector。兩條產線六台設備，支援多重警報、獨立 AI 聊天及工程師確認後的維修知識閉環。

**目前狀態：等待使用者本機驗收。** Docker Compose、S02/RESTORE 跨容器流程、管理者/檢視者權限、備份還原筆數比對、重啟持久性、Gemini 聊天/嵌入/語音及 FUXA/Node-RED smoke 已有實測紀錄。E01–E20 全表、30 題及 A/B/C 評估、手機真機操作與使用者瀏覽器核心流程仍有未完成項目，詳見 [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)。正式 VPS 尚未連線或部署；必須先由使用者親自操作本機版本並確認無問題，才會開始正式主機部署。此為模擬產線作品集環境，資料依統一虛構設備規格建立，不連接實體工業控制系統，不能作為實廠維修操作指引。

工程師可從「工作台」建立或接續維修事件，於同一工作區查看設備／警報、AI 排查、時間軸並撰寫文字或語音紀錄。工作台草稿依登入者與事件保存；短暫離線時，尚未送出的排查紀錄暫存於本機瀏覽器並於連線恢復後重送。正式維修紀錄仍由工程師確認後建立。手機、平板及桌面版依 [UI/UX 規格](docs/ui-ux/UI_UX_SPEC.md) 響應式呈現；API 變更與權限詳見 [API.md](docs/API.md)。

聊天模型預設為 `gemini-3.8-flash`，語音轉寫仍獨立使用 `gemini-3.5-flash-lite`；可在 `backend/src/main/resources/application.yaml` 修改 `smartlineops.llm.model` 與 `smartlineops.speech.model`，API key 等秘密則只放在 Git 忽略的 `.env`，不寫入 YAML 或程式碼。

## 本機啟動

需要 PowerShell 與 Docker Desktop。首次設定請執行 `pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-env.ps1`，再於專案根目錄 `.env` 填入 `GEMINI_API_KEY`。該檔含服務密碼並已列入 Git 忽略，不要提交或貼到對話。

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)，使用資料庫中的帳號登入。既有 `admin`、`engineer`、`viewer` 帳號與密碼保留；平台登入密碼不再放於 `.env`，也不會因重啟或修改 ENV 被覆寫。

全新空資料庫啟動後，先由持有主機操作權限的人員建立第一位管理員：

```powershell
pwsh -NoProfile -File scripts/create-initial-admin.ps1
docker compose restart backend
```

命令會安全提示帳號、密碼及確認密碼，僅在資料庫完全沒有使用者時建立 ADMIN，並留下稽核紀錄；不會覆寫已有帳號。重啟 backend 後會在尚無產線資料時匯入合成資料，匯入歸屬採已建立的管理員，不要求固定帳號名稱。

管理員登入後從「使用者管理」新增帳號、調整角色、啟用／停用及重設其他使用者密碼。所有密碼只以 BCrypt 雜湊存於資料庫，不能查閱原密碼。停用保留維修與聊天關聯；帳號異動會撤銷舊登入及 MCP scope，監控長連線也會在下一次推送前檢查權限。系統保護最後一位啟用管理員，管理員不能停用自己或移除自己的管理權限。

本人密碼使用右上角「更改密碼」，核對目前密碼後更新，完成需重新登入。依目前產品需求，新密碼仍為 1–4 個 Unicode 字元，不限字元種類。`.env` 僅保存服務連線與機密；FUXA 為獨立服務，其本機管理密碼仍由 `FUXA_ADMIN_PASSWORD` 配置。完整驗收與 FUXA 啟用方式見 [DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md)。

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

工作台與維修報告的文字欄位可透過「語音輸入」錄音後轉寫，停止後可編輯文字；錄音需瀏覽器麥克風權限及 HTTPS 或 localhost。報告確認頁會整合同事件已保存的工作紀錄，已有處理草稿保留原文。

報告確認頁可按「AI 整理工作紀錄為維修報告」，將已保存的案件活動整理至處理內容，核對及修改後才確認正式紀錄。工作台語音以麥克風／停止圖示操作。

工作台「恢復運轉」經人工確認後使用私有 MCP 恢復單一無警報的模擬設備。管理者可在使用者編輯區永久刪除帳號，需輸入帳號再確認；歷史維修與稽核資料保留。
