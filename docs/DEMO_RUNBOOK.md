# SmartLine-Ops｜本機展示與使用者驗收

本機版已完成 Docker Compose 啟動、Gemini/MCP 代表性呼叫與 S02/RESTORE API 驗收；正式環境尚未部署。請使用者在正式部署前親自操作以下核心流程並回覆任何問題。

## 啟動

從專案根目錄執行：

```powershell
docker compose up -d --build
docker compose ps
```

開啟 [http://localhost:18080](http://localhost:18080)，使用資料庫帳號登入。既有 `admin`、`engineer`、`viewer` 密碼保留；平台密碼不再由 `.env` 設定。全新空資料庫請執行 `pwsh -NoProfile -File scripts/create-initial-admin.ps1` 安全輸入第一位管理員的帳號與密碼，完成後 `docker compose restart backend` 匯入合成資料。管理員可從「使用者管理」新增帳號、重設密碼及調整角色／啟用狀態；本人改密碼從右上角操作，異動後需重新登入。不要在聊天或截圖中分享密碼或 API key。

## 原生 FUXA HMI（僅本機展示）

預設 Compose 與 Nginx 不發布 FUXA；`/hmi/` 及 FUXA 管理路由維持封鎖。完成上方完整服務啟動後，如需直接展示原生 HMI，從 repo 根目錄另執行本機專用 override：

```powershell
docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml up -d --build industrial
docker compose -f compose.yaml -f industrial\compose.hmi-local.yaml port industrial 1881
```

`port` 應顯示 `127.0.0.1:1881`。在同一台電腦開啟 [http://127.0.0.1:1881/](http://127.0.0.1:1881/)；以 FUXA 帳號 `admin` 登入，密碼使用本機 `.env` 的 `FUXA_ADMIN_PASSWORD`。此 override 只將 FUXA 連接埠綁到 loopback，重建 industrial 容器時保留既有資料掛載。

這是本機展示保底入口：它發布整個 FUXA 監聽埠到 loopback，並非僅限 HMI 的 React 同源檢視器；FUXA 使用自己的登入，不沿用平台登入 session。匿名 FUXA viewer API 會回傳過濾後的 HMI 專案，但 Tag 值需要 FUXA 登入。Nginx `/hmi/`、`/api/project`、`/nodered/` 仍回 404；不要把此 override 用於正式 Compose 或對外主機。

## 核心操作

1. 以 `admin` 登入，確認監控首頁顯示兩條產線、六台設備及更新中的設備狀態。
2. 開啟模擬控制並觸發 `S02`。確認 CV-001 顯示 3 個同時有效警報、停止狀態，並查看 RB-001 待機及其他上下游狀態。
3. 點選 CV-001 開啟設備資訊/AI 助手；查看警報上下文、引用來源與 MCP 工具紀錄，追問故障碼或可能原因。將推測與已確認事實分開閱讀。
4. 開啟獨立助手，查詢不同型號的 CV 設備與 `CV-E007`，確認回答依所選設備型號篩選。
5. 在維修流程輸入維修結果；可試用語音轉寫並修訂文字。若不允許麥克風，仍可直接輸入文字。檢查草稿預覽及必填欄位；尚未確認前，正式維修紀錄筆數不應增加。
6. 確認草稿並建立維修紀錄/診斷回饋，確認回傳紀錄編號。查看工程師可用的 incident 狀態操作，並在助手再次查詢相似案例。
7. 回到模擬控制執行 `RESTORE`，確認 CV-001 警報清除且狀態恢復。此操作只復原模擬，不刪除已確認的維修歷史。
8. 登出後以 `viewer` 登入，確認監控可讀；模擬控制與維修寫入應拒絕。再以 `engineer` 驗證維修操作權限。

本次 Lead 已透過本機 API 驗證：管理者觸發 S02 回 accepted，CV-001 有 3 個 active alarms；解除 `CV-E007` 後另 2 個仍 active；停掉 industrial 服務 18 秒後 CV-001 為 `OFFLINE`、`stale=true` 並保留兩個警報，重連快照恢復為 `STOPPED`/fresh；RESTORE 回 accepted 並將警報歸零。檢視者提交模擬控制回 `403`。這些 API 結果不替代使用者親自操作瀏覽器。

## 已驗證範圍與限制

- FUXA/Node-RED 獨立 Docker smoke 已涵蓋安全初始化、HMI/Tag、S02、多警報、單碼解除及重啟恢復。
- 本機資料庫目前保留 30 份 READY 文件與 429 個 chunks；Gemini chat/RAG/MCP、768 維 embedding 與語音轉寫已有代表性真實呼叫成功紀錄。
- 完整 E01–E20、gold 30 題與 A/B/C 評估、手機真機錄音、24 小時運行及正式機備份還原並未全部執行；精確狀態見 `IMPLEMENTATION_STATUS.md`，不可把未測項目當成功。
- 只使用合成產線資料，不連接 PLC/實體設備。不要把模型推測當成已確認根因或實廠維修指引。
