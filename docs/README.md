# SmartLine-Ops｜文件索引

[返回專案介紹](../README.md)

專案首頁以展示為主；本目錄集中操作、契約、維運與驗證文件。各文件的規劃、歷史紀錄與實際結果應分開閱讀，不能將文件描述視為驗收通過。

## 專案展示與使用

| 文件 | 用途 |
| --- | --- |
| [專案介紹](../README.md) | 背景、功能、技術、展示入口、API 摘要與帳戶資訊 |
| [架構與基礎設施圖](architecture/smartline-ops-architecture-overview.html) | 自包含 HTML，說明系統元件、資料流及部署結構 |
| [面試簡報](presentations/smartline-ops-interview.html) | AI 應用工程師面試介紹，下載後以瀏覽器開啟 |
| [展示操作手冊](DEMO_RUNBOOK.md) | 本機角色流程、模擬情境與原生 FUXA 展示 |
| [API 契約](API.md) | REST／SSE／WebSocket、DTO、角色權限與錯誤格式 |

## 開發與維運

| 文件 | 用途 |
| --- | --- |
| [開發與本機操作](DEVELOPMENT.md) | 首次啟動、安全更新、模型設定、Linux 目錄及共用前端規則 |
| [Migration 維護](MIGRATIONS.md) | Flyway 歷史核對、不可變原則與 V11–V13 修復紀錄 |
| [依賴版本](DEPENDENCIES.md) | 精確版本、來源與相容性驗證紀錄 |
| [部署與維運](DEPLOYMENT.md) | 正式環境紀錄、部署範本、TLS、備份與回滾 |
| [工業整合](../industrial/README.md) | FUXA、內建 Node-RED、流程與來源授權 |
| [合成資料](../synthetic-data/README.md) | 資料來源、生成、驗證及使用界線 |
| [字型來源](../synthetic-data/resources/fonts/ATTRIBUTION.md) | 合成文件字型授權 |

## 現行規格與開發契約

| 文件 | 用途 |
| --- | --- |
| [代理執行指令](../AGENTS.md) | 工作環境、資料保全、Git 與部署安全界線 |
| [執行契約](EXECUTION_CONTRACT.md) | 已確認決策、衝突優先序與實作限制 |
| [完整產品與技術交接](PROJECT_HANDOFF.md) | 原始產品範圍、工業資料、架構及 Phase 0–6；須配合最新增量閱讀 |
| [LLM 主導查詢規格](LLM_DRIVEN_MCP_REDESIGN.md) | quickRead、LLM 自主 RAG／MCP 工具選擇與後端執行邊界 |
| [現場 UX 改版計畫](ui-ux/FIELD_UX_REDESIGN_PLAN.md) | 最新現場流程、同一正文整理及本輪驗證限制 |
| [Fluid Workspace 規格](ui-ux/UI_UX_SPEC.md) | 角色入口、資訊架構、視覺與互動；衝突依最新現場 UX 增量 |
| [UI/UX 文件索引](ui-ux/README.md) | 現行規格、接手入口與歷史原型分類 |

文件不能擴張使用者的操作授權。衝突依最新使用者明確指令、AGENTS 安全規則、執行契約及現行 UI／API 契約處理；舊交接、原型與進度文件不能覆寫新需求。

## 進度與驗證證據

| 文件 | 用途 |
| --- | --- |
| [實作狀態](IMPLEMENTATION_STATUS.md) | 各日期／版本的命令、結果、部署紀錄及未驗證事項 |
| [驗收報告](ACCEPTANCE_REPORT.md) | 指定版本的缺口、修正證據及驗收限制 |
| [需求追溯](REQUIREMENTS_TRACEABILITY.md) | 需求與實作、檢查項目的對照 |

`PASS`、`FAIL`、`BLOCKED`、`NOT_RUN` 僅適用所記錄的版本與範圍。實作狀態保留歷史且採追加紀錄，開頭的舊日期摘要未必是最新部署狀態；應按日期與 commit 查閱相關節次。線上服務、本機工作樹及 CI 映像可能不同版。

## 文件維護方式

README 保留專案展示與使用入口，操作細節放開發／維運文件；API 欄位以 API 契約集中維護，歷史驗證放狀態與驗收文件。新增文件時補上本索引及適當返回連結。歷史規格維持原路徑與內容以保留交接脈絡，不作新介面依據。
