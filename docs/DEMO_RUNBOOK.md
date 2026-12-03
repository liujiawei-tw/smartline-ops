# SmartLine-Ops｜本機展示與使用者驗收

V3 維修工作流使用本機 Docker 與合成產線資料驗收；這份 runbook 描述目前的角色和最短業務路徑。正式環境尚未部署。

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

## V3 核心操作

1. 以 OPERATOR 登入，從異常設備卡直接通知維修；設備、警報 occurrence 與時間由系統帶入。有多筆既有事件時先選事件；新 occurrence 會先列清單，需明確確認整批關聯後才送出。成功後從「我的報修」查實際事件編號與處理進度。
2. 以 ENGINEER 登入，從報修或設備一次接手。進入 IN_REPAIR 後可直接處理；AI、排查清單和逐步狀態操作都不是必要條件。可隨時新增文字紀錄。
3. 完成維修後使用同頁完成區填入實際處理，未知根因保留 UNCONFIRMED，結果按現場事實選擇。一次確認保存正式 MR；UNKNOWN／PARTIAL／FAILED 保存後仍可續修，不蓋掉歷史紀錄。
4. 設備已新鮮回報 RUNNING 且零作用中警報時，確認報告即可完成交付並結案。若有警報或設備 STOPPED，從同頁預覽所選 occurrence 或恢復模擬運轉；回執顯示 pending 時等待新快照，不要重複送命令。設備條件達成後只需確認交付，不必再建立一筆 MR。
5. 若本輪結果未排除故障，保存 MR 後繼續處理；若設備已待交付但需重修，明確「繼續維修」開始新一輪，舊 MR 保留。已結案事件唯讀，復發另建新報修。
6. 回到 OPERATOR 檢查「我的報修」、事件進度和唯讀歷程；操作員可追加現場觀察，不能建立草稿、確認維修成果、控制設備或結案。
7. 在 390×844、1024×768、1440×900 檢視工程師與操作員主要路徑；另查看 360、500、768 寬度，確認主要按鈕及最後欄位可見，底部導覽不遮擋提交區。

2026-12-02 的 S02／RESTORE 及 VIEWER API 結果是 V2 歷史驗證紀錄，不能替代 V3 實際前端任務驗收。當前版本的逐項 PASS／FAIL／NOT_RUN 與裝置尺寸證據記錄在 `IMPLEMENTATION_STATUS.md`。

## 已驗證範圍與限制

- FUXA/Node-RED 獨立 Docker smoke 已涵蓋安全初始化、HMI/Tag、S02、多警報、單碼解除及重啟恢復。
- 本機資料庫目前保留 30 份 READY 文件與 429 個 chunks；Gemini chat/RAG/MCP、768 維 embedding 與語音轉寫已有代表性真實呼叫成功紀錄。
- 完整 E01–E20、gold 30 題與 A/B/C 評估、手機真機錄音、24 小時運行及正式機備份還原並未全部執行；精確狀態見 `IMPLEMENTATION_STATUS.md`，不可把未測項目當成功。
- 只使用合成產線資料，不連接 PLC/實體設備。不要把模型推測當成已確認根因或實廠維修指引。
