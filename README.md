# SmartLine-Ops

智慧產線監控與 AI 設備維修平台｜Fluid Workspace

整合 FUXA 原生工業 HMI、內建 Node-RED、Java/Spring Boot、Gemini RAG/MCP、語音轉文字、維修紀錄與 PostgreSQL/pgvector。兩條產線六台設備，支援多重警報、獨立 AI 聊天及工程師確認後的維修知識閉環。

**目前狀態：Fluid Workspace 已提交，CI 建置／測試及私有映像發布成功；真實介面驗收尚未完成。** 本機 Docker 與合成產線環境用於開發及流程驗證，不連接實體工業控制系統，也不能作為實廠維修操作指引。驗收範圍與目前結果詳見 [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)。正式 VPS 尚未連線或部署。

新版採設備與任務中心設計：ADMIN 預設工廠總覽 `/overview`，可原地選取設備檢視異常與案件；ENGINEER 預設「我的工作」`/workspace`，在同一案件工作區查看設備、累積紀錄、呼叫情境 AI、核對成果；OPERATOR 預設 `/monitoring`，由設備辨識、通知維修及「我的報修」掌握進度。手機案件提供工作／設備／AI／成果工具列，報告切換保留編輯元件。草稿依登入者與事件保存，短暫離線使用本機暫存並在連線恢復後同步。正式維修紀錄必須人工確認並經後端核對。現行設計與驗收門檻見 [UI/UX 規格](docs/ui-ux/UI_UX_SPEC.md)，API 見 [API.md](docs/API.md)。

聊天模型預設為 `gemini-3.8-flash`，語音轉寫仍獨立使用 `gemini-3.5-flash-lite`；可在 `backend/src/main/resources/application.yaml` 修改 `smartlineops.llm.model` 與 `smartlineops.speech.model`，API key 等秘密則只放在 Git 忽略的 `.env`，不寫入 YAML 或程式碼。

## 更新既有本機專案（PowerShell）

```powershell
Set-Location 'C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops'
git status --short
git branch --show-current
git remote -v
```

若有未提交修改，先檢查內容並自行提交，或以 `git stash push -u -m 'backup-before-fluid-workspace'` 暫存，保留 stash；不要直接 pop 舊修改覆蓋新版。若目前不在指定分支，先在乾淨工作樹執行 `git switch feature/maintenance-workflow-refinement`（本機尚無該分支時，先 fetch 後使用 `git switch --track origin/feature/maintenance-workflow-refinement`）。確認分支正確後：

```powershell
git pull --ff-only origin feature/maintenance-workflow-refinement
git log -1 --oneline
docker compose up -d --build
docker compose ps
```

若 fast-forward 失敗，停止並檢查分支差異，不使用 reset --hard、clean 或強制合併。保留 `.env`、`data/postgres` 與其他資料掛載；更新不需要清空 DB 或 volume。前後端須一併重建，舊的直接建立正式紀錄 API 已移除。

## 本機啟動

需要 PowerShell 與 Docker Desktop。首次設定請執行 `pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-env.ps1`，再於專案根目錄 `.env` 填入 `GEMINI_API_KEY`。該檔含服務密碼並已列入 Git 忽略，不要提交或貼到對話。

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)，使用資料庫中的帳號登入。原 `viewer` 帳號已原位遷移為 `OPERATOR`，帳號身份、密碼雜湊與歷史關聯保留；平台登入密碼不再放於 `.env`，也不會因重啟或修改 ENV 被覆寫。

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
| [UI_UX_SPEC.md](docs/ui-ux/UI_UX_SPEC.md) | 現行 Fluid Workspace 角色、資訊架構、視覺、操作與驗收 |
| [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) | 真實進度、阻塞及驗收紀錄 |
| [API.md](docs/API.md) | API/DTO、權限及事件契約 |
| [DEPENDENCIES.md](docs/DEPENDENCIES.md) | 固定版本線與 Phase 0 相容性驗證 |
| [DEPLOYMENT.md](docs/DEPLOYMENT.md) | CX33、TLS、備份、回滾 |
| [DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md) | 最小閉環及展示驗收流程 |

規格與驗收結果以各文件的實際紀錄為準；未執行的檢查會標為 `NOT_RUN`。正式部署網址只有在使用者完成本機驗收、部署實際完成並驗證後才會提供。

工作台與維修報告的文字欄位可透過「語音輸入」錄音後轉寫，停止後可編輯文字；錄音需瀏覽器麥克風權限及 HTTPS 或 localhost。報告確認頁會整合同事件已保存的工作紀錄，已有處理草稿保留原文。

成果核對時由本輪紀錄預填實際維修內容，可直接修改。AI 整理（選用）只處理目前編輯正文，採用候選替換同一份正文；明確原因可擷取後由工程師核對，不需重複敘述。未排除可保存本次嘗試，排除與交付仍依設備狀態判定。舊 `POST /api/maintenance/records` 直接寫入入口已移除，歷史查詢與資料保留。工作台語音以麥克風／停止圖示操作。

工作台「恢復運轉」經人工確認後使用私有 MCP 恢復單一無警報的模擬設備。管理者可在使用者編輯區永久刪除帳號，需輸入帳號再確認；歷史維修與稽核資料保留。

## 本機 V11 checksum 不一致（僅限已知 2026-12-05 問題）

當 Flyway 日誌同時顯示 V11 applied -1525832317、resolved -1932596972，更新指定分支後，在本機專案根目錄執行：

```powershell
pwsh -NoProfile -File scripts/repair-v11-checksum.ps1
docker compose up -d --build backend
docker compose restart web
docker compose logs --tail=100 backend
```

修復會先停止 backend 並備份 PostgreSQL 到 Git 忽略的 data/repair-backups，再比較實際表與 Git canonical V11 結構。只有一致才修正 V11 checksum；不修改維修資料、其他 migration 或其他歷史列。不通過時保持 backend 停止並回滾，保留完整輸出供後續處理。不要執行全域 Flyway repair、刪資料或關閉 Flyway 驗證。本機修復腳本不適用正式 VPS；正式端另行經授權與備份處理。
