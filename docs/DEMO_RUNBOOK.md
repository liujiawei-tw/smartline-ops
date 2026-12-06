# SmartLine-Ops｜本機展示與使用者驗收

[返回專案介紹](../README.md) · [文件索引](README.md) · [開發與本機操作](DEVELOPMENT.md)

Fluid Workspace 使用本機 Docker 與合成產線資料展示；本文件是操作與驗收參考，不代表各項已通過。先依 [開發與本機操作](DEVELOPMENT.md)安全更新指定分支，再配套重建前後端。線上環境的部署紀錄與版本差異見 [部署與維運](DEPLOYMENT.md)。

> 最新流程以 [現場 UX 改版計畫](ui-ux/FIELD_UX_REDESIGN_PLAN.md)為準：新維修不再使用獨立原因輸入、衍生或確認，AI 整理直接更新同一正文並可復原。下方原因擷取、候選採用與驗收操作保留為較早版本參考；本輪不執行瀏覽器 E2E、截圖或全面驗收。

## 啟動

從專案根目錄執行：

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)，使用資料庫帳號登入。既有 `viewer` 帳號在 V3 遷移為 OPERATOR；帳號身份、密碼與歷史關聯保留，舊 session 需重新登入。全新空資料庫請執行 `pwsh -NoProfile -File scripts/create-initial-admin.ps1` 安全輸入第一位管理員的帳號與密碼，完成後 `docker compose restart backend` 匯入合成資料。管理員可新增 OPERATOR／ENGINEER 帳號、重設密碼及調整角色／啟用狀態；本人改密碼從右上角操作，異動後需重新登入。不要在聊天或截圖中分享密碼或 API key。

## 原生 FUXA HMI（僅本機展示）

預設 Compose 與 Nginx 不發布 FUXA；`/hmi/` 及 FUXA 管理路由維持封鎖。完成上方完整服務啟動後，如需直接展示原生 HMI，從 repo 根目錄另執行本機專用 override：

```powershell
docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml up -d --build industrial
docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml port industrial 1881
```

`port` 應顯示 `127.0.0.1:1881`。在同一台電腦開啟 [http://127.0.0.1:1881/](http://127.0.0.1:1881/)；以 FUXA 帳號 `admin` 登入，密碼使用本機 `.env` 的 `FUXA_ADMIN_PASSWORD`。此 override 只將 FUXA 連接埠綁到 loopback，重建 industrial 容器時保留既有資料掛載。

這是本機展示保底入口：它發布整個 FUXA 監聽埠到 loopback，並非僅限 HMI 的 React 同源檢視器；FUXA 使用自己的登入，不沿用平台登入 session。匿名 FUXA viewer API 會回傳過濾後的 HMI 專案，但 Tag 值需要 FUXA 登入。Nginx `/hmi/`、`/api/project`、`/nodered/` 仍回 404；不要把此 override 用於正式 Compose 或對外主機。

## Fluid Workspace 核心操作與驗收

1. ADMIN：登入應進入工廠總覽。點選產線畫布的設備，核對原地設備檢視、警報、案件負責人與進度；觀察資料逾時／無效時不可被當作正常。另檢查維修管理、帳號、知識及模擬入口。
2. OPERATOR：登入應進入設備狀況；找到異常設備並通知維修。若已有案件，查看進度或補充觀察；多案件歸屬不明時確認回報已耐久保存並能從「我的報修」查看，待工程角色核對。不應被迫判定技術根因或案件分流。正常設備仍能回報異常。
3. ENGINEER：登入應進入「我的工作」，從待接手或既有案件開始。於同一案件查看警報、量測、歷史、選用 AI；新增文字／語音紀錄。切換手機工作／設備／AI／成果不應遺失內容，AI 收合後保留對話。不要要求依固定步驟操作 AI。
4. 輸入一筆未送出工作文字後核對成果：核對是否先保存，正文是否帶入，實際維修內容是否在補充紀錄上方。測試 AI 整理候選的採用、取消、手動修改、原因擷取及回到工作再新增紀錄；確認採用後畫面與最終 MR 正文一致。故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。
5. 保存 PARTIAL／FAILED／UNKNOWN，核對正式 MR、歷史及續修；重新核對下一輪不得沿用已提交的草稿。RESOLVED 但設備尚未恢復時保存成果即可，不得強迫結案。確認所選警報與模擬復機時保留人工確認、回執及防重送；最新有效 RUNNING 且零警報才可確認交付。已有正式成果不得要求重填報告。
6. OPERATOR 回到我的報修，核對實際進度與唯讀歷程，確認沒有工程控制、草稿確認與結案權限。ENGINEER／ADMIN 檢查既有歷史 MR、知識文件、獨立 AI、使用者管理（限 ADMIN）未被重構破壞。
7. 實際 React 登入後在 390×844、1024×768、1440×900 驗證上述操作；補查 360、500、768 寬度、鍵盤與語音權限、底部工具列遮擋、縮放及焦點。比較使用者核准的 Fluid Workspace 示意方向：資訊層級、布局、留白、可讀性與任務優先。記錄截圖及 PASS／FAIL／NOT_RUN，不用舊 HTML 原型代替。

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。 詳見 IMPLEMENTATION_STATUS.md。

## 已驗證範圍與限制

- FUXA/Node-RED 獨立 Docker smoke 已涵蓋安全初始化、HMI/Tag、S02、多警報、單碼解除及重啟恢復。
- 本機資料庫目前保留 30 份 READY 文件與 429 個 chunks；Gemini chat/RAG/MCP、768 維 embedding 與語音轉寫已有代表性真實呼叫成功紀錄。
- 完整 E01–E20、gold 30 題與 A/B/C 評估、手機真機錄音、24 小時運行及正式機備份還原並未全部執行；精確狀態見 `IMPLEMENTATION_STATUS.md`，不可把未測項目當成功。
- 只使用合成產線資料，不連接 PLC/實體設備。不要把模型推測當成已確認根因或實廠維修指引。

### 全站瀏覽器回歸（CI 隔離環境）
GitHub Actions `browser-acceptance` 啟動真實四服務並使用隔離測試帳號；`scripts/validate/fluid-browser-acceptance.py` 不可直接對既有本機 DB 或正式端執行。下載 Actions 的 `fluid-browser-acceptance` artifact 查看實際截圖、逐項結果與未執行項目。此自動化不替代實機語音、Gemini 與真人視覺驗收。

表單驗收補充：在所有角色、桌面與手機核對共用輸入樣式、焦點、停用、錯誤、下拉及搜尋；改寫或刪除正文原因後核對唯讀值與正式 MR 一致，不得出現第二次原因填寫／確認步驟。
