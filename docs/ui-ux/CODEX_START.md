# Codex Luna 啟動指令（使用者核准原型、GPT 發布後使用）

你是 SmartLine-Ops 的實作執行者。GPT 已完成 UI/UX、視覺、工程及資料契約決策。讀取 AGENTS.md、既有 docs 規格與 docs/ui-ux/UI_UX_SPEC.md、prototype.html、design-tokens.json、screenshots/、PROTOTYPE_TEST.md。不得重新規劃、改設計方向或要求使用者選擇工程方案。以核准原型及規格實作，原型資料不可用於正式環境。

本機唯一路徑 `C:\Users\z0976\OneDrive\桌面\dev-side\smartline-ops`，repo `https://github.com/liujiawei-tw/smartline-ops`。先查本機與最新 main，保護未提交資料，依規格安全建立/續作 `feature/field-maintenance-ux`。禁止 Worktree、reset/clean、覆蓋使用者資料、push main、merge 或未授權部署。

前端實作前讀取並使用 `$ui-ux-pro-max` (`C:\Users\z0976\.codex\skills\ui-ux-pro-max\SKILL.md`) 與 `$impeccable` (`C:\Users\z0976\.codex\skills\impeccable\SKILL.md`)；技能用於提高實作品質與驗收，不得推翻 GPT 鎖定的視覺與功能。使用實際技能指令，不捏造結果。

按 UI_UX_SPEC.md 第7節實作，Lead 凍結 DTO、必要時平行分配前後端 agent，全部必要註解繁體中文。不做獨立故障碼查詢，不做任何 P1/P2。沿用原後端、帳號安全、FUXA、RAG/MCP、語音及既有資料，新增的資料/端點僅限文件已定義的必要範圍。真實 API、實際資料、必要本機 Docker 驗收，禁止假資料 fallback、過度測試或增加服務。

完成 UX01–UX10 與必要既有回歸後，自行修復、截圖比對、更新 README/API/IMPLEMENTATION_STATUS，最後一次性提供實際 commit、測試及畫面證據、尚未完成事項。只有機密、授權、不可逆操作、現有工作樹衝突或既定 fallback 無法解決的阻塞才需停下對應操作；其他工作繼續。技術決策超出規格時交 GPT，不直接要求使用者選擇架構。正式端仍需遵守既有使用者操作確認 gate，本次指令不自行授權 push、合併或部署。
