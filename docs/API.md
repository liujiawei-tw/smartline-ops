# SmartLine-Ops｜API 實作契約（規格，未實測）

以 EXECUTION_CONTRACT §4 與 PROJECT_HANDOFF §11、§14 為準。所有公開 API 同源 /api，JSON camelCase；UUID 為字串，UTC ISO8601，UI Asia/Taipei。以下為固定 DTO 補充，不是已運行 OpenAPI。Lead 先依此建立 DTO 與前端 types；實作後將實際 API schema 與範例補齊。

## 共通

- 分頁 request page=0,size=20,max100；response {items,page,size,totalElements,totalPages}。
- 錯誤 {code,message,requestId,fieldErrors?}；400/401/403/404/409/413/429/503 如主規格。
- auth GET /api/auth/csrf => {token,headerName}；POST /api/auth/login {username,password} => {id,username,role}；GET /api/auth/me 同；logout 204。CSRF token 隨 session 更新。
- EquipmentSummary {id,code,name,lineCode,modelCode,operatingState,alarmLevel,activeAlarmCount,activeAlarmCodes,observedAt,stale}。
- Alarm {id,occurrenceId,equipmentCode,modelCode,code,title,severity,status,raisedAt,clearedAt,acknowledgedAt,incidentId,evidence}。severity WARNING/FAULT；status ACTIVE/CLEARED。
- SourceRef {id,type,title,locator,snippet,documentId?,version?,recordId?,observedAt?}。引用以 server 本輪結果為準；不能以 model 生成的 title 或 locator 冒充來源。

## 監控及模擬

GET /api/lines => {lines:[{id,code,name,equipment:[EquipmentSummary]}],observedAt}。
GET /api/equipment/{code} => EquipmentSummary + {metrics,upstreamEquipmentCode,activeAlarms:[Alarm]}。
GET /api/equipment/{code}/telemetry?minutes=60 => {equipmentCode,items:[{id,sampledAt,metrics}],stale}，minutes 1..60。
GET /api/alarms?status=ACTIVE&lineCode=LINE-A => 分頁 Alarm。
GET /api/monitoring/stream => SSE event snapshot/equipment.updated/alarm.changed/heartbeat，data JSON；初次連線 snapshot，之後 transaction commit 後送；每次 reconnect REST 補正，不依賴 SSE 事件永遠可靠。

POST /api/simulation/commands ADMIN：{command,equipmentCode?,codes?,scenarioId?}。
command START/PAUSE/RAISE_ALARM/CLEAR_ALARM/SCENARIO/RESTORE/RESET。
RAISE/CLEAR 要 equipmentCode 和非空 codes（型號驗證，max5）；SCENARIO 要 S01..S12；RESTORE 可指定設備，未指定恢復全部；RESET 不清歷史。回 {commandId,accepted}，202 僅表示 Node-RED 接受命令，不表示狀態已更新，UI 由 snapshot/SSE 顯示結果。

內部 POST /api/internal/industrial/runs {runId,startedAt}，ACK {runId,accepted}。POST /api/internal/industrial/snapshots {eventId,runId,sequence,observedAt,equipment:[{equipmentCode,operatingState,metrics,activeAlarms:[{code,occurrenceId,raisedAt}]}]}。
以 Execution Contract §4 為準；duplicate event 回成功 ACK {eventId,accepted,duplicate}，stale sequence/retired run 回409，不另設 alarm-events public/internal API。服務密鑰由 HTTP header X-Industrial-Secret，constant-time 比對；不得交到 browser。

## Chat / Speech

POST /api/chat/sessions {equipmentCode?,incidentId?} => {id,title,equipmentCode,incidentId,createdAt,updatedAt}。
GET /api/chat/sessions 分頁；GET /api/chat/sessions/{id}/messages 分頁 {id,role,content,structuredResult,sourceRefs,createdAt}。
POST /api/chat/sessions/{id}/messages {text,equipmentCode?,alarmOccurrenceIds?} => {messageId,sessionId,result,sources,toolTrace,draft?}。
result type ANSWER {type,text}；DIAGNOSIS 依主規格 §11.3；NEEDS_INFO {type,text,missingFields}；DRAFT {type,text,draftId,missingFields}。toolTrace [{name,durationMs,success,sourceIds}]，不得包含 secret。明確設備切換以 request context 更新 session，不把先前型號證據直接套用。
POST /api/speech/transcribe multipart audio,locale? => {text,language,warnings}。10MiB、60秒、同使用者同時1個，不保存音檔。

## Maintenance

POST /api/incidents {equipmentCode,alarmOccurrenceIds,assignedUserId?} => {id,incidentNo,equipmentCode,status,version,alarmOccurrenceIds,causeStatus,confirmedCause,openedAt,resolvedAt,closedAt}。
GET /api/incidents 分頁；PATCH /api/incidents/{id} {version,status?,causeStatus?,confirmedCause?,alarmOccurrenceIds?,assignedUserId?}；驗狀態遷移、角色、版本、同設備告警。
GET /api/maintenance/records 分頁（equipmentCode/incidentId/result/causeStatus 可選）；GET /api/maintenance/records/{id} 回詳細。
POST /api/maintenance/records {equipmentCode,incidentId,alarmOccurrenceIds,causeStatus,confirmedCause?,actionTaken,result,startedAt?,finishedAt?,downtimeMinutes?,notes?,feedback?}，header Idempotency-Key。causeStatus CONFIRMED/UNCONFIRMED；result RESOLVED/PARTIAL/FAILED/UNKNOWN。回 {id,recordNo,incidentId,result,confirmedAt}；操作者由 session 決定。
draft {id,version,state,payload,missingFields,expiresAt}；PATCH /api/maintenance/drafts/{id} {version,payload}（後端欄位 whitelist）；POST .../{id}/confirm {version}，backend 生成並消耗 server confirmation token，回正式 record；DELETE .../{id} 204。
POST /api/diagnosis/feedback {messageId?,recordId?,incidentId?,helpful?,comment?} => {id,confirmedAt}，至少一個合法關聯，server 驗證所有權/權限。

## Knowledge

GET /api/knowledge/documents 分頁，GET .../{id} => {id,logicalDocumentId,title,filename,documentType,modelCode,version,status,createdAt,chunkCount,errorSummary?}。
POST /api/knowledge/documents multipart file,title,documentType,modelCode?,logicalDocumentId?，ADMIN，回202與 documentId/status；相同 logical ID 建新版本，舊 READY 原子切換；GET .../{id}/download 授權附件；POST .../{id}/reindex 202；DELETE .../{id} 204 停用。不得物理刪除有歷史引用的原檔。
MCP 私有端點不反代公開，實際 tools/list/call 與九工具 schema 依主規格；寫入工具不加入 LLM 一般工具集。

## 實作後驗證

Lead 更新可重現 curl/PowerShell 命令、實際 response 與 OpenAPI（若使用不相容的文件套件則不新增，MD 契約即可），並確認 frontend types 一致。任何契約改變須按 EXECUTION_CONTRACT 的決策界線，不得悄悄改欄位。
