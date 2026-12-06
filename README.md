# SmartLine-Ops

智慧產線監控與 AI 設備維修平台

把設備狀態、技術文件與維修經驗放進同一個工作流程。現場人員回報異常，工程師在案件工作區查看警報、使用 AI 查詢證據、累積維修紀錄，最後核對成果並確認交付。

[系統架構](docs/architecture/smartline-ops-architecture-overview.html) · [專案簡報](docs/presentations/smartline-ops-interview.html) · [API 文件](docs/API.md) · [文件索引](docs/README.md)

## 專案背景

設備異常時，工程師需要在監控畫面、不同型號的手冊及歷史維修紀錄之間查找。SmartLine-Ops 以兩條模擬產線、六台設備，展示如何透過 RAG、MCP 與人工確認機制，串起「發現異常 → 查詢與排查 → 記錄處理 → 核對交付 → 經驗再利用」。

本專案為作品集模擬環境。設備、量測、文件與歷史案例均為合成資料，不連接實體 PLC，也不代表實廠維修成效；AI 回答不能作為實際設備的維修操作指引。

## 核心功能

| 功能 | 展示內容 |
| --- | --- |
| 即時產線監控 | 兩條產線、輸送帶／機械手臂／AOI 六台設備，呈現多重警報、量測趨勢與資料新鮮度 |
| AI 維修助手 | 獨立聊天與案件情境共用服務，查詢設備、警報、案件及相似維修案例，附來源與工具查詢紀錄 |
| 文件知識庫 | 支援 PDF、DOCX、XLSX、TXT，保留版本及頁碼、段落、工作表／列等來源定位 |
| 案件工作區 | 在同一案件累積工作紀錄、查看設備及使用 AI，核對後保存正式成果 |
| 文字與語音輸入 | 繁體中文即時聽寫，轉寫後可編輯，文字可獨立完成流程 |
| 維修經驗閉環 | 保存每次處理與回饋，已確認紀錄可成為後續查詢的歷史證據 |
| 角色與操作保護 | 三角色入口、Session／CSRF、草稿版本、冪等提交、人工確認與控制回執 |

## 架構與技術

React 透過 REST／SSE 取得 Spring Boot 的設備與案件資料；FUXA 內建 Node-RED 產生模擬訊號，後端將狀態、警報及維修資料保存於 PostgreSQL。文件解析後建立 pgvector 向量索引，供 RAG 查詢。

AI 查詢保留 `quickRead()` 精確唯讀快速路徑，其餘由 Gemini 選擇 RAG／MCP 工具、參數與補查。MCP client／server 位於同一 JVM，使用真正的私有 Streamable HTTP；後端負責權限、參數及安全驗證，正式寫入保留人工確認。

| 層級 | 主要技術 |
| --- | --- |
| 前端 | React 19、TypeScript、Vite、React Router、ECharts、CSS／SVG |
| 後端 | Java 21、Spring Boot、Spring Security、Spring AI、Flyway |
| AI 與檢索 | Gemini、RAG、MCP、pgvector、PDFBox、Apache POI |
| 資料與工業模擬 | PostgreSQL 17、FUXA、內建 Node-RED |
| 建置與部署 | Docker Compose、Nginx、GitHub Actions、GHCR |

詳細圖解見 [系統架構與基礎設施](docs/architecture/smartline-ops-architecture-overview.html)，實際版本見 [依賴紀錄](docs/DEPENDENCIES.md)。HTML 架構圖與簡報可下載後以瀏覽器開啟。

## 展示入口

| 入口 | 說明 |
| --- | --- |
| [線上展示](https://159.69.186.207:9443/) | 依已保存部署紀錄提供，需使用管理員建立的帳號登入 |
| [本機平台](http://localhost:18080) | 完成本機啟動後使用 |
| [專案簡報](docs/presentations/smartline-ops-interview.html) | AI 應用工程師面試介紹 |
| [展示操作手冊](docs/DEMO_RUNBOOK.md) | 角色操作、模擬情境及原生 FUXA 展示方式 |

建議展示順序：操作員回報異常 → 工程師接手 → 查看設備與 AI 引用 → 累積工作紀錄 → 核對維修成果 → 依設備狀態確認交付 → 再次查詢維修歷史。

線上環境與本機程式可能不同版；最新 LLM 查詢改版尚未完成真實模型驗證，完整 UX、語音實機與模型評估亦尚未全部通過。部署紀錄與驗證範圍見 [實作狀態](docs/IMPLEMENTATION_STATUS.md)及 [驗收報告](docs/ACCEPTANCE_REPORT.md)，本頁不宣稱完整驗收通過。

## 本機快速啟動

需要 Docker Desktop 與 PowerShell。從專案根目錄執行；已有 `.env` 的環境請保留原檔，直接使用既有設定。

```powershell
# 僅限首次設定；不覆寫既有 .env
pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-env.ps1
```

在 `.env` 填入 `GEMINI_API_KEY`，再啟動服務。此檔含服務機密，已列入 Git 忽略，不應提交或分享。

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)。全新資料庫需依下節建立第一位管理員。更新既有專案、Linux 目錄權限與模型設定見 [開發與本機操作](docs/DEVELOPMENT.md)。

## 使用者帳戶與權限

平台使用資料庫帳號登入，沒有固定公開測試密碼；帳號與密碼由環境管理員提供。平台密碼不存於 `.env`，重啟服務不會重設既有帳號。

| 角色 | 預設入口 | 可使用功能 |
| --- | --- | --- |
| `OPERATOR` | `/monitoring` 設備狀況 | 監控、報修、追蹤我的報修、查詢與 AI 對話 |
| `ENGINEER` | `/workspace` 我的工作 | 接手案件、工作紀錄、核對成果、設備交付與模擬控制 |
| `ADMIN` | `/overview` 工廠總覽 | 工程師功能、工廠總覽、使用者及知識文件管理 |

全新空資料庫啟動後，由具主機操作權限的人員建立第一位管理員：

```powershell
pwsh -NoProfile -File scripts/create-initial-admin.ps1
docker compose restart backend
```

命令會提示帳號、密碼及確認密碼，只允許在完全沒有使用者時建立 `ADMIN`，不會覆寫既有帳號。重啟後，後端在尚無產線資料時匯入合成資料，歸屬於已建立的管理員，不要求固定帳號名稱。舊 `viewer` 帳號已原位遷移為 `OPERATOR`，身份、密碼雜湊與歷史關聯保留。

管理員可從「使用者管理」新增帳號、調整角色與啟用狀態、重設其他使用者密碼；本人從右上角「更改密碼」核對目前密碼後更新。現行新密碼規則為 1–4 個 Unicode 字元。密碼以 BCrypt 雜湊保存，無法查閱原密碼；密碼、角色或啟用狀態異動會撤銷舊登入與 MCP scope。

系統保護最後一位啟用管理員，管理員不能停用自己或移除自己的管理權限。停用保留歷史關聯；永久刪除需輸入帳號再確認，保留歷史維修與稽核資料。FUXA 使用獨立帳號系統，本機管理密碼由 `FUXA_ADMIN_PASSWORD` 設定，詳見 [FUXA 展示說明](docs/DEMO_RUNBOOK.md)。

## API

公開 API 採同源 `/api`，以 Session Cookie 驗證；寫入請求需取得 CSRF token 並帶入 `X-CSRF-TOKEN`。JSON 使用 camelCase，時間為 UTC ISO 8601，列表採分頁回應。

| 範圍 | 代表入口 |
| --- | --- |
| 登入與帳戶 | `GET /api/auth/csrf`、`POST /api/auth/login`、`GET /api/auth/me`、`POST /api/auth/password`、`/api/admin/users` |
| 產線與設備 | `GET /api/lines`、`GET /api/equipment/{code}`、`GET /api/alarms` |
| 即時監控 | SSE `GET /api/monitoring/stream` |
| AI 與語音 | `POST /api/chat/sessions/{id}/messages`、WebSocket `/api/speech/live` |
| 報修與案件 | `POST /api/maintenance/requests`、`GET /api/incidents/{id}/workflow` |
| 維修成果 | `GET /api/maintenance/records`、`POST /api/maintenance/drafts/{id}/confirm` |
| 知識文件 | `/api/knowledge/documents` |
| 模擬控制 | `POST /api/simulation/commands`，限工程師／管理員 |

完整參數、DTO、權限與錯誤格式見 [API 契約](docs/API.md)。正式維修紀錄由草稿確認建立；舊 `POST /api/maintenance/records` 已移除。私有 MCP 與工業內部 API 不對外公開。

## 延伸文件

- [文件索引](docs/README.md)：展示、開發、規格、維運與歷史文件。
- [開發與本機操作](docs/DEVELOPMENT.md)：更新、模型設定、資料保存及共用前端規則。
- [Migration 維護](docs/MIGRATIONS.md)：Flyway 歷史核對與修復紀錄。
- [部署與維運](docs/DEPLOYMENT.md)：正式環境、備份、回滾及部署限制。
- [合成資料](synthetic-data/README.md)與 [工業整合](industrial/README.md)：資料來源、生成方式及 FUXA／Node-RED 整合。

第三方技術與素材來源見 [依賴紀錄](docs/DEPENDENCIES.md)、[工業整合授權說明](industrial/README.md)及 [字型授權](synthetic-data/resources/fonts/ATTRIBUTION.md)。
