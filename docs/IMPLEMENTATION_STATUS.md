# SmartLine-Ops｜實作狀態與驗收紀錄

日期：2026-12-02。初始狀態：規格發布，尚未實作。不可把文件發布當成程式或部署完成。

| Phase | 狀態 | Gate |
|---|---|---|
| 0 | NOT_RUN | 真實依賴解析、最小 Compose、FUXA/Node-RED、MCP、Gemini 與 HMI 相容性 |
| 1 | NOT_RUN | schema、6設備、30碼、100告警、80維修、30回饋、30文件、12情境、30題 |
| 2 | NOT_RUN | 監控、SSE、多重告警、離線、控制台、重啟復原 |
| 3 | NOT_RUN | 四格式 ingestion、引用、RAG、MCP、多輪聊天 |
| 4 | NOT_RUN | 維修草稿/確認、回饋、語音 |
| 5 | NOT_RUN | UI/RWD、E01–E20、30題及 A/B/C、權限與資料測試 |
| 6 | NOT_RUN | CX33 TLS、實際部署、核心 smoke、備份還原、資源觀察 |

## 已知前置條件（不是已驗證）

- 本機根目錄、private repo、目標 IP 已指定；本機 Git/Docker 未檢查。
- 正式 SSH 帳號/授權、主機資源與既有服務未驗證；Gemini API key/model/quota 未驗證；GHCR 憑證未驗證。
- 公開 IP TLS 方案已定案；尚未簽發憑證或確認自動續期。
- 實際 Android/iPhone 真機與 24h 運行可用性未確認。

## Checkpoint 記錄格式（每階段新增，不得虛構）

- 日期 / Phase / branch / commit：
- 完成項目與修改檔案：
- 實際執行命令：
- 結果（PASS/FAIL/BLOCKED/NOT_RUN）及證據：
- 實際依賴版本、資源數據或外部 API 結果（如有）：
- 問題、修復及尚未驗證事項：
- 下一步／僅需本人處理的必要事項：

測試 E01–E20 與 RAG 30題、A/B/C、CX33 資源及真機驗收請依 PROJECT_HANDOFF §19 逐項填入真實數據；保留缺測原因。不得提交金鑰、原始音訊、密碼或私人 SSH 資料。
