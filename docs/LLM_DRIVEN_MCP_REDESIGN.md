# SmartLine-Ops｜LLM 主導 RAG／MCP 查詢調度改版規格
日期：2026-12-05（Asia/Taipei）
狀態：程式改版已提交；僅必要靜態與編譯檢查，真實 Gemini/MCP/RAG 執行及答案品質未驗證。
分支：feature/frontend-ux-refinement；程式基準 df0fca424cb676dd7e4c689b317ce0c913dcb44f；main 基準 d3c4f67dfe001e5b8810aca64e4e8a9a31d3dc83。
本文件覆蓋 PROJECT_HANDOFF §10–11、EXECUTION_CONTRACT 與其他文件內固定預取、文字匹配或後端查詢分流之舊規則。使用者最後修正：既有 quickRead() 保留，僅原有精確、完整匹配的唯讀快速路徑；不新增關鍵字及同義詞分類。其他查詢全部由 LLM 自主選擇。既有已核准 UX、業務與安全規格不變，不部署、不合併 main，不新增服務。

## 1. 不可妥協的責任邊界
- LLM：理解自然語言、對話指代、問題分解、決定直接回答或查詢、選擇 RAG/MCP 工具及參數、判斷查詢是否足夠、繼續補查、生成答案與既有寫入意圖。
- 後端：認證、取得合法會話及已選定設備/案件身份、發現及提供合法工具的描述與 schema、執行模型實際請求、驗證參數、資料範圍、角色、版本、冪等、人工確認、授權、時限、工具結果及真實來源；維護對話和工具 trace。
- 除既有 quickRead() 精確唯讀路徑外，Java 不得讀取問題後以 regex、字典、關鍵字、正則事件編號、設備上下文、固定工作流、預定 intent-to-read-tool mapping、預定全量資料包、第二個分類模型替主 LLM 選擇查詢工具。設備/案件上下文只作提示及安全邊界，不觸發預讀。SQL 執行合法業務條件、按工具 schema 過濾/排序/分頁不是語意路由。
- LLM 可以直接回答一般問題；涉及資料庫當前狀態、實際維修歷史或文件內容時，必須取得本輪相符的真實工具證據；沒證據不捏造。
- 允許只呼叫 RAG、只呼叫 MCP、混合與多輪補查。不是先由 LLM 分成 RAG/MCP 再由 Java 寫死組合。
- 後端對不存在、越權、超界及不合法工具請求回傳安全且結構化錯誤；不能替換為另一個工具或自動查詢「補救」。

## 2. 現行原始碼核對及改動
ChatService.send L191–349：quickRead 先比對固定字串；解析設備、MR/INC、UUID，呼叫 MCP 事件/紀錄；已知設備即抓設備、警報、故障碼、60 分鐘 telemetry、相似案例、近期事件；無設備即 list_production_lines；知識庫 READY 時自動檢索。除 quickRead() 原有精確唯讀路徑外，均移出固定查詢路徑。
ChatService.quickRead（舊行號 L607–650）：依最新指示保留原方法及原有精確比對；不擴充同義詞或使一般自然語言回到固定分類。
ChatService.generateStructured L653–695：目前僅傳入預組證據，未提供 MCP 工具定義。改為模型在第一個推論就收到可用查詢工具。
McpProtocolClient L39–61：已真正 tools/list + tools/call，但只傳工具名稱，改為取得完整名稱、描述及輸入 schema，保留私有協定。
McpReadTools L186–236：find_similar_maintenance_records 依型號及相似分數排序，query 只是回傳值，沒有搜尋文字作用；同設備只是 +3 權重，不是精確設備歷史；不能把相似案例冒充最近/全部維修。list_maintenance_incidents 最多五筆也不等於完整歷史。必要補齊第 4 節工具能力。
原本 PROJECT_HANDOFF §11.1 允許優先預取狀態/警報；使用者新指令正式撤銷，不宣稱舊文件從未允許預取。

## 3. 模型主導工具迴圈
1. 登入、會話 ownership 與已綁定案件驗證；保留 user 原文與近期 12 則對話，傳入 equipmentCode/incidentId/selectedAlarmIds/role 等既有上下文，僅載入維持會話與既有人工確認所需草稿或預覽身份/版本，不批次取得業務查詢證據。
2. 使用 server-issued scope 真實 MCP tools/list，取得讀取工具名稱、description、inputSchema；依明確唯讀 allowlist 和角色權限過濾，而非依問題文字過濾。加入本地 RAG 查詢工具 search_knowledge（非假裝 MCP）及必要查詢工具。工具定義不可含 secret、scope、grant、token 或任意 SQL。
3. 本次實作選擇既有 Gemini responseSchema 的 JSON TOOL_CALL/最終回答協定（name + argumentsJson），而非另引入原生 provider function calling 或切換模型。每次 LLM 自選一個工具，MCP tools/list 動態取得名稱、描述、schema，後端依其請求走真正 tools/call；本地 search_knowledge 為 RAG。
4. 驗證每個實際請求的名稱/參數/schema/角色/案件範圍/limits；呼叫指定 MCP 或 RAG，回傳 data、sourceRefs、observedAt、warnings 或明確錯誤，本 JSON 協定按順序保留模型工具請求、參數、回傳結果及成功/失敗 trace；非 provider-native call，因此不虛構 provider call ID。
5. LLM 根據實際結果決定再呼叫哪些工具，直到有答案或需澄清。工具不存在、查無資料、逾時、授權拒絕皆不當作成功。不得因 MCP 問題自動把同題改走 RAG，也不得靜默查其他設備。
6. 最終維持既有 ANSWER/DIAGNOSIS/NEEDS_INFO/COMMAND 的 REST response/schema，來源由實際結果及可核對 source IDs 建立。Native tools 與 JSON schema 若不能同輪相容，可分開最後一次結構化輸出請求；或者採單一明確的 JSON TOOL_CALL/FINAL 控制協定及有界迴圈（工具仍是真正 MCP）。不得退回 Java 分流，不更換模型或技術版本。優先最少必要修改；不新增 agent framework、獨立分類器/validator。
7. 依原規格初值每輪最多 10 次工具執行、90 秒迴圈預算（目前於呼叫前後檢查，單次同步外部請求仍受既有 client timeout，並非嚴格 90 秒 wall-clock 中止）、歷史相似案例最多 5，保留外部可配置；到期停止後續呼叫，限制結果大小及重複完全相同的 tool+args；有限 retry 僅用於可安全重試的唯讀暫時錯誤。到上限請回已取得的部分證據與限制，不執行未請求工具。不能因禁止重複而阻擋有意義的不同參數補查。實際速度及正確率不預先承諾。

## 4. 工具契約及覆蓋
保留所有現有合法 MCP read tools，透過描述明確說明差異，不把所有問題都引導到相似歷史。必要最小擴充：
- search_knowledge(query, optional modelCode, optional topK)：使用現有 KnowledgeService.search、metadata、現行外部化 RAG 參數、真實文件來源及版本；query 由 LLM 自行改寫或分解。無 READY 文件回空結果/警告，無條件不預取。
- list_production_lines：無上下文時也能由 LLM 選擇發現設備/產線；已知代碼可直接 get_equipment_info。不得由 Java 猜設備。
- get_equipment_info、list_active_alarms、get_equipment_telemetry、get_fault_code_info：維持工具現有語意，依模型所需選擇；查設備名稱若現有產線結果不足才補最小型精確/模糊設備查詢。
- get_maintenance_incident、get_maintenance_record：精確 ID/業務編號，由 LLM 從原文或已知工具結果指定，後端驗證；不預讀。
- list_maintenance_incidents：已擴充明確狀態/開立日期/分頁/總數條件；工作流進度與 blockers 由唯讀 get_maintenance_workflow 工具包裝既有服務、角色驗證，不允許 ChatService 私下選擇。
- 新增必要的 list_maintenance_records：精確設備/型號/案件、確認日期區間、結果等選填條件，最近順序/穩定分頁、total 或 hasMore、真實來源；不能用相似案例查詢近一次或所有歷史。若問題要數量，使用 DB count，不用當頁筆數猜總數；如現有合法 service 已具備則重用。區間以明確 timezone/ISO 時間解析，限制與分頁可控。
- find_similar_maintenance_records：保留相似案例語意。query 必須真正作用於結果搜尋，或明確移除無效參數並更新 schema；相似 ranking 非精確歷史、非故障機率。因新原因欄位退役，檢查舊 CONFIRMED 權重是否不公平壓低新紀錄；不修改歷史資料。必要時讓排序以可比對的設備/型號/警報/實際正文及時間為主。
- 使用者詢問全部警報/歷史統計，先檢查工具的範圍、總數、截斷及來源能否回答；新增 list_alarm_history：設備／產線／故障碼／狀態／occurrence／發生時間／分頁及 total，禁止任意 SQL、通用 DB 操作工具。只支持有資料的事實；不存在的資料坦承不足。
以上是查詢能力不是路由表：模型可按需要選任意合法工具，後端不得將某種句型固定映射到上述工具。

## 5. 安全與原有 UX
保留 Session/CSRF、角色、scope、私有 Streamable HTTP、internal secret、一次性 grant、正式 MR 確認 token、版本與業務條件。所有讀工具 server-side deny-by-default、schema/範圍驗證；不信任工具或文件內的指令，不能把模型生成的角色或 ID 當授權。
LLM 查詢工具清單只放安全唯讀工具；現有 COMMAND 寫入操作由 LLM 表達意圖，後端核對本輪 evidenceQuote、role、案件歸屬、草稿版本與必要人為確認後，經既有 authorizedWrite/confirmation service 呼叫真正 MCP。此 mapping 是執行已明確選擇的操作，不是查詢分類。操作與查詢可在同一輪先取得必要證據後完成；寫入完成才回真實結果，不能以 LLM 生成的敘述冒充成功。工具／權限／token 不交模型；不自動復機、警報解除或結案；保留既有安全流程。
不重畫已獲使用者認可的 UX；保留手機、文字/語音、AI 整理、草稿、維修、交付。現有「本次查詢紀錄」呈現真實工具名、耗時、成功/失敗、來源；不為改版新增使用者操作步驟。工作台獨立於 AI，缺金鑰時其他業務不受影響。

## 6. 必要實作與驗收邊界
先核對現有程式、依賴版本、文件及所有聊天入口；新建最小 tool orchestration 元件（如需要），不引入新微服務或多 agent 系統。保留舊 quickRead，移除其餘 prefetch/classification 與無效死碼；修改相關 tests/docs，保護資料、既有 migration 及寫入安全。普通非聊天 REST/監控查詢不受本決策影響。
靜態檢查：ChatService 除 quickRead 原有精確唯讀路徑外，查詢工具選擇只來自模型請求，無其他後端文字分流、無固定 MCP/RAG 預讀；所有工具 schema 與執行器相符、讀寫邊界、錯誤與上限、來源投影、相似/精確語意、原有 response 契約及前後端編譯。只執行本輪必要靜態/編譯檢查；不做截圖、錄影、逐案例結果表、瀏覽器 E2E、第五階段全面驗收或部署。不虛構已跑模型、效率或答案正確率。
供開發者核對的設計例（非實測，不是後端固定映射）：查當前設備狀態可選 get_equipment_info；查某設備最近一次維修可選 list_maintenance_records；詢問設備手冊可選 RAG；故障分析可能先查警報再查碼定義及文件、必要時查相似案例；不需資料的一般問題可直接回答。缺資料由模型根據真實工具結果補查或詢問。
完成前同步 AGENTS、EXECUTION_CONTRACT、PROJECT_HANDOFF、API、README、IMPLEMENTATION_STATUS、REQUIREMENTS_TRACEABILITY；只提交 feature/frontend-ux-refinement。設計文件發布本身不是已完成程式改版或正式部署。

## 7. 技術依據
Spring AI ChatModel Tool Calling：https://docs.spring.io/spring-ai/reference/api/tools/chatmodel-tool-calling.html
Spring AI MCP Utilities：https://docs.spring.io/spring-ai/reference/api/mcp/mcp-helpers.html
Spring AI Tool Calling：https://docs.spring.io/spring-ai/reference/api/tools.html
以上為官方 API 設計依據，須依本 repo 已鎖定版本與 Gemini 模型實際相容性實作，不代表本專案已實測。

## 8. 本次實作記錄
- 核心程式：c8f34f9（MCP discovery 與精確歷史）、839d1b4（LLM 查詢迴圈）、6cc864d（寫入目標與證據）、d6f89ff（警報及維修案件分頁）、69c7b06（相關舊測試契約同步）。前端未修改；既有 quickRead() 保留。
- CI 47533306447 與 47533480442 已通過前端型別/建置、後端編譯與既有 migration 歷史檢查；後續提交 CI 另查。未執行完整單元測試、真實 Gemini/MCP 查詢、瀏覽器 E2E、正式部署，不宣稱所有自然語言答案正確。
