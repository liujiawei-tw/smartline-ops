# SmartLine-Ops 第五階段需求追溯矩陣

日期：2026-12-05。起點 7aa3fea，修正基準 2d4b376157467d53e439101f25985abbde54111d。依 [現行 UI/UX](ui-ux/UI_UX_SPEC.md)、[執行契約](EXECUTION_CONTRACT.md)、[交接規格](PROJECT_HANDOFF.md)。F = frontend/src，B = backend/src/main/java/com/smartlineops。

PASS 僅限已找到充分原始碼證據的特定條件，不是整個功能已驗收。NOT VERIFIED 表示尚欠證據，不能外推通過。

| ID | 需求 | 程式碼證據與靜態判定 |
|---|---|---|
| R01 | 三角色首頁、導覽、角色限制 | F/App.tsx、lib/navigation.ts；B/auth/SecurityConfiguration.java、maintenance/MaintenanceController.java：角色門檻及路由 PASS；完整授權情境 NOT VERIFIED |
| R02 | 多警報及案件歸屬 | B/industrial/IndustrialService.java、maintenance/MaintenanceService.java#linkIncidentAlarms：警報集合、列鎖、設備歸屬 PASS；實際快照 NOT VERIFIED |
| R03 | 即時、逾時、run 切換 | B/monitoring/MonitoringService.java、maintenance/MaintenanceWorkflowService.java：現行 run 與時間保護 PASS |
| R04 | 操作員報修、觀察、進度 | F/pages/EquipmentPage.tsx、MaintenancePage.tsx、MaintenanceDetailPage.tsx；B/maintenance/MaintenanceWorkflowService.java：完整分流及例外 NOT VERIFIED |
| R05 | 接手、維修、重新開工 | F/pages/WorkspaceHomePage.tsx、WorkspacePage.tsx；B/maintenance/MaintenanceWorkflowService.java：全狀態與控制路徑 NOT VERIFIED |
| R06 | 工作來源不遺失、不重複使用 | B/maintenance/MaintenanceService.java#assertReportSourcesReviewed；F/pages/WorkspaceReportPage.tsx：交易內雙向集合核對 PASS |
| R07 | 跨入口草稿與版本 | B/chat/ChatService.java、mcp/McpWriteTools.java、maintenance/MaintenanceService.java；F/lib/useReportDraft.ts：AI 預期版本、已建立 MR 的唯讀及本機文字保護 PASS；全入口並行 NOT VERIFIED |
| R08 | 正式 MR、回饋、續作、交付 | B/maintenance/MaintenanceConfirmationService.java、MaintenanceService.java、MaintenanceWorkflowService.java；F/pages/WorkspaceReportPage.tsx：提交授權時限、未完成提交阻擋、版本與來源核對有實作；全部跨交易續作 NOT VERIFIED |
| R09 | 正文及補充獨立 | V14 migration、B/maintenance/MaintenanceService.java、mcp/McpReadTools.java：新增欄位及讀取 PASS；真實升級 NOT VERIFIED |
| R10 | 型號 RAG、來源與文件版本 | B/knowledge/KnowledgeService.java；F/pages/KnowledgePage.tsx：索引完成狀態與版本鎖、新版入口 PASS；真實檢索 NOT VERIFIED |
| R11 | MCP 授權 | B/auth/InternalSecretFilter.java、mcp/McpUserScopeRegistry.java、McpWriteTools.java：一次性授權及 scope 存在；全部工具越權情境 NOT VERIFIED |
| R12 | Gemini Live 共用聽寫 | F/components/VoiceInput.tsx、pages/AssistantPage.tsx；B/speech/GeminiLiveSpeechHandler.java：共用元件及逾時處理 PASS；真實串流 NOT VERIFIED |
| R13 | 歷史、帳號保護 | B/maintenance/MaintenanceService.java#reportOrigin、auth/UserManagementService.java；F/pages/MaintenanceDetailPage.tsx：獨立來源查詢及管理交易鎖 PASS；完整歷史例外 NOT VERIFIED |
| R14 | FUXA/Node-RED 控制 | industrial/fuxa/；B/industrial/IndustrialService.java、maintenance/MaintenanceControlService.java：未完整逐條審查生成及啟動 NOT VERIFIED |
| R15 | 合成資料可重現 | synthetic-data/generator/、B/seed/SeedDataLoader.java：完整生成規則尚未核對 NOT VERIFIED |
| R16 | Fluid Workspace 視覺與 RWD | F/ui/tokens.css、primitives.css、各頁面：已檢視部分共用規則；核准原圖、全站 CSS、渲染 NOT VERIFIED |
| R17 | Shneiderman/Alan Dye UX | F/lib/useReportDraft.ts、pages/WorkspaceReportPage.tsx、KnowledgePage.tsx、AssistantPage.tsx：針對回饋、閉環、預防錯誤、情境修正；整體 NOT VERIFIED |
| R18 | Docker、設定、Migration | compose、.github/workflows/、B/config/SmartLineOpsProperties.java、migration：未建置、未執行 V14、未修 CI，NOT VERIFIED |

整體需求完整性 NOT VERIFIED。
