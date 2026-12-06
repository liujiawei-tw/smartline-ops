# SmartLine-Ops｜開發與本機操作

[返回專案介紹](../README.md) · [文件索引](README.md) · [API 契約](API.md)

本文件收錄由專案首頁移出的本機操作與工程細節。命令從專案根目錄執行；既有資料、設定及未提交內容應保留。部署操作另見 [DEPLOYMENT.md](DEPLOYMENT.md)。

## 更新既有本機專案（PowerShell）

先檢查目前工作樹、分支與遠端：

```powershell
git status --short
git branch --show-current
git remote -v
```

有未提交修改時先核對並保存自己的工作，不擅自 stash、切換分支或覆蓋他人內容。確認工作樹乾淨、更新目標正確後，才使用以下流程更新本機 main；這不是推送、合併或部署授權。

```powershell
git fetch origin
git switch main
git pull --ff-only origin main
git log -1 --oneline
docker compose up -d --build
docker compose ps
```

尚無本機 main 時可改用 `git switch --track origin/main`。fetch 或 fast-forward 失敗時先停止並檢查原因，不使用 reset --hard、clean 或強制合併。後續開發依授權於功能分支進行。

保留 `.env`、`data/postgres` 與其他資料掛載；更新不需要清空 DB 或 volume。前後端須配套重建，舊的直接建立正式維修紀錄 API 已移除。

## 首次啟動與帳戶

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

本人密碼使用右上角「更改密碼」，核對目前密碼後更新，完成需重新登入。依目前產品需求，新密碼仍為 1–4 個 Unicode 字元，不限字元種類。`.env` 僅保存服務連線與機密；FUXA 為獨立服務，其本機管理密碼仍由 `FUXA_ADMIN_PASSWORD` 配置。展示與 FUXA 啟用方式見 [DEMO_RUNBOOK.md](DEMO_RUNBOOK.md)。

暫停服務使用 `docker compose stop`；本機 PostgreSQL 資料留在 `data/postgres`，不要刪除該目錄。


## Linux 知識文件目錄

後端容器以 UID/GID `10001:10001` 執行。Linux 全新開發環境啟動前先建立目錄：

```bash
sudo install -d -m 0750 -o 10001 -g 10001 data/knowledge
```

已有資料時先核對權限與備份，不刪除或自動遞迴變更既有檔案。Windows Docker Desktop 原有流程不變。

## 模型與機密設定

Chat、Speech 與 Embedding 非機密設定集中於 [application.yaml](../backend/src/main/resources/application.yaml)：`smartlineops.llm.model`、`smartlineops.speech.model`、`smartlineops.embedding`；預設分別為 `gemini-3.8-flash`、`gemini-3.5-transcribe-live`、`gemini-embedding-001`。修改後執行 `docker compose up -d --build backend` 套用。API key 由 Git 忽略的 `.env` 之 `GEMINI_API_KEY` 注入，不寫入 YAML、程式或文件。模型及索引規則調整須遵守 [LLM 查詢規格](LLM_DRIVEN_MCP_REDESIGN.md)與 [API 契約](API.md)，不可混用 embedding 模型或維度。

最新查詢流程保留 `quickRead()` 精確唯讀路徑，其餘由 LLM 自主選擇 RAG／MCP 工具及參數。Java 提供認證上下文、驗證與執行，不以問題文字預取設備或固定檢索。

## 共用前端與維修流程

全站表單以 `frontend/src/ui/tokens.css` 與 `frontend/src/ui/controls.css` 為共同視覺來源，`styles.css` 以 app cascade layer 管理頁面版型；頁面不另造控制項配色、字級、圓角或焦點樣式。控制項圓角 10px、手機文字 16px，支援 disabled、readonly、focus、invalid、hover。

現行維修不再使用獨立故障原因／已核實原因輸入、衍生顯示或原因確認。AI 整理直接更新同一正文並可復原，最終儲存時核對整份成果；既有相容欄位與歷史資料保留。優先規則見 [現場 UX 計畫](ui-ux/FIELD_UX_REDESIGN_PLAN.md)，整體設計見 [UI/UX 規格](ui-ux/UI_UX_SPEC.md)。

## 驗證與維護入口

- [Migration 維護](MIGRATIONS.md)：V1–V13 原文與 checksum 核對。
- [展示操作手冊](DEMO_RUNBOOK.md)：本機角色流程與 FUXA 入口。
- [實作狀態](IMPLEMENTATION_STATUS.md)與 [驗收報告](ACCEPTANCE_REPORT.md)：命令、結果及未驗證項目。

既有 CI `browser-acceptance` 的隔離環境與產物只代表對應版本的實測結果，不替代實機語音與完整 UX 驗收。依目前專案指示，本輪文件整理僅作靜態檢查，不啟動瀏覽器、應用程式或部署。
