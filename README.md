# SmartLine-Ops

## 2026-12-05 LLM 主導 RAG／MCP 查詢改版
保留既有 quickRead() 精確唯讀路徑；其餘自然語言查詢由 Gemini 自主選工具及參數，經 JSON TOOL_CALL 有界迴圈執行真實私有 MCP tools/list/call 或本地 search_knowledge；移除固定預取及一般 Java 文字分類。新增 list_maintenance_records、list_alarm_history、get_maintenance_workflow，擴充 list_maintenance_incidents 分頁/總數/條件，修正相似案例 query 搜尋。原 REST 回覆、寫入授權、正式確認、安全及 UI 不變。僅必要靜態與編譯檢查；未做真實模型及 API 運行驗證。詳細規格：[LLM_DRIVEN_MCP_REDESIGN.md](docs/LLM_DRIVEN_MCP_REDESIGN.md)。


智慧產線監控與 AI 設備維修平台｜Fluid Workspace

整合 FUXA 原生工業 HMI、內建 Node-RED、Java/Spring Boot、Gemini RAG/MCP、語音轉文字、維修紀錄與 PostgreSQL/pgvector。兩條產線六台設備，支援多重警報、獨立 AI 聊天及工程師確認後的維修知識閉環。

**目前狀態：Fluid Workspace 整合至 main 的程式基準 `b39d9c5`；最新 CI 未完整通過，尚未完成第五階段驗收。** 本機 Docker 與合成產線環境用於開發及流程驗證，不連接實體工業控制系統，也不能作為實廠維修操作指引。驗收範圍與目前結果詳見 [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md)。正式 VPS 尚未連線或部署。

新版採設備與任務中心設計：ADMIN 預設工廠總覽 `/overview`，可原地選取設備檢視異常與案件；ENGINEER 預設「我的工作」`/workspace`，在同一案件工作區查看設備、累積紀錄、呼叫情境 AI、核對成果；OPERATOR 預設 `/monitoring`，由設備辨識、通知維修及「我的報修」掌握進度。手機案件提供工作／設備／AI／成果工具列，報告切換保留編輯元件。草稿依登入者與事件保存，短暫離線使用本機暫存並在連線恢復後同步。正式維修紀錄必須人工確認並經後端核對。現行設計與驗收門檻見 [UI/UX 規格](docs/ui-ux/UI_UX_SPEC.md)，API 見 [API.md](docs/API.md)。

聊天模型預設為 `gemini-3.8-flash`，語音轉寫仍獨立使用 `gemini-3.5-transcribe-live`；可在 `backend/src/main/resources/application.yaml` 修改 `smartlineops.llm.model` 與 `smartlineops.speech.model`，API key 等秘密則只放在 Git 忽略的 `.env`，不寫入 YAML 或程式碼。

## 更新既有本機專案（PowerShell）

```powershell
Set-Location 'C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops'
git status --short
git branch --show-current
git remote -v
```

若有未提交修改，先檢查內容並自行提交，或以 `git stash push -u -m 'backup-before-fluid-workspace'` 暫存，保留 stash；不要直接 pop 舊修改覆蓋新版。本輪整合後以 `main` 為本機更新基準。確認工作樹乾淨後，先執行 `git fetch origin` 與 `git switch main`（尚無本機 main 時使用 `git switch --track origin/main`），再執行：

```powershell
git pull --ff-only origin main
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

成果核對時由本輪紀錄預填實際維修內容，可直接修改。AI 整理（選用）只處理目前編輯正文，採用候選替換同一份正文；故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。未排除可保存本次嘗試，排除與交付仍依設備狀態判定。舊 `POST /api/maintenance/records` 直接寫入入口已移除，歷史查詢與資料保留。工作台語音以麥克風／停止圖示操作。

工作台「恢復運轉」經人工確認後使用私有 MCP 恢復單一無警報的模擬設備。管理者可在使用者編輯區永久刪除帳號，需輸入帳號再確認；歷史維修與稽核資料保留。

## Flyway Migration 歷史修復紀錄（2026-12-05）

V1–V13 原始歷史已恢復，最新 CI migration-history 已通過。以下是原先不一致的歷史處置流程，正常更新 main 不需再執行 `--publish`；若其他環境仍有 checksum 不一致，先核對其歷史，不直接推送 main。

本機已執行 V11 equipment_maintenance_requests、V12 chat_message_requests、V13 pending_equipment_reports；遠端錯將最後一項編為 V11 並缺少原始 V11/V12。這不是相同 migration 內容被修改，**禁止執行 Flyway repair 或改寫歷史 checksum**。上一版 repair-v11-checksum 已撤除。

在乾淨的指定本機分支（保留所有 stash、舊 Docker 映像與 JAR）：

```powershell
python scripts/restore-migration-history.py --verify-only
```

歷史修復模式（非一般更新命令）從本機 Git 歷史、stash、Maven 建置產物和本專案 backend 容器／映像尋找原文；只有 V1–V13 檔名與 checksum 全數符合時才還原、提交並正常推送指定分支。找不到原文則停止，不重建或猜測 SQL，不修改 DB。完成後再執行：

```powershell
docker compose up -d --build backend
docker compose restart web
docker compose logs --tail=100 backend
```

CI 在原文尚未找回前會阻止映像發布，恢復後才可通過 migration-history gate。對於已經執行遠端錯誤 V11 的其他環境，不得套用本機流程後直接啟動，須先各自核對其 Flyway 歷史。

### 全站前端驗收
本分支加入真實 Docker + Chromium 的 `browser-acceptance` CI 發布門檻，涵蓋角色登入、所有主要頁面、三種寬度、報修及維修成果一致性。GitHub Actions 提供 `fluid-browser-acceptance` 截圖與結果；未取得實際結果前不宣稱已通過。

### Linux 開發環境的知識文件目錄

後端容器以 UID/GID `10001:10001` 執行。Linux **全新**開發環境請先執行 `sudo install -d -m 0750 -o 10001 -g 10001 data/knowledge` 再啟動 Compose，否則 Docker 建立的 root 擁有 bind mount 可能使合成文件匯入與上傳失敗。已有資料時先核對目錄權限與備份，不刪除或自動遞迴變更既有檔案。Windows Docker Desktop 原有流程不變。

### 共用表單元件

全站表單由 `frontend/src/ui/tokens.css` 與 `frontend/src/ui/controls.css` 定義共同視覺，`styles.css` 使用 app cascade layer 管理頁面版型；頁面不得另造控制項配色、字級、圓角或焦點樣式。輸入框、textarea、select、搜尋、檔案上傳及勾選元件沿 Fluid Workspace 配色，控制項圓角 10px、手機文字 16px，支援 disabled、readonly、focus、invalid、hover；實際畫面保真度仍需核對。

最新驗收證據：[第五階段驗收報告](docs/ACCEPTANCE_REPORT.md)。
