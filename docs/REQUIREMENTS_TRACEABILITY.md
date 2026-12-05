# SmartLine-Ops 第五階段需求追溯矩陣

## 2026-12-05 最新 MCP／RAG 查詢調度決策（優先適用）
依使用者明確指示，查詢語意、RAG/MCP 分流、查詢工具與參數選擇、補查均由 LLM 自主決定；Java 只提供工具定義、會話及經認證上下文，執行 LLM 明確請求的工具，驗證參數、讀寫權限及安全條件，回傳工具證據。保留既有 quickRead() 精確唯讀快速路徑（使用者最後指示）；除此之外不允許設備/事件預取、固定 RAG 檢索、Java 意圖分類或依問題文字選工具。保留既有 UX、寫入安全、人工確認及真正私有 MCP Streamable HTTP。完整規格：[LLM_DRIVEN_MCP_REDESIGN.md](LLM_DRIVEN_MCP_REDESIGN.md)。狀態：已提交 LLM 主導查詢改版；真實模型執行未驗證。唯一分支 feature/frontend-ux-refinement；main 不動、不部署，僅必要靜態與編譯檢查。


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

## 原始 PROJECT_HANDOFF §19 驗收項目補充對照

E01–E20 動態結果本輪全數 NOT_RUN。下表只是靜態程式證據與限制，不是實測。

| ID | 原規格 | 對應需求及待驗證事項 |
|---|---|---|
| E01 | FUXA 內建 Node-RED 啟動、重啟 | R14/R18；flow、HMI、Tag 持久化 NOT VERIFIED |
| E02 | S02 三警報、停止及上下游 | R02/R14/R15；情境數值與上下游 NOT VERIFIED |
| E03 | 解除單碼，不清其他警報 | R02/R14；occurrence 重驗有實作；共用回執 O01 FAIL |
| E04 | event 重送與舊 sequence | R02/R03；IndustrialService.acceptSnapshot 的 run lock、receipt/sequence 條件已定位 |
| E05 | 斷線超時後重連 | R03；時間/現行 run 必要條件 PASS，實際重連 NOT VERIFIED |
| E06 | 情境/獨立助手 | R07/R12/R17；實際設備與案件切換 NOT VERIFIED |
| E07 | 四格式實際上傳與定位 | R10/R15；檔案清單 30 份（PDF10/DOCX8/XLSX6/TXT6），未核對檔內解析及內容 |
| E08 | 型號區隔 | R10；未知型號拒絕及型號過濾條件有程式證據 |
| E09 | RAG+MCP | R10/R11；真實工具、模型輸出及來源 NOT VERIFIED |
| E10 | 缺資訊與文件提示注入 | R10/R11；所有安全及模型分支 NOT VERIFIED |
| E11 | 表單／自然語言 MR | R06–R09；指定來源/版本 guard PASS；完整流程 NOT VERIFIED |
| E12 | 重送、過期、跨使用者 | R07/R08/R11；O02/O03 FAIL；全路徑 NOT VERIFIED |
| E13 | 已確認新紀錄用於相似案例 | R09/R10；MCP report_notes 讀取投影有證據；實際查詢 NOT VERIFIED |
| E14 | 語音真機 | R12；桌機、Android、iPhone NOT VERIFIED |
| E15 | RWD | R16/R17；O04 FAIL，實際尺寸與核准圖 NOT VERIFIED |
| E16 | 角色、internal、MCP | R01/R11；已定位部分角色及 secret 檢查；全部端點與公開 FUXA 安全 NOT VERIFIED |
| E17 | 同文檔新版本及原子切換 | R10；KnowledgePage→API→KnowledgeService/DB 已接通；真實 embedding NOT VERIFIED |
| E18 | Docker 重啟保存資料 | R18；NOT VERIFIED |
| E19 | 備份還原 | R18；NOT VERIFIED |
| E20 | 無效 key/429/timeout 不影響監控 | R03/R10/R12/R18；O05 既有啟動隔離缺口，未修，NOT VERIFIED |

30 題評估、A/B/C 比較、VPS 資源、併發、24h、TLS、備份還原及 V14 實際 migration 均未執行。整體仍未達完整交付門檻。已定位的未通過事項以 [驗收報告補充複核](ACCEPTANCE_REPORT.md#補充複核已定位的未通過項目) 為準。

## 2026-12-05 補充證據
以 662edac 為程式基準：控制入口共同回執與設備鎖、原確認者不可用時續作、舊本機備份恢復、共用 CSS 及 Gemini 缺少金鑰的產品層降級已實作。直接解析 seed.json 確認 19 種非空 ID 引用無缺失、各 id 集合無重複；FUXA 73 tags、6 設備 mapping、15 flow 節點 wire 目標均存在、12 情境規格。此為指定靜態資料檢查 PASS，非生成/執行/完整需求 PASS。控制中斷與續作版本時序仍有缺口，詳細見 ACCEPTANCE_REPORT.md O07/O08；原圖及全站視覺未驗證。

## 第三輪需求優先複核（基準 6c83b68）
- R06/R07/R08：40a750e、6c83b68 將已保存 MR 的案件版本與新工作來源納入續作和交付守門，過時成果保留且回到新一輪；正式確認比較完整業務 payload。指定不變量有靜態證據。
- R02/R03/R05/R08/R14：9119ce5、6c83b68 共同控制回執增加工業端持久終態／封存與 current run 後續序號核對；未知不宣稱成功；回執 CAS 及交易內只讀在途狀態。FUXA 初始化與實際運作依使用者指令 DEFERRED，控制契約原始碼已修正但不是實測 PASS。
- R07/R12/R17：App、WorkspacePage、AssistantPage 保留及恢復原本人 AI session，避免導向成果頁後失去原對話情境。
- 原始 R01–R18 和 E01–E20 仍為完整追溯基準；本輪未完成全項逐方法證據，不以局部靜態守門證明代替全需求完成。實際 E01 初始化／運作 DEFERRED，其餘動態驗證仍 NOT_RUN。詳見 ACCEPTANCE_REPORT.md 第三輪。

## 第四輪需求優先複核（程式基準 2a8bc6e）

- R06：0b8456c 統一草稿預填、來源 API 與最終提交的非空來源集合；現場觀察進補充欄位。具體來源不一致缺陷已修。
- R08/R13：0b8456c、eeaaad0、2a8bc6e 補齊選填欄位、精確分鐘／起訖驗證、回饋冪等與原確認者續作；保留原規格停機差值及歷史資料。
- R10：eeaaad0、2a8bc6e 防止排程失敗刪除已登記文件、恢復未完成索引、同文件去重、向量模型隔離與正確來源 ID／版本、空白表格列處理。
- R11：0b8456c 的 MCP scope 與 grant 綁定帳號 UUID 及 auth_version；草稿確認 token 增加帳號權限版本驗證。
- R04/R05：查閱 MaintenanceWorkflowService 各報修、待核對、接手、警報分流、恢復及交付入口的角色及鎖定。R15：查閱 DataValidator 固定資料數量、關聯、分布、歷史及 telemetry 驗證規則。R18：查閱正式 compose 和 Nginx public/內部 API 路由。這些是指定程式入口證據，非真實操作驗收。
- 完整靜態及現行視覺契約仍 NOT VERIFIED，FUXA 初始化及運作 DEFERRED；未執行任何測試／建置。詳見 ACCEPTANCE_REPORT.md 第四輪。

## 第五輪續作（基準 0572e90）

- R02/R05/R08/R14：MaintenanceControlService 預留鎖內再次核對案件、設備快照、警報範圍與操作者；工業回覆核對命令 ID；有案件聊天控制遵循案件、設備、快照的鎖順序。指定原始碼 guard 已確認，實際工業運作 DEFERRED。
- R11：私有 MCP 復機綁定案件、設備與操作 UUID，改走共用控制回執，不再直接送命令。
- R10：KnowledgeService 歷史 READY 重建不升為現行版、停用文件不啟動索引、失敗不降級已就緒版本。
- R01–R18 整體完整靜態驗收仍 NOT VERIFIED；未執行動態驗證。

## 2026-12-05 最新補充（b39d9c5）

2026-12-05 Fluid Workspace 整合基準 `b39d9c5`，由 `feature/maintenance-workflow-refinement` 整合至 `main`（使用者明確授權）。[CI 47500158028](https://github.com/liujiawei-tw/smartline-ops/actions/runs/47500158028)：migration-history PASS；verify FAIL（100 項後端測試，1 failure、1 error）；browser-acceptance FAIL（已記錄 262 筆 PASS 檢查，正式紀錄確認等待回應逾時）；publish-images SKIPPED。第五階段尚未完整通過，正式部署未執行。

| 需求 | 實作／證據 | 判定 |
|---|---|---|
| 實際維修正文為原因唯一來源 | `reportContent.ts`、`ReportCause.java`、共用草稿服務；瀏覽器通過正文擷取、無重填與重複確認 | 局部 PASS；正式 MR 保存 FAIL／後續斷言 NOT_RUN |
| 共用 Input 視覺 | `tokens.css`、`controls.css`、頁面 cascade layer；指定頁面三種寬度無整頁溢位 | 局部 PASS；主觀視覺比對 NOT VERIFIED |
| 正式確認、續作與資料一致性 | verify 兩項失敗；browser 等待 confirm 回應逾時 | FAIL |

FUXA 初始化與實際運作 DEFERRED。其餘既有未驗收項目不因整合 main 而取消。
