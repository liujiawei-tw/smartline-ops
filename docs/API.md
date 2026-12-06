# SmartLine-Ops｜API 實作契約與本機驗證

[返回專案介紹](../README.md) · [文件索引](README.md) · [帳戶與權限摘要](../README.md#使用者帳戶與權限)

> 閱讀順序：先看共通與領域契約，再依日期套用後續增量；歷史本機驗證不代表現行版本已通過。維修正文／原因介面的最新要求依 [現場 UX 改版計畫](ui-ux/FIELD_UX_REDESIGN_PLAN.md)，舊原因相容欄位與歷史資料保留，不再作為新維修的獨立輸入、衍生或確認流程。

## 2026-12-05 LLM 主導 RAG／MCP 查詢改版
保留既有 quickRead() 精確唯讀路徑；其餘自然語言查詢由 Gemini 自主選工具及參數，經 JSON TOOL_CALL 有界迴圈執行真實私有 MCP tools/list/call 或本地 search_knowledge；移除固定預取及一般 Java 文字分類。新增 list_maintenance_records、list_alarm_history、get_maintenance_workflow，擴充 list_maintenance_incidents 分頁/總數/條件，修正相似案例 query 搜尋。原 REST 回覆、寫入授權、正式確認、安全及 UI 不變。僅必要靜態與編譯檢查；未做真實模型及 API 運行驗證。詳細規格：[LLM_DRIVEN_MCP_REDESIGN.md](LLM_DRIVEN_MCP_REDESIGN.md)。


> 現行契約：Fluid Workspace（2026-12-05）。新版前端使用 `SAVE_ATTEMPT`、`SAVE_REPAIR`、`COMPLETE_DELIVERY`；保留舊聊天確認所需相容路徑。正式紀錄的直接 POST 入口已移除；以下較早日期的紀錄屬歷史，不得優先於現行契約。

以 EXECUTION_CONTRACT §4 與 PROJECT_HANDOFF §11、§14 為準。所有公開 API 同源 /api，JSON camelCase；UUID 為字串，UTC ISO8601，UI Asia/Taipei。以下是實作契約與代表性本機驗證紀錄，不是自動生成的 OpenAPI。

## 共通

- 分頁 request page=0,size=20,max100；response {items,page,size,totalElements,totalPages}。
- 錯誤 {code,message,requestId,fieldErrors?}；400/401/403/404/409/413/429/503 如主規格。
- auth GET /api/auth/csrf => {token,headerName}；POST /api/auth/login {username,password} => {id,username,role}；GET /api/auth/me 同；logout 204。CSRF token 隨 session 更新。
- POST /api/auth/password {currentPassword,newPassword} => 204，需登入與 CSRF；核對本人目前密碼後更新 BCrypt 雜湊。新設定密碼為 1–4 個 Unicode 字元，無字母／數字／符號組合限制；既有長密碼仍可登入，重啟不重設帳號。
- EquipmentSummary {id,code,name,lineCode,modelCode,operatingState,alarmLevel,activeAlarmCount,activeAlarmCodes,observedAt,stale}。
- Alarm {id,occurrenceId,equipmentCode,modelCode,code,title,severity,status,raisedAt,clearedAt,acknowledgedAt,incidentId,evidence}。severity WARNING/FAULT；status ACTIVE/CLEARED。
- SourceRef {id,type,title,locator,snippet,documentId?,version?,recordId?,observedAt?}。引用以 server 本輪結果為準；不能以 model 生成的 title 或 locator 冒充來源。

## 使用者管理與登入版本

登入只從 `app_users` 讀取啟用狀態、角色及 BCrypt 密碼，無平台登入密碼 ENV。既有帳號不重設；空資料庫使用主機管理 CLI 建立第一位管理員，沒有公開初始化端點。

- ADMIN：GET `/api/admin/users?page=0&size=20&q=帳號`，回分頁 `{items,page,size,totalElements,totalPages}`，size 1–100。ManagedUser 為 `{id,username,role,enabled,version,createdAt,updatedAt}`，不含密碼或雜湊。
- ADMIN：POST `/api/admin/users` `{username,password,role}` → 201 ManagedUser。帳號為英數字開頭，允許英數／句點／底線／連字號，1–80 字元；建立後不改名。角色限 ADMIN／ENGINEER／OPERATOR。
- ADMIN：PATCH `/api/admin/users/{id}` `{version,role,enabled}` → 200 ManagedUser。管理員不能停用自己或移除自己的管理權限，不允許移除最後一位啟用中的管理員；交易鎖與版號避免競態，過期版號回 409。
- ADMIN：POST `/api/admin/users/{id}/password` `{version,newPassword}` → 200 ManagedUser。本人改密碼須走 `/api/auth/password` 核對目前密碼，不能從管理表單略過驗證。
- 寫入皆需 CSRF，非管理員回 403，匿名回 401。停用不硬刪除帳號或既有關聯。
- 密碼／角色／啟用狀態異動增加 `auth_version`；受保護 API 以 DB 版號核對 session，失效回 401，MCP scope 與 SSE 推送亦檢查。本人改密碼回 204 後需重新登入。
- `user_account_events` 記錄操作者、目標、事件及角色／啟用狀態，不保存明文密碼或雜湊。首次初始化只允許空資料庫，使用 BOOTSTRAP 事件。

## 監控及模擬 API

GET /api/lines => {lines:[{id,code,name,equipment:[EquipmentSummary]}],observedAt}。
GET /api/equipment/{code} => EquipmentSummary + {metrics,upstreamEquipmentCode,activeAlarms:[Alarm]}。
GET /api/equipment/{code}/telemetry?minutes=60 => {equipmentCode,items:[{id,sampledAt,metrics}],stale}，minutes 1..60。
GET /api/alarms?status=ACTIVE&lineCode=LINE-A => 分頁 Alarm。
GET /api/monitoring/stream => SSE event snapshot/equipment.updated/alarm.changed/heartbeat，data JSON；初次連線 snapshot，之後 transaction commit 後送；每次 reconnect REST 補正，不依賴 SSE 事件永遠可靠。

POST /api/simulation/commands ENGINEER／ADMIN：{command,equipmentCode?,codes?,scenarioId?}。
command START/PAUSE/RAISE_ALARM/CLEAR_ALARM/SCENARIO/RESTORE/RESET。
RAISE/CLEAR 要 equipmentCode 和非空 codes（型號驗證，max5）；SCENARIO 要 S01..S12；RESTORE 可指定設備，未指定恢復全部；RESET 不清歷史。回 {commandId,accepted}，202 僅表示 Node-RED 接受命令，不表示狀態已更新，UI 由 snapshot/SSE 顯示結果。

內部 POST /api/internal/industrial/runs {runId,startedAt}，ACK {runId,accepted}。POST /api/internal/industrial/snapshots {eventId,runId,sequence,observedAt,equipment:[{equipmentCode,operatingState,metrics,activeAlarms:[{code,occurrenceId,raisedAt}]}]}。
以 Execution Contract §4 為準；duplicate event 回成功 ACK {eventId,accepted,duplicate}，stale sequence/retired run 回409，不另設 alarm-events public/internal API。服務密鑰由 HTTP header X-Industrial-Secret，constant-time 比對；不得交到 browser。

## Chat / Speech

POST /api/chat/sessions {equipmentCode?,incidentId?} => {id,title,equipmentCode,incidentId,createdAt,updatedAt}。
GET /api/chat/sessions 分頁；GET /api/chat/sessions/{id}/messages 分頁 {id,role,content,structuredResult,sourceRefs,createdAt}。
POST /api/chat/sessions/{id}/messages {text,equipmentCode?,alarmOccurrenceIds?} => {messageId,sessionId,result,sources,toolTrace,draft?}。
result type ANSWER {type,text}；DIAGNOSIS 依主規格 §11.3；NEEDS_INFO {type,text,missingFields}；DRAFT {type,text,draftId,missingFields}。toolTrace [{name,durationMs,success,sourceIds}]，不得包含 secret。明確設備切換以 request context 更新 session，不把先前型號證據直接套用。
WebSocket `/api/speech/live`（登入 session、同源）：雙向傳送 16kHz mono PCM，回傳 interim/final 繁體中文文字；最多60秒，停止後填入可編輯欄位，不保存音檔。

## Maintenance

POST /api/incidents {equipmentCode,alarmOccurrenceIds,assignedUserId?} => {id,incidentNo,equipmentCode,status,version,alarmOccurrenceIds,causeStatus,confirmedCause,openedAt,resolvedAt,closedAt}。
GET /api/incidents 分頁；PATCH /api/incidents/{id} {version,status?,causeStatus?,confirmedCause?,alarmOccurrenceIds?,assignedUserId?}；驗狀態遷移、角色、版本、同設備警報。
GET /api/maintenance/records 分頁（equipmentCode/incidentId/result/causeStatus 可選）；GET /api/maintenance/records/{id} 回詳細。
正式維修紀錄統一經本人草稿及 `/api/maintenance/drafts/{id}/confirm` 建立；舊 `POST /api/maintenance/records` 直接寫入入口已移除。歷史紀錄及 GET 查詢保留。
draft {id,version,state,payload,missingFields,expiresAt}；PATCH /api/maintenance/drafts/{id} {version,payload}（後端欄位 whitelist）；POST .../{id}/confirm {version}，backend 生成並消耗 server confirmation token，回正式 record；DELETE .../{id} 204。
POST /api/diagnosis/feedback {messageId?,recordId?,incidentId?,helpful?,comment?} => {id,confirmedAt}，至少一個合法關聯，server 驗證所有權/權限。

### 現場維修工作台（Flyway V7）

- `GET /api/incidents/{id}` 回事件完整 DTO，新增 `startedAt`（首次進入 IN_REPAIR 時記錄）。`GET /api/incidents/{id}/activities?page=0&size=50` 回分頁時間軸，活動含 `{id,kind,actor,occurredAt,payload}`。
- ENGINEER／ADMIN：`POST /api/incidents/{id}/activities` `{clientEventId,kind,payload}` 新增 `NOTE` 或 `CHECK_RESULT`；相同事件及 clientEventId 重送會回原活動（200），不同內容衝突回 409，首次建立回 201。使用者、時間及事件關聯由伺服器決定。
- ENGINEER／ADMIN：`GET /api/incidents/{id}/workspace-draft` 取回本人工作台草稿（不存在回空內容）；`POST` 建立或取回本人同事件的 PENDING 草稿。payload 預填設備、事件、警報及已有原因／文字紀錄；事件草稿不會覆蓋聊天來源草稿。正式紀錄仍須使用既有 `/api/maintenance/drafts/{id}/confirm` 確認流程。
- V7 只新增 `maintenance_incidents.started_at`、草稿 `origin`、活動時間軸表及索引；migration 為加欄位／新表，保留既有資料。

## Knowledge

GET /api/knowledge/documents 分頁，GET .../{id} => {id,logicalDocumentId,title,filename,documentType,modelCode,version,status,createdAt,chunkCount,errorSummary?}。
POST /api/knowledge/documents multipart file,title,documentType,modelCode?,logicalDocumentId?，ADMIN，回202與 documentId/status；相同 logical ID 建新版本，舊 READY 原子切換；GET .../{id}/download 授權附件；POST .../{id}/reindex 202；DELETE .../{id} 204 停用。不得物理刪除有歷史引用的原檔。
MCP 私有端點不反代公開，實際 tools/list/call 保留主規格工具，另依使用者維修查詢需求增加下列能力；寫入工具不加入 LLM 一般工具集。

- `get_maintenance_incident(incidentId)`：接受 UUID 或事件編號（如 INC-0001），回 data 單一事件，含設備、狀態與關聯警報。
- `get_maintenance_record(recordId)`：接受 UUID 或紀錄編號（如 MR-0001），回 data={records:[...]}，含事件／設備、原因確認狀態、行為、結果、時間及關聯警報。
- `list_maintenance_incidents(equipmentCode?,limit?)`：limit 1–5，回 data={incidents:[...]}，供查詢與草稿關聯候選；不得由模型猜測選定事件。
- 業務編號採不區分大小寫的精確綁定查詢。查無資料回空資料與 warnings，不生成不存在的來源。事件來源為 incident:UUID／MAINTENANCE_INCIDENT，紀錄來源為 record:UUID／MAINTENANCE_RECORD。
- 聊天由 LLM 自主辨識 INC／MR 編號或明確標示的事件／紀錄 UUID 並請求相應 MCP 精確取證；設備無有效警報時仍可查歷史。草稿設備及已選事件由後端帶入；尚未選定時在預覽選擇或明確建立事件，確認前先 PATCH 儲存最新欄位與版本。

## 自然語言操作與私有 MCP 寫入（2026-12-03）

- Chat 使用 `gemini-3.8-flash` 結構化輸出；即時 Speech 使用 `gemini-3.5-transcribe-live`，`languageCodes: ["zh-TW"]` 並以繁體中文指令約束輸出。Chat response schema 將回覆限制為 `ANSWER`、`DIAGNOSIS`、`NEEDS_INFO` 或 `COMMAND`，命令再帶 operation、speechAct、當輪 evidenceQuote 及欄位。此為模型候選判斷，不是授權憑證。
- 後端比對 evidenceQuote 與當輪原文，驗證使用者角色、設備／案件上下文、案件歧義、欄位型別與合法狀態轉移；模型提供的 UUID、使用者角色、MCP scope、確認 token 不作為授權依據。寫入工具不放入 LLM 可呼叫工具清單。
- 私有 MCP 新增 `create_maintenance_incident`、`save_maintenance_draft`、`update_maintenance_incident_status`、`preview_alarm_clear`、`confirm_alarm_clear`。呼叫端先通過 ChatService 語意及領域檢查，再簽發綁定使用者／工具／業務參數的短效一次性 grant；MCP tool 消耗 grant 後以已驗證身分呼叫共用業務服務。
- `save_maintenance_draft` 以本人 + incident 綁定同一筆未逾期草稿，可跨聊天 session 延續；沒有 incident 時依 session 範圍保存。每次更新合併未提及欄位、增加版本並延長草稿期限；已結案 incident 不可修改。正式維修紀錄仍需原有 server confirmation token，並維持冪等。
- `preview_alarm_clear` 只列出目前作用中的警報 occurrence；`confirm_alarm_clear` 只接受同一預覽保存的 occurrence，執行前再檢查狀態，避免解除後重發的新警報被舊確認清掉。結案與清除警報是分開操作，結案不會自動送解除命令。

## 本機驗證紀錄（2026-12-02）

- 以下為 2026-12-02 V2 歷史驗證紀錄；當時使用的 VIEWER 角色已由 V3 遷移為 OPERATOR，不能用來代表目前前端流程驗收。
- 未登入 `GET /api/auth/me` 回 `401`；既有管理者 session 登入及管理 API 使用 CSRF session。
- 管理者呼叫 S02 命令回 accepted；CV-001 後續快照有 3 個 active alarms。`RESTORE` 回 accepted，後續快照 active alarms 歸零。
- S02 清除單一 `CV-E007` 後其餘兩碼保留；industrial 暫停 18 秒期間 CV-001 回 `OFFLINE`/stale 並保留警報，服務重連後 full snapshot 修復為最新狀態。
- 已完成代表性的 Gemini RAG/MCP 聊天、無設備聊天、768 維文件 embedding 與 Gemini audio transcription 真實本機呼叫；30 READY 文件與 429 chunks 已入本機 DB。
- Spring 工業命令 client 明確使用 `SimpleClientHttpRequestFactory`，避免 JDK HTTP parser 與 Node-RED 的回應相容問題；未登入 API 回 401、已登入但角色不足仍回 403。
- 這些結果是本機合成資料驗證，不代表正式部署或使用者瀏覽器核心流程驗收。完整 E01–E20 與 gold 30 題品質評估未執行。

任何 API 契約改變須按 EXECUTION_CONTRACT 的決策界線記錄，不得悄悄改欄位。

## 維修工作流 V3（2026-12-03；取代上方 V7 與自然語言操作中的舊維修操作契約）

角色限 ADMIN、ENGINEER、OPERATOR。V10 將所有既有 VIEWER 帳號原位改為 OPERATOR，保留帳號 UUID、使用者名稱、密碼雜湊、啟用狀態與既有外鍵／歷史；auth_version 遞增，舊 session 需重新登入。禁止建立或設定 VIEWER。

- OPERATOR：`POST /api/maintenance/requests` `{equipmentCode,description?,clientRequestId,incidentId?}` 建立報修或追加至明確事件；回 `201` 新事件或 `200` 已有事件。重送相同請求安全回原結果。遇多筆未結案事件回 `409 {code:"AMBIGUOUS_INCIDENT",candidateIncidents:[...]}`，由使用者選擇，不猜測。設備無作用中警報時需提供描述。操作員可 `GET /api/incidents/{id}/workflow` 查進度，不能建立草稿、保存正式紀錄、改狀態或控制設備。`GET /api/incidents?mine=true` 以本人報修活動 actor 篩選。
- 若單一未結案事件有尚未關聯的新作用中 occurrence，未帶 `incidentId` 的報修／接手請求回 `409 {code:"ALARM_ASSOCIATION_REQUIRED",candidateIncidents:[...],newActiveAlarms:[{occurrenceId,code,title,severity,raisedAt}]}`。UI 必須先列出新警報；使用者明確確認整批關聯到選定事件後，才帶 `incidentId` 重送。`incidentId` 表達選案及關聯確認，不支援隱藏關聯或部分清除範圍。
- ENGINEER／ADMIN：`POST /api/maintenance/requests/accept` `{equipmentCode,clientRequestId,incidentId?}` 從設備一次接手；`POST /api/incidents/{id}/accept` `{version,clientRequestId}` 接手指定事件。接手內部可由 OPEN 經 DIAGNOSING 直接進 IN_REPAIR，不要求逐步點選後端狀態。
- 所有登入角色可 `GET /api/incidents/{id}/workflow`。回應包含 `incident,displayStatus,equipment,linkedAlarms,newActiveAlarms,activeAlarms,latestRecord,delivery,allowedActions,blockers,nextAction,updatedAt`。`allowedActions` 是呈現可用操作的領域依據；待設備命令確認的控制回執會顯示 `CONTROL_PENDING` 並阻止重送／交付。最後已知監控狀態附 freshness，不可當成新快照。
- ENGINEER／ADMIN 工作台在 `IN_REPAIR` 使用 `GET|POST /api/incidents/{id}/workspace-draft` 與 `POST /api/maintenance/drafts/{id}/confirm`。草稿依最新正式紀錄後的 NOTE、CHECK_RESULT、REPORT_REQUESTED 預填；結果初值 UNKNOWN。確認請求支援 `{version,intent:"SAVE_ATTEMPT"|"SAVE_REPAIR"|"COMPLETE_DELIVERY",clientRequestId,incidentVersion,finalReportAcknowledged,deliveryConfirmation?,confirmStart?}`；完整報告確認一次即可保存。UNKNOWN／PARTIAL／FAILED 可保存後繼續處理；RESOLVED 最新紀錄才將事件推至等待交付。正式紀錄是每次實際維修的歷史，不覆寫舊紀錄；已存在最新 RESOLVED 紀錄時不另建空白草稿。
- ENGINEER／ADMIN：`POST /api/incidents/{id}/alarm-clear/preview` `{occurrenceIds:[UUID],clientRequestId}` 回含 `previewId` 及有效時間的伺服器預覽；`POST /api/incidents/{id}/alarm-clear/confirm` `{previewId,clientRequestId}` 僅能確認同一使用者、同一事件、同一最新監控 run/警報 occurrence 的有效預覽。命令 accepted 不是設備已完成，回 `pending` 直到後續快照觀察。`POST /api/incidents/{id}/restore-operation` `{clientRequestId,confirmed:true}` 要求事件已有最新 RESOLVED 維修紀錄、零作用中警報、狀態 STOPPED 與新鮮快照；恢復也要等新快照觀察，不會自動結案。
- ENGINEER／ADMIN：`POST /api/incidents/{id}/resume-repair` `{version,clientRequestId}` 明確恢復已解決事件維修，保留原正式紀錄並開始新一輪處理。直接 PATCH、Chat 或 MCP 不可繞過此操作把事件設為 RESOLVED／CLOSED。
- ENGINEER／ADMIN：`POST /api/incidents/{id}/complete-delivery` `{recordId,version,clientRequestId,deliveryConfirmation:{confirmed:true}}` 只有最新正式紀錄為 RESOLVED、設備快照新鮮、零作用中警報、設備 RUNNING、控制回執已觀察且使用者明確確認時才結案。正式報告保存和設備交付可分開完成；沒有條件時先保存成果，稍後再交付。
- 報修事件狀態仍為 OPEN／DIAGNOSING／IN_REPAIR／RESOLVED／CLOSED；不新增狀態機資料表。`REPORT_REQUESTED`、`DELIVERY_VERIFIED`、`CONTROL_ACTION` 記錄沿用 maintenance_activity，支援稽核及冪等。


## 2026-12-02 自然語言維修操作

使用者最新授權：明確自然語言指令即為確認，無需再次點表單。報修單（maintenance_incidents）追蹤案件狀態，正式維修紀錄（maintenance_records）記載一次實際處理，草稿僅為待提交紀錄。

- `GET /api/chat/sessions/{id}/draft`：本人會話最新尚未到期 PENDING 草稿；沒有時回空內容，前端正規化為 null。重新進入對話自動取回。
- 聊天支援新增報修、查看／修改草稿、直接確認正式紀錄及更新事件狀態。只有工程師／管理員能寫入；疑問、否定、假設不授權寫入；事件歧義詢問業務編號。事件及草稿 ID 由後端解析，不採模型猜測。
- 明確新增正式紀錄會使用現有草稿，沒有適合事件且無歧義時建立報修單；缺資料時保留草稿並提示。直接確認仍透過私有 MCP 寫入及 server-only token。
- 「問題已排除」可更新 RESOLVED；明確要求結案且描述排除／恢復狀況才能 CLOSED。依原有狀態順序在同一交易前進，已結案不修改。警報不自動清除。
- 語音仍先轉寫並讓使用者檢查後送出，之後和文字共用上述流程。


## 警報診斷對話（2026-12-02）

`POST /api/chat/sessions` 新增可選 `alarmOccurrenceIds`（最多 30 個非空 UUID），搭配 `equipmentCode` 使用。後端驗證警報屬於該設備且仍 ACTIVE，再依「本人 + 去重排序後的 occurrence 集合」取得或建立對話；順序不影響結果，並行點擊不重複建立。警報解除後重發會有新 occurrence，故建立新對話。多警報入口以完整選取集合為單位，集合改變時建立另一段對話。未傳警報時仍為一般建立新對話；獨立助手入口保留最近對話導覽。既有對話不反推警報關聯，首次使用新版診斷會建立事件專屬對話。


## 自然語言維修語意契約（2026-12-03）

`POST /api/chat/sessions/{id}/messages` 外部輸入不變。內部同一次 Gemini 結構化推論同時辨識操作、REQUEST／CONFIRM／REPORT／NONE 語意、原句依據及欄位；移除以「建立／修改／結案」關鍵字和問號決定能否操作的規則。字間空白與 Unicode 正規化僅輔助理解，保存的原訊息不變；不確定的語音錯字保留歧義並針對性澄清。

目前設備、已選案件、本人有效草稿、近期對話與已確認恢復證據供模型承接「這台／這張／好」。已有案件的維修進度回報可保存或修改同一份草稿；正式紀錄仍須本輪請求或確認。模型不能提供操作 token 或自行選用案件 UUID；後端驗證本輪原句、操作 enum、設備、案件、權限及領域資料，再使用原 MCP 確認流程。

結案可沿用同一案件前輪 USER 的恢復描述或已排除案件最後一筆正式 RESOLVED 紀錄，不能使用 ASSISTANT 推測或其他案件紀錄；本輪仍須要求結案。報修與維修結果不會自動清除設備警報。自然語言回歸腳本 `scripts/validate/natural-maintenance-flow.py` 需要 Python bcrypt；建立獨立測試工程師、保留測試資料並在 finally 停用帳號，不需現有帳號密碼。

工作台補充：無本人草稿時 `GET /api/incidents/{id}/workspace-draft` 回 204。`POST /api/incidents/{id}/workspace-report`（ENGINEER/ADMIN、CSRF）必須提供 `{actionTaken}`，僅整理當前正文，回 `{actionTaken,suggestedCause}` 候選；不寫入正式紀錄。

### 恢復運轉 MCP 與永久刪除帳號（2026-12-03）

- ENGINEER/ADMIN：`POST /api/incidents/{id}/restore-operation`，CSRF，設備由事件決定；人工確認後私有 MCP `restore_equipment_operation` 使用參數綁定、120 秒單次授權。設備仍有警報則拒絕，工業 RESTORE 用 expectedOccurrences={} 防止新警報競態；不自動結案。回 `{accepted,tool,data}`。
- ADMIN：`DELETE /api/admin/users/{id}`，JSON `{version,usernameConfirmation}`，成功204。拒絕刪除自己、最後啟用管理員、版本或名稱不符。原 session/scope 即時失效。V8 保留歷史資料、刪除身分快照、原始引用與 DELETE 稽核，移除登入帳號及其密碼雜湊。
- 查核：助手警報解除為 `preview_alarm_clear` → `confirm_alarm_clear` 真實 Streamable HTTP MCP；模擬控制頁既有 `/api/simulation/commands` 是直接受權 REST 工業控制。

## 維修流程精修（2026-12-03）

- `GET /api/incidents` 擴充 `statusGroup`、`q` 與排序查詢，回傳精確分頁；`GET /api/incidents/summary-counts` 以資料庫計算 `{active,pendingClose,closed}`。`GET /api/maintenance/resolve?incident=...` 或 `?record=...` 將使用者輸入的事件／紀錄編號解析為 UUID，兩者只能擇一。
- 事件詳情包含更新時間、設備與指派人；活動時間軸可用 `order=desc` 載入最新頁，`GET /api/incidents/{id}/alarms` 回真實關聯警報；紀錄列表支援 `q`，詳情包含確認人與關聯警報。
- 本人同事件的 workspace draft 依 canonical 草稿取得；`GET /api/maintenance/drafts/{id}`、`GET .../{id}/confirmation` 可恢復正式紀錄提交狀態。草稿 PATCH 支援 `acknowledgements`，人員必須明確選擇結果及原因狀態。`POST .../{id}/confirm` 增加可選 `confirmStart`，與聊天共用可恢復、冪等確認流程；事件不會自動結案。
- `POST /api/maintenance/drafts/{id}/bind-incident` 接受 `{version,incidentId}`；只允許本人、待確認且未過期草稿，核對設備、事件未結案及 canonical 衝突後，回傳綁定草稿。
- `GET /api/maintenance/drafts/{id}/alternates` 回本人可比較舊草稿；`POST .../{id}/reconcile` 接受 `{version,alternateDraftId,alternateVersion,payload,acknowledgements}`，以雙版本核對避免覆蓋；已有正式紀錄的舊草稿不得合併。
- `POST /api/incidents/{id}/workspace-report` 請求 `{actionTaken}`，使用目前工程師正文作為唯一整理來源；回 `{actionTaken,suggestedCause}`。`suggestedCause` 保留為整理 API 的候選相容欄位，不作為獨立原因來源；正式原因由目前 `actionTaken` 推導。已移除舊的無正文整理路徑。
- `V9__canonical_maintenance_drafts.sql` 新增 canonical 與欄位明確確認旗標及索引，保留既有草稿 payload／歷史；部分已建立正式紀錄的草稿保留為恢復目標。


## 2026-12-04 新警報核對（待本機驗證）
POST /api/incidents/{id}/review-new-alarms：ENGINEER/ADMIN；{version,clientRequestId,occurrenceIds}，交易內核對完整新發 occurrence、關聯並接手／續修，保留舊 MR；範圍或版本不一致需重新核對，不解除警報、不自動復機。工作台以既有 statusGroup=ACTIVE/PENDING_CLOSE 的分頁取得未結案清單。

- 既有事件追加報修／觀察只記錄 REPORT_REQUESTED 與當時警報證據；不隱式關聯新 occurrence。工程師使用 review-new-alarms。多候選仍回 AMBIGUOUS_INCIDENT，耐久待核對回報尚待實作。設備接手先解析現有案件，若已處理中或待交付直接回 workflow，不新增重複報修活動。

- GET /api/incidents/{id}/workspace-report-sources：ENGINEER/ADMIN；只回本輪尚未形成正式紀錄的 NOTE/CHECK_RESULT。現場報修觀察仍保留於活動，不納入 AI 實際處理正文。編輯器不再等待完整歷史分頁。

- GET /api/chat/sessions/{id}/messages 增加選用 order=desc（預設 asc 保持相容）；頁面以最新訊息優先讀取，畫面依時間正序呈現，仍由後端驗證 session owner。

- 多候選報修：POST /api/maintenance/requests 可回 HTTP 202（incident=null、pendingReportId），原始回報耐久保存。GET /api/maintenance/pending-reports 對 OPERATOR 僅本人，工程角色取得未歸屬回報及最新候選；POST .../{id}/resolve {incidentId,version} 僅工程角色，交易內保留原回報者及時間、建立唯一 REPORT_REQUESTED 並記錄歸屬人，重送不重複寫入。

- POST /api/incidents/{id}/split-new-alarms：工程角色，{version,clientRequestId,occurrenceIds,expectedNewOccurrenceIds,targetIncidentId?,targetVersion?}，交易內核對完整未歸屬集合及選定子集，建立或轉入同設備合法事件；保留原案與 MR、雙向稽核。其他案件已歸屬的警報不再誤列未核對；控制只選本案 occurrence，整台設備的 pending、有效監控、所有警報清空、復機及交付 gate 保留。

- SSE equipment.updated 帶 equipmentCodes，alarm.changed 只於 active 集合變更發送；maintenance.changed 每三秒由已提交案件/活動與待核對回報摘要偵測，僅發設備代碼，不含私有內容。前端依種類更新、節流，斷線與低頻對帳保留。Heartbeat 不更新真實監控 freshness。


### AI 快速查詢與工作紀錄候選
- 明確完整匹配的設備狀態／已綁定案件進度查詢可跳過 Gemini 與知識庫，直接讀 MCP／共用 workflow；其他語意保留原推論流程。設備 MCP 詳情具 activeAlarms 時重用證據。
- Chat 結果可含 `workNoteCandidate:{incidentId,text}`；僅已綁定案件之工程角色明確工作紀錄意圖可產生候選。人工核對後走既有活動 NOTE API，以訊息 UUID 作 clientEventId，禁止模型直接保存、結案或控制。

- 無候選案件的待核對回報，可送 `POST /api/maintenance/pending-reports/{id}/resolve`，body `{"createNew":true}`；交易內確認同設備沒有未結案事件，建立案件與歸屬活動。若有新候選則 409 重整。

### Fluid Workspace 確認語意（2026-12-05）

- `SAVE_ATTEMPT`：本次未排除、部分完成或待確認；保留正式 MR，案件可續修。
- `SAVE_REPAIR`：保存已排除成果，交付條件尚未完成時維持待交付。
- `COMPLETE_DELIVERY`：確認成果並交付，須符合後端最新有效快照、RUNNING、零作用中警報與明確人工確認。已有最新 RESOLVED 正式紀錄時，使用既有 `/api/incidents/{id}/complete-delivery` 核對交付，不重建空報告。
- `SAVE_REPORT` 與 `SAVE_AND_COMPLETE` 仍由後端相容解析供舊確認路徑使用，不是新版工作區的主契約。AI 整理請求必須含當前 `actionTaken`，不接受無正文舊生成流程。候選原因不是已確認事實。正式資料寫入仍經權限、版本、冪等與領域條件檢查；GET 正式紀錄與既有 `INPUT_FORM` 歷史資料不刪除。

### 知識文件完整搜尋（Fluid Workspace）
`GET /api/knowledge/documents?page=0&size=100&q=...&documentType=...`：選用 q（文件標題、檔名、型號，不區分大小寫的字串包含）及 documentType（類型精確比對），空值不篩選。資料與總數使用同一資料庫條件，原本無篩選的 GET 仍相容；權限及原始文件保留規則不變。

### 草稿工作來源（實作稽核修正）
草稿 payload 的 `sourceActivityIds` 是已帶入或人工核對的來源 ID，僅供同一草稿追蹤，不是正式根因或結果確認。既有未追蹤草稿顯示待核對來源；正式確認前再次取得本輪來源，不重新覆蓋已整理正文。正文上限統一為 10000 字，補充紀錄為 4000 字，原始工作紀錄不刪除。聊天草稿保存不再提前寫入正式案件根因。

### 報修來源與正式成果確認補充
- `GET /api/incidents/{id}/report-origin`：查詢最早報修活動；無來源為 204，前端與查詢失敗分開呈現。
- 正式 MR 保存時核對草稿所列未消耗工作來源，已建立 MR 的草稿只能續作未完成提交。合併交付須帶已核對的 `incidentVersion`，並使用本次 MR 與待交付狀態轉換的版本，若中途變更須重新核對，不得以最新版本替代。


### 第五階段增量：草稿確認與知識文件版本
- 私有 MCP `save_maintenance_draft` 新增選用 `expectedDraftId`、`expectedVersion` 參數。目前 ChatService 簽發的寫入授權包含模型實際讀取的草稿版本（-1 代表原先無待提交草稿），資料庫交易內核對。
- 正式確認 token 綁案件版本（首次確認流程）及 300 秒期限，僅存雜湊；已保存正式紀錄的續作可重新簽發，舊未完成 token 不沿用。
- 知識文件 summary 新增 `currentVersion` boolean，須與 READY 一起判定現行可檢索。multipart 上傳可帶既有 `logicalDocumentId` 建立新版本，未知系列拒絕；已停用文件不可重建，較舊索引完成不得覆蓋較新 READY current。
- 本輪上述變更為靜態實作；真實 MCP、文件索引及現有測試尚未執行。具體缺口見 ACCEPTANCE_REPORT.md。

## 第五階段續作與控制回執補充
- GET /api/incidents/{id}/unavailable-owner-submission：工程角色取得原草稿確認者不可用且未完成的既有 MR 摘要（無符合項目時 null），不傳回他人草稿。
- POST /api/incidents/{id}/unavailable-owner-submission/{recordId}：明確續作指定既有 MR，後端再次核對帳號狀態、案件/紀錄、剩餘步驟與權限。保留原內容、原作者；新增 SUBMISSION_RECOVERED 稽核。不直接交付結案。
- MCP confirm_alarm_clear：以伺服器保存的完整警報 preview 作為確認參數，包含 previewId、previewedAt、snapshotRunId、equipmentBaselineOccurrenceIds 及 alarms；由 grant 綁定，逾時/變更須重預覽。回傳共同控制回執，不把送出等同設備實際生效。V15 保留無案件回執並與案件控制共同阻擋同設備未終結操作。
- 新增 V15、V16，尚未執行；以上為程式契約，並非已實測通過。控制 reservation 途中中斷與未知終態、MR 續作時的版本競態仍需閉合（驗收報告 O07/O08）。

## 第三輪控制終態與正式成果續作
- 私有工業 POST /dashboard/industrial/commands 新增 RECONCILE_CONTROL（只接受 command、commandId，沿用內部密鑰）。回傳 commandId、outcome（APPLIED／SEALED）、runId、sequence，觸發後續快照。APPLIED 代表命令及模擬狀態已持久化；SEALED 阻止遲到的同 ID 命令，歷史未記錄者仍不可推定未執行。原命令重送同 ID 同參數只重用受理結果；異參數或封存 ID 拒絕。
- 後端回執終態取得後，只有 current run 的同 run 且更新 sequence 的有效快照可收束；APPLIED 且狀態符合才 OBSERVED。無法核對則仍 PENDING；不自動重送控制命令。舊工業端不支援此協定會保持 PENDING，需同步升級。
- MR 已建立但案件或新工作來源變更時，保存 MR、回饋及 SUBMISSION_RECOVERED／REVIEW_REQUIRED，事件維持 IN_REPAIR；confirmation.phase COMPLETE 只表示該筆 MR 的提交步驟已收束，不代表案件已排除或結案。用 incidentStatus 和 message 判斷後續工作，另建新一輪成果。RESOLVED 後出現尚未核對的工作來源時，交付拒絕。
- 本輪未驗真實工業端、未執行 migration 或建置，以上為原始碼契約。

## 第四輪契約補充

- GET workspace-report-sources 與草稿預填及提交使用同一非空本輪來源集合，含 REPORT_REQUESTED；其文字屬現場觀察／補充，不是實際維修正文。
- 草稿選填 startedAt/finishedAt 為 ISO 時間、downtimeMinutes 為非負 int，兩起訖皆有且停機分鐘有值時需符合完整分鐘差值。feedback helpful/comment 使用既有欄位，確認及續作僅保存原確認內容；不相關回饋不代替本次草稿回饋。
- 草稿 token 為服務端不透明一次性授權，綁帳號權限版本；舊格式需重新取得。MCP scope/grant 加強不可變帳號 ID 綁定，外部 API 不變。
- 文件上傳登記成功後，索引排程拒絕保留檔案並記錄可重試狀態；檢索僅使用相同 embedding model/dimensions；未完成的索引可在後端重啟後恢復排程。

## 第五輪控制與文件版本契約

- 私有 MCP restore_equipment_operation 參數改為 incidentId、equipmentCode、clientRequestId、userScope、writeGrant。授權綁定前三者，驗證事件設備一致後走共用 MaintenanceControlService.restore。工作台 REST 端點不變；舊私有工具參數不得沿用。
- 命令預留階段重新核對案件、快照及警報；缺乏 run 證據的舊警報預覽需重新取得。工業受理回覆須含相符 commandId。
- 歷史 READY 文件重新索引不自動提升為目前檢索版本；INACTIVE 不索引；已 READY 的重建失敗保留 READY 及原索引。以上為程式契約，尚未實測。

## 2026-12-05 原因衍生契約

故障原因與已核實原因皆由目前「實際維修內容」自動擷取，僅唯讀顯示；不得另設輸入、語音欄位或原因確認按鈕。修改正文即更新原因；無明確證據時保留尚未確認，不要求為此補填。擷取採保守文字規則，非任意自然語言均能辨識；不得以 AI 推測、歷史根因或設備恢復結果冒充已核實原因。人工在最終儲存時核對整份成果。既有正式紀錄不回寫。

`MaintenanceService` 在草稿建立、修改及合併時以 `ReportCause.normalize` 重新推導 `causeStatus`、`confirmedCause`。兩欄保留供 DTO、查詢及正式 MR 資料相容，不接受其覆蓋正文。正式確認前檢查舊草稿原因與正文一致，若不一致回 CONFLICT，重新開啟並同步草稿後核對。原因不再要求額外 acknowledgement；原有正式確認、版本與冪等契約仍有效。前後端須同步更新。實際提交閉環尚待驗收。
