# SmartLine-Ops

智慧產線監控與 AI 設備維修平台｜MVP V5.0

整合 FUXA 原生工業 HMI、內建 Node-RED、Java/Spring Boot、Gemini RAG/MCP、語音轉文字、維修紀錄與 PostgreSQL/pgvector。兩條產線六台設備，支援多重告警、獨立 AI 聊天及工程師確認後的維修知識閉環。

**目前狀態：規格交接完成，尚未實作、測試或部署。** 目標部署為既有 Hetzner CX33，正式 HTTPS 及 IP 憑證尚未驗證。此為模擬產線作品集環境，資料依統一虛構設備規格建立，不連接實體工業控制系統，不能作為實廠維修操作指引。

## 開發入口

| 文件 | 用途 |
|---|---|
| [AGENTS.md](AGENTS.md) | Codex Luna 必遵守的實作及安全規則 |
| [EXECUTION_CONTRACT.md](docs/EXECUTION_CONTRACT.md) | 已收斂的決策、實作細節、fallback、部署及驗收 |
| [PROJECT_HANDOFF.md](docs/PROJECT_HANDOFF.md) | 完整產品規格、架構、工業資料、RAG/MCP、API 及 Phase 0–6 |
| [IMPLEMENTATION_STATUS.md](docs/IMPLEMENTATION_STATUS.md) | 真實進度、阻塞及驗收紀錄 |
| [API.md](docs/API.md) | API/DTO、權限及事件契約 |
| [DEPENDENCIES.md](docs/DEPENDENCIES.md) | 固定版本線與 Phase 0 相容性驗證 |
| [DEPLOYMENT.md](docs/DEPLOYMENT.md) | CX33、TLS、備份、回滾 |
| [DEMO_RUNBOOK.md](docs/DEMO_RUNBOOK.md) | 最小閉環及展示驗收流程 |

Codex 必須完整讀取上述文件，再直接開始實作，不重新規劃需求。開發後補齊實際啟動命令、架構圖、環境變數範例、測試結果、展示與部署操作；目前沒有可宣稱已可運行的應用。
