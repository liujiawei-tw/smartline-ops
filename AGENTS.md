# SmartLine-Ops — 開發代理執行指令

## 2026-12-05 最新 MCP／RAG 查詢調度決策（優先適用）
依使用者明確指示，查詢語意、RAG/MCP 分流、查詢工具與參數選擇、補查均由 LLM 自主決定；Java 只提供工具定義、會話及經認證上下文，執行 LLM 明確請求的工具，驗證參數、讀寫權限及安全條件，回傳工具證據。保留既有 quickRead() 精確唯讀快速路徑（使用者最後指示）；除此之外不允許設備/事件預取、固定 RAG 檢索、Java 意圖分類或依問題文字選工具。保留既有 UX、寫入安全、人工確認及真正私有 MCP Streamable HTTP。完整規格：[LLM_DRIVEN_MCP_REDESIGN.md](docs/LLM_DRIVEN_MCP_REDESIGN.md)。狀態：已提交 LLM 主導查詢改版；真實模型執行未驗證。唯一分支 feature/frontend-ux-refinement；main 不動、不部署，僅必要靜態與編譯檢查。


## 現場 UX 最新規格（2026-12-05）
本分支依 docs/ui-ux/FIELD_UX_REDESIGN_PLAN.md 執行；新維修不再使用獨立故障原因／已核實原因或原因衍生與確認；舊相容欄位保留，歷史不回寫。AI 整理直接更新同一正文並可復原。完成維修及設備交付就地引導，文字、語音可獨立使用。使用者最新要求只做必要靜態檢查與編譯，不做截圖、錄影、操作計時、逐案例結果表、瀏覽器 E2E 或第五階段驗收；不部署、不改 main。此段優先於舊原因、AI 候選與本輪驗收規定。


## 必讀文件（開始前完整讀取，不可只讀摘要）
1. 本 AGENTS.md
2. docs/EXECUTION_CONTRACT.md（具體決策與衝突優先規則）
3. docs/PROJECT_HANDOFF.md（完整產品、架構、資料、API、驗收與部署規格）
4. docs/ui-ux/UI_UX_SPEC.md（現行 Fluid Workspace 設計與任務驗收契約）
5. docs/API.md（現行 API 契約）
6. docs/IMPLEMENTATION_STATUS.md（進度及未驗證事項）

使用者明確最新指令 > AGENTS.md 的安全規則 > EXECUTION_CONTRACT.md 的 Fluid Workspace 更新 > UI_UX_SPEC.md（UI/UX）及 API.md（API）> PROJECT_HANDOFF.md > README。舊 V1/V2/V3 介面規格與 prototype.html 僅為歷史，不得作為新介面設計依據。進度文件不能改寫需求。GPT 負責設計、決策及使用者授權的直接實作；Codex Luna 或其他接手代理僅依現行規格實作、驗證、修復、整合及獲授權的部署。讀完後直接開始，不再回傳規劃或要求選擇一般工程細節。

## 固定環境與安全界線
- 唯一根目錄：`C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`
- Repo：https://github.com/liujiawei-tw/smartline-ops（private；本輪整合目標為 `main`，來源 `feature/maintenance-workflow-refinement`）
- 正式主機：Hetzner CX33 / 159.69.186.207；專案路徑 /opt/smartline-ops
- 先確認 pwd、git status --short、git remote -v、default branch；保護既有及未提交資料。若尚未 clone，且根目錄為空，才 clone 到該目錄；若已有不相關內容不得覆寫。git fetch origin 後以整合後 main 為基準；後續實作依新任務指定功能分支，未授權不得直接推 main。工作樹不乾淨時先保護未提交內容，不擅自 stash/pop 或覆蓋。
- 禁止 git worktree、reset --hard、git clean、強制推送、直接 push main、無授權 merge 或部署。文件初始 main commit 是規劃方已完成的特例，不是程式碼 push main 授權。
- 只在專案根目錄及獲授權的正式專案路徑操作。不得更改其他服務、刪 volume、公開 repo、購買新資源或洩漏 secret。功能分支 push/PR、GHCR 及 VPS 部署以使用者啟動時的明確授權為限。
- 註解、使用者介面、錯誤及文件使用台灣繁體中文；程式識別字、API/DB 英文。Java 使用 Lombok 建構子注入，Entity 不用 @Data。
- 合成資料不逐筆貼假資料標籤；保留整體模擬產線提示、README 來源聲明、內部來源 metadata，不能假裝實廠資料。

## 實作與回報
- 依 Phase0–6 與 Execution Contract 批次執行，先最小端到端切片，再擴資料及頁面；不可用靜態 UI、假 API、假測試代替真實整合。
- 有可平行模組才開子 Agent，明確檔案所有權，Lead 統一 schema/DTO/migrations、整合與最終提交；所有 Agent 禁止 Worktree。不增加無必要抽象、微服務、工具或測試。
- 每階段更新 docs/IMPLEMENTATION_STATUS.md，記錄命令與實際 PASS/FAIL/BLOCKED/NOT_RUN、版本、commit、測試結果、下一步。自行修復一般 bug 與預定 fallback；不更動已定架構。
- 僅在機密/外部授權缺失、不可逆資料風險、目標主機衝突等必須本人處理的事項詢問使用者；非阻塞工作繼續。超出預定架構 fallback 的技術問題提供重現與限制交 GPT 決策，不讓使用者選技術細節。
- 完成核心 E2E、必要安全/資料測試、30題評估、獲授權正式部署及實際 smoke test 後一次交付；無法完成的實機或長時間測試列 NOT_RUN，不可謊稱通過。

- Fluid Workspace：情境導覽、角色任務優先、工作紀錄持續累積後核對成果；允許必要前後端重構及已確認無依賴的死碼清理，但保留歷史資料、MCP、權限、正式確認及控制安全。CI 成功不等同真實 UX 驗收；實際 React 登入與操作、視覺及資料一致性證據必須另行記錄。
- 已執行的版本化 Flyway migration 不得原地修改；後續 schema 變更新增版本。CI 必須核對已知 V1–V13 歷史檔名與 checksum；禁止關閉 validate、無條件 repair、改寫歷史 checksum 或刪除資料以通過啟動。原始 SQL 遺失時從原始 Git／建置產物還原，禁止偽造或為配合 checksum 增加無意義字串。見 README。

## 最新 UI 與維修成果規則（2026-12-05）
- 故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。
- 全站表單由 `frontend/src/ui/tokens.css` 與 `frontend/src/ui/controls.css` 定義共同視覺，`styles.css` 使用 app cascade layer 管理頁面版型；頁面不得另造控制項配色、字級、圓角或焦點樣式。輸入框、textarea、select、搜尋、檔案上傳及勾選元件沿 Fluid Workspace 配色，控制項圓角 10px、手機文字 16px，支援 disabled、readonly、focus、invalid、hover；實際畫面保真度仍需核對。
- 本輪使用者僅授權既有功能分支透過 PR 合併 main；不視為日後直接推 main、刪除分支或部署的永久授權。
