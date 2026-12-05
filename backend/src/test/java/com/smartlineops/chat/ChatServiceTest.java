package com.smartlineops.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.auth.DatabaseUserDetails;
import com.smartlineops.knowledge.KnowledgeService;
import com.smartlineops.maintenance.MaintenanceService;
import com.smartlineops.maintenance.MaintenanceConfirmationService;
import com.smartlineops.maintenance.MaintenanceWorkflowService;
import com.smartlineops.mcp.McpProtocolClient;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

class ChatServiceTest {
    @Test
    void structuredResponseAcceptsOperatorWorkflowAndReportRequestContract() {
        ObjectMapper mapper = new ObjectMapper();
        for (String operation : List.of("REPORT_REQUEST")) {
            var parsed = mapper.readTree("""
                    {"type":"COMMAND","command":{"operation":"%s","speechAct":"REQUEST",
                    "evidenceQuote":"請查看報修進度","payload":{"description":"相機狀態異常"}}}
                    """.formatted(operation));
            assertThat((Boolean) ReflectionTestUtils.invokeMethod(service, "validStructuredResponse", parsed)).isTrue();
        }
    }

    @Test
    void modelCannotForgeAlarmClearPreview() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"ANSWER\",\"text\":\"查詢完成\",\"alarmClearPreview\":{\"equipmentCode\":\"CV-001\"}}");
        var reply = service.send(sessionId, new ChatService.ChatMessageCreate("查詢設備", null, null), auth);
        assertThat(reply.result()).doesNotContainKey("alarmClearPreview");
    }

    @Test
    void alarmClearIntentUsesScopedMcpPreviewAndConfirmationWithoutPreviewCannotWrite() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"PREVIEW_ALARM_CLEAR","speechAct":"REQUEST","evidenceQuote":"請解除","alarmCodes":["CV-E003"]}}
                """);
        var preview = service.send(sessionId,new ChatService.ChatMessageCreate("請解除 CV-001 的 CV-E003 警報",null,null),auth);
        assertThat(preview.result()).containsKey("alarmClearPreview");
        verify(mcp).call(eq("scope"),eq("preview_alarm_clear"),argThat(args ->
                "CV-001".equals(args.get("equipmentCode"))
                        && args.get("alarmCodes").equals(List.of("CV-E003"))
                        && args.containsKey("writeGrant")));

        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"CONFIRM_ALARM_CLEAR","speechAct":"CONFIRM","evidenceQuote":"好"}}
                """);
        var unconfirmed = service.send(sessionId,new ChatService.ChatMessageCreate("好",null,null),auth);
        assertThat(unconfirmed.result()).containsEntry("type","NEEDS_INFO");
        verify(mcp,never()).call(eq("scope"),eq("confirm_alarm_clear"),anyMap());
    }
    final UUID sessionId = UUID.randomUUID();
    final UUID incidentId = UUID.randomUUID();
    final UUID recordId = UUID.randomUUID();
    final UUID draftId = UUID.randomUUID();
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final McpProtocolClient mcp = mock(McpProtocolClient.class);
    final MaintenanceService maintenance = mock(MaintenanceService.class);
    final MaintenanceConfirmationService confirmation = mock(MaintenanceConfirmationService.class);
    final MaintenanceWorkflowService workflow = mock(MaintenanceWorkflowService.class);
    final ChatModel model = mock(ChatModel.class, RETURNS_DEEP_STUBS);
    final ObjectProvider<ChatModel> provider = mock(ObjectProvider.class);
    final McpUserScopeRegistry scopes = mock(McpUserScopeRegistry.class);
    final KnowledgeService knowledge = mock(KnowledgeService.class);
    final UUID userId = UUID.randomUUID();
    final DatabaseUserDetails principal = new DatabaseUserDetails(userId, "engineer", "hash", "ENGINEER", true, 0L);
    final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    ChatService service;
    boolean selectedIncident;
    int presentedDraftVersion = 2;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        service = new ChatService(jdbc, new ObjectMapper(), provider, mcp, scopes, knowledge, maintenance, confirmation, workflow, null);
        when(provider.getIfAvailable()).thenReturn(model);
        when(scopes.issue(auth)).thenReturn("scope");
        when(mcp.listToolDefinitions("scope")).thenReturn(List.of(
                definition("get_maintenance_record","recordId"),
                definition("get_maintenance_incident","incidentId"),
                definition("get_equipment_info","equipmentCode"),
                definition("get_maintenance_telemetry","equipmentCode")));

        when(scopes.issueWriteGrant(eq("scope"),eq(auth),anyString(),anyMap())).thenReturn("server-write-grant");
        when(maintenance.listIncidents(anyInt(),anyInt(),anyString())).thenReturn(new ApiDtos.PageResponse<>(List.of(),0,100,0,0));
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), any(Object[].class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains("FROM app_users WHERE id=? AND username=?")) return userId;
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(true, false);
            when(rs.getObject(anyInt(), eq(UUID.class))).thenReturn(UUID.randomUUID());
            when(rs.getString("title")).thenReturn("新對話");
            when(rs.getString("equipment_code")).thenReturn("CV-001");
            if (sql.contains("structured_result->>'draftVersion'")) {
                when(rs.getString("draft_id")).thenReturn(draftId.toString());
                when(rs.getString("draft_version")).thenReturn(Integer.toString(presentedDraftVersion));
            }
            when(rs.getObject("incident_id", UUID.class)).thenReturn(selectedIncident ? incidentId : null);
            return ((ResultSetExtractor<?>) invocation.getArgument(1)).extractData(rs);
        });
        when(mcp.call(eq("scope"), anyString(), anyMap())).thenAnswer(invocation -> {
            String tool = invocation.getArgument(1);
            Map<String,Object> arguments = invocation.getArgument(2);
            Object data = switch (tool) {
                case "get_equipment_info" -> Map.of("equipment", Map.of("modelCode", "CV-A100"));
                case "get_maintenance_incident" -> Map.of("id", incidentId.toString(), "incident_no", "INC-0001", "equipment_code", "CV-001", "records", List.of());
                case "get_maintenance_record", "find_similar_maintenance_records" -> Map.of("records", List.of(Map.of(
                        "id", recordId.toString(), "record_no", "MR-0001", "equipment_code", "CV-001", "action_taken", "清除異物")));
                case "list_maintenance_incidents" -> Map.of("incidents", List.of());
                case "get_equipment_telemetry" -> Map.of("items", List.of());
                case "create_maintenance_incident" -> new ApiDtos.IncidentResponse(incidentId,"INC-NEW","CV-001","OPEN",0,List.of(),"UNCONFIRMED",null,java.time.Instant.now(),null,null,null);
                case "update_maintenance_incident_status" -> new ApiDtos.IncidentResponse(incidentId,"INC-0001","CV-001",
                        arguments.get("status").toString(),4,List.of(),"UNCONFIRMED",null,java.time.Instant.now(),java.time.Instant.now(),
                        "CLOSED".equals(arguments.get("status")) ? java.time.Instant.now() : null, null);
                case "save_maintenance_draft" -> {
                    Map<String,Object> patch = new ObjectMapper().convertValue(arguments.get("payload"), new tools.jackson.core.type.TypeReference<>() {});
                    UUID currentSession = UUID.fromString(arguments.get("sessionId").toString());
                    ApiDtos.MaintenanceDraftResponse existing = maintenance.sessionDraft(currentSession,auth);
                    // 模擬 MCP 共用服務對既有草稿進行欄位合併，而非把變更欄位當完整回傳。
                    Map<String,Object> payload = new java.util.LinkedHashMap<>();
                    if (existing != null) payload.putAll(existing.payload());
                    payload.putAll(patch);
                    List<String> missing = new java.util.ArrayList<>();
                    if (payload.get("incidentId") == null) missing.add("incidentId");
                    if (payload.get("actionTaken") == null || payload.get("actionTaken").toString().isBlank()) missing.add("actionTaken");
                    yield new ApiDtos.MaintenanceDraftResponse(existing == null ? draftId : existing.id(),
                            existing == null ? 0 : existing.version() + 1,"PENDING",payload,missing,java.time.Instant.now().plusSeconds(1800));
                }
                case "preview_alarm_clear" -> Map.of("equipmentCode","CV-001","alarms",List.of(),"previewedAt",java.time.Instant.now().toString());
                case "confirm_alarm_clear" -> Map.of("commandId",UUID.randomUUID().toString(),"accepted",true);
                default -> List.of();
            };
            return new McpProtocolClient.ToolCallResult(Map.of("data", data, "sourceRefs", List.of()), false, 1);
        });
    }

    private Map<String,Object> definition(String name,String parameter) {
        return Map.of("name",name,"description",name,"inputSchema",Map.of("type","object","required",List.of(parameter),
                "properties",Map.of(parameter,Map.of("type","string"))));
    }

    private String toolRequest(String name,Map<String,Object> args) {
        var mapper=new ObjectMapper();
        return mapper.writeValueAsString(Map.of("type","TOOL_CALL","toolCall",Map.of("name",name,"argumentsJson",mapper.writeValueAsString(args))));
    }

    @Test
    void modelSelectsExactRecordWithoutBackendPrefetch() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(
                toolRequest("get_maintenance_record",Map.of("recordId","MR-0001")),
                "{\"type\":\"ANSWER\",\"text\":\"已找到紀錄\"}");
        clearInvocations(model);
        ApiDtos.ChatReply reply=service.send(sessionId,new ChatService.ChatMessageCreate("查詢 MR-0001",null,null),auth);
        verify(mcp).call("scope","get_maintenance_record",Map.of("recordId","MR-0001"));
        verify(mcp,never()).call(anyString(),eq("find_similar_maintenance_records"),anyMap());
        verify(mcp,never()).call(anyString(),eq("get_equipment_info"),anyMap());
        verify(knowledge,never()).search(anyString(),any(),anyInt());
        assertThat(reply.sources()).anyMatch(source -> source.id().equals("record:"+recordId));
        ArgumentCaptor<Prompt> prompt=ArgumentCaptor.forClass(Prompt.class);
        verify(model,times(2)).call(prompt.capture());
        assertThat(prompt.getAllValues().get(1).toString()).contains("清除異物");
    }

    @Test
    void generalAnswerDoesNotFetchEvidence() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"ANSWER\",\"text\":\"您好\"}");
        service.send(sessionId,new ChatService.ChatMessageCreate("你好",null,null),auth);
        verify(mcp,never()).call(anyString(),anyString(),anyMap());
        verify(knowledge,never()).search(anyString(),any(),anyInt());
    }

    @Test
    void modelMaySelectRagWithoutCallingMcpTools() {
        when(knowledge.hasReadyDocuments(null)).thenReturn(false);
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(
                toolRequest("search_knowledge",Map.of("query","軸承保養")),
                "{\"type\":\"NEEDS_INFO\",\"text\":\"尚無文件\"}");
        service.send(sessionId,new ChatService.ChatMessageCreate("軸承怎麼保養",null,null),auth);
        verify(knowledge).hasReadyDocuments(null);
        verify(mcp,never()).call(anyString(),anyString(),anyMap());
    }

    @Test
    void draftUsesServerSelectedIncidentInsteadOfMissingOrInventedModelId() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REQUEST","evidenceQuote":"請建立草稿","payload":{"incidentId":"INC-不存在","causeStatus":"UNCONFIRMED","actionTaken":"清除異物","result":"RESOLVED"}}}
                """);
        when(maintenance.createDraft(eq(sessionId), anyMap(), eq(auth))).thenAnswer(invocation ->
                new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(), 0, "PENDING", invocation.getArgument(1), List.of(), java.time.Instant.now()));
        ApiDtos.ChatReply reply = service.send(sessionId, new ChatService.ChatMessageCreate("維修完成，請建立草稿", null, null), auth);
        assertThat(reply.draft().payload()).containsEntry("incidentId", incidentId.toString()).containsEntry("equipmentCode", "CV-001");
        assertThat(reply.draft().missingFields()).isEmpty();
    }

    @Test
    void modelSelectedBusinessNumberAndUuidArePassedUnchanged() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(
                toolRequest("get_maintenance_record",Map.of("recordId","MR-20261202-ab12cd34")),
                "{\"type\":\"ANSWER\",\"text\":\"查詢完成\"}",
                toolRequest("get_maintenance_record",Map.of("recordId",recordId.toString())),
                "{\"type\":\"ANSWER\",\"text\":\"查詢完成\"}");
        service.send(sessionId,new ChatService.ChatMessageCreate("查詢 MR-20261202-ab12cd34",null,null),auth);
        verify(mcp).call("scope","get_maintenance_record",Map.of("recordId","MR-20261202-ab12cd34"));
        service.send(sessionId,new ChatService.ChatMessageCreate("維修紀錄 ID："+recordId,null,null),auth);
        verify(mcp).call("scope","get_maintenance_record",Map.of("recordId",recordId.toString()));
    }

    @Test
    void explicitIncidentNumberBecomesVerifiedDraftContext() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(toolRequest("get_maintenance_incident",Map.of("incidentId","INC-0001")),"""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REQUEST","evidenceQuote":"請建立草稿","payload":{"causeStatus":"UNCONFIRMED","actionTaken":"清除異物","result":"RESOLVED"}}}
                """);
        when(maintenance.createDraft(eq(sessionId), anyMap(), eq(auth))).thenAnswer(invocation ->
                new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(), 0, "PENDING", invocation.getArgument(1), List.of(), java.time.Instant.now()));
        ApiDtos.ChatReply reply = service.send(sessionId, new ChatService.ChatMessageCreate("INC-0001 修好了，請建立草稿", null, null), auth);
        verify(mcp).call("scope", "get_maintenance_incident", Map.of("incidentId", "INC-0001"));
        assertThat(reply.draft().payload()).containsEntry("incidentId", incidentId.toString());
        assertThat(reply.sources()).anyMatch(source -> source.id().equals("incident:" + incidentId));
    }

    @Test
    void unselectedIncidentIsNeverGuessedFromModelPayload() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REQUEST","evidenceQuote":"請建立草稿","payload":{"incidentId":"INC-模型猜測","causeStatus":"UNCONFIRMED","actionTaken":"清除異物","result":"RESOLVED"}}}
                """);
        when(maintenance.createDraft(eq(sessionId), anyMap(), eq(auth))).thenAnswer(invocation ->
                new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(), 0, "PENDING", invocation.getArgument(1), List.of("incidentId"), java.time.Instant.now()));
        ApiDtos.ChatReply reply = service.send(sessionId, new ChatService.ChatMessageCreate("修好了，請建立草稿", null, null), auth);
        assertThat(reply.draft().payload()).doesNotContainKey("incidentId");
        assertThat(reply.draft().missingFields()).containsExactly("incidentId");
    }

    @Test
    void explicitReportCreatesIncidentWithoutForm() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"CREATE_INCIDENT\",\"speechAct\":\"REQUEST\",\"evidenceQuote\":\"請建立報修單\"}}");
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("CV-001 異常，請建立報修單",null,null),auth);
        assertThat(reply.result().get("text").toString()).contains("INC-NEW", "待處理");
        verify(mcp).call(eq("scope"),eq("create_maintenance_incident"),argThat(args ->
                "CV-001".equals(args.get("equipmentCode")) && args.containsKey("writeGrant")));
    }

    @Test
    void questionOrNegationCannotAuthorizeModelCommand() {
        for (String text : List.of("不要建立報修單", "如何建立報修單？", "如果建立報修單")) {
            when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(
                    "{\"type\":\"COMMAND\",\"command\":{\"operation\":\"CREATE_INCIDENT\",\"speechAct\":\"NONE\",\"evidenceQuote\":\"" + text + "\"}}");
            var reply = service.send(sessionId,new ChatService.ChatMessageCreate(text,null,null),auth);
            assertThat(reply.result()).containsEntry("type","ANSWER");
        }
        verify(mcp,never()).call(eq("scope"),eq("create_maintenance_incident"),anyMap());
    }

    @Test
    void chatCannotCloseIncidentEvenWithRecoveryEvidence() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"UPDATE_STATUS\",\"speechAct\":\"REQUEST\",\"evidenceQuote\":\"請幫我結案\",\"closeRequested\":true,\"closeQuote\":\"請幫我結案\",\"recoveryQuote\":\"問題已排除\",\"status\":\"CLOSED\"}}");
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("問題已排除，請幫我結案",null,null),auth);
        assertThat(reply.result()).containsEntry("type", "NEEDS_INFO");
        assertThat(reply.result().get("text").toString()).contains("聊天室不會直接完成維修或結案");
        verify(mcp,never()).call(eq("scope"),eq("update_maintenance_incident_status"),anyMap());
    }

    @Test
    void closureWithoutRecoveryEvidenceAsksInsteadOfWriting() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"UPDATE_STATUS\",\"speechAct\":\"REQUEST\",\"evidenceQuote\":\"請結案\",\"closeRequested\":true,\"closeQuote\":\"請結案\",\"status\":\"CLOSED\"}}");
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("請結案",null,null),auth);
        assertThat(reply.result()).containsEntry("type","NEEDS_INFO");
        verify(mcp,never()).call(eq("scope"),eq("update_maintenance_incident_status"),anyMap());
    }

    @Test
    void showDraftReturnsExistingOwnedSessionDraft() {
        var pending = new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(),2,"PENDING",Map.of("equipmentCode","CV-001","actionTaken","清除異物"),List.of("incidentId"),java.time.Instant.now().plusSeconds(1800));
        when(maintenance.sessionDraft(sessionId,auth)).thenReturn(pending);
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"SHOW_DRAFT\",\"speechAct\":\"REQUEST\",\"evidenceQuote\":\"調出草稿\"}}");
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("調出草稿",null,null),auth).draft()).isEqualTo(pending);
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
    }

    @Test
    void explicitConfirmationUsesMcpOnceAndReturnsRecordNumber() {
        selectedIncident = true;
        Map<String,Object> payload = Map.of("equipmentCode","CV-001","incidentId",incidentId.toString(),"actionTaken","清除異物","causeStatus","UNCONFIRMED","result","RESOLVED");
        var pending = new ApiDtos.MaintenanceDraftResponse(draftId,2,"PENDING",payload,List.of(),java.time.Instant.now().plusSeconds(1800));
        when(maintenance.sessionDraft(sessionId,auth)).thenReturn(pending);
        ApiDtos.MaintenanceRecordResponse record = new ApiDtos.MaintenanceRecordResponse(recordId,"MR-NEW",incidentId,"CV-001","UNCONFIRMED",null,"清除異物","RESOLVED",null,null,null,java.time.Instant.now(),List.of(),null);
        when(confirmation.confirm(any(UUID.class),anyInt(),eq(true),eq(auth))).thenReturn(record);
        when(maintenance.getIncident(incidentId)).thenReturn(new ApiDtos.IncidentResponse(incidentId,"INC-0001","CV-001","RESOLVED",4,List.of(),"UNCONFIRMED",null,java.time.Instant.now(),java.time.Instant.now(),null,null));
        when(maintenance.getDraft(draftId,auth)).thenReturn(new ApiDtos.MaintenanceDraftResponse(draftId,3,"CONFIRMED",payload,List.of(),java.time.Instant.now(),"CHAT",java.time.Instant.now(),true,true,true,recordId,0));
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"CONFIRM_RECORD\",\"speechAct\":\"CONFIRM\",\"evidenceQuote\":\"確認建立正式紀錄\",\"payload\":{}}}");
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("確認建立正式紀錄",null,null),auth);
        assertThat(reply.draft()).isNotNull();
        assertThat(reply.draft().state()).isEqualTo("CONFIRMED");
        assertThat(reply.draft().recordId()).isEqualTo(recordId);
        assertThat(reply.result().get("text").toString()).contains("MR-NEW");
        verify(confirmation).confirm(eq(draftId),eq(2),eq(true),eq(auth));
        verify(mcp,never()).call(eq("scope"),eq("create_maintenance_record"),anyMap());
        verify(mcp,never()).call(eq("scope"),eq("create_diagnosis_feedback"),anyMap());
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
    }

    @Test
    void stalePresentedDraftCannotBeConfirmedAfterAnotherEdit() {
        selectedIncident = true;
        presentedDraftVersion = 1;
        var pending = new ApiDtos.MaintenanceDraftResponse(draftId, 2, "PENDING",
                Map.of("equipmentCode", "CV-001", "incidentId", incidentId.toString(),
                        "actionTaken", "清除異物", "causeStatus", "UNCONFIRMED", "result", "RESOLVED"),
                List.of(), java.time.Instant.now().plusSeconds(1800));
        when(maintenance.sessionDraft(sessionId, auth)).thenReturn(pending);
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"CONFIRM_RECORD","speechAct":"CONFIRM",
                "evidenceQuote":"確認建立正式紀錄","payload":{}}}
                """);
        var reply = service.send(sessionId, new ChatService.ChatMessageCreate("確認建立正式紀錄", null, null), auth);
        assertThat(reply.result()).containsEntry("type", "NEEDS_INFO");
        assertThat(reply.result().get("text").toString()).contains("草稿在上次核對後已有更新");
        verify(confirmation, never()).confirm(any(UUID.class), anyInt(), anyBoolean(), any());
        verify(mcp, never()).call(eq("scope"), eq("save_maintenance_draft"), anyMap());
    }

    @Test
    void modifyingDraftKeepsUnmentionedFieldsAndIdentity() {
        selectedIncident = true;
        var pending = new ApiDtos.MaintenanceDraftResponse(draftId,2,"PENDING",Map.of("equipmentCode","CV-001","incidentId",incidentId.toString(),"actionTaken","清除異物","causeStatus","CONFIRMED","confirmedCause","異物阻塞","result","UNKNOWN"),List.of(),java.time.Instant.now().plusSeconds(1800));
        when(maintenance.sessionDraft(sessionId,auth)).thenReturn(pending);
        when(maintenance.patchDraft(eq(draftId),eq(2),anyMap(),eq(auth))).thenAnswer(i -> new ApiDtos.MaintenanceDraftResponse(draftId,3,"PENDING",i.getArgument(2),List.of(),pending.expiresAt()));
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("{\"type\":\"COMMAND\",\"command\":{\"operation\":\"SAVE_DRAFT\",\"speechAct\":\"REQUEST\",\"evidenceQuote\":\"把草稿結果改成已排除並儲存\",\"payload\":{\"result\":\"RESOLVED\"}}}");
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("把草稿結果改成已排除並儲存",null,null),auth);
        assertThat(reply.draft().id()).isEqualTo(draftId);
        assertThat(reply.draft().payload()).containsEntry("actionTaken","清除異物").containsEntry("causeStatus","CONFIRMED").containsEntry("confirmedCause","異物阻塞").containsEntry("result","RESOLVED");
        verify(mcp).call(eq("scope"), eq("save_maintenance_draft"), argThat(args ->
                draftId.toString().equals(args.get("expectedDraftId")) && Integer.valueOf(2).equals(args.get("expectedVersion"))
                        && !((Map<?,?>)args.get("payload")).containsKey("actionTaken")));
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
    }
    @Test
    void spokenRepairProgressContinuesSelectedIncidentWithoutCommandKeywords() {
        selectedIncident = true;
        String utterance = "找 到 問 題 點 , 目 前 發 現 是 散 熱 不 良 , 而 且 已 經 清 除 灰塵。主負載目前沒問題，運行正常。";
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REPORT","evidenceQuote":"已 經 清 除 灰塵","status":"UNKNOWN",
                "payload":{"causeStatus":"CONFIRMED","confirmedCause":"散熱不良","actionTaken":"清除灰塵","result":"RESOLVED"}}}
                """);
        when(maintenance.createDraft(eq(sessionId),anyMap(),eq(auth))).thenAnswer(i ->
                new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(),0,"PENDING",i.getArgument(1),List.of(),java.time.Instant.now().plusSeconds(1800)));
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate(utterance,null,null),auth);
        assertThat(reply.draft()).isNotNull();
        assertThat(reply.draft().payload()).containsEntry("incidentId",incidentId.toString()).containsEntry("actionTaken","清除灰塵");
        verify(mcp,never()).call(anyString(),eq("create_maintenance_record"),anyMap());
    }

    @Test
    void politeQuestionCanRequestReportAndNegationCanStillAllowDraftOnly() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"CREATE_INCIDENT","speechAct":"REQUEST","evidenceQuote":"可以幫我報修嗎"}}
                """);
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("這台怪怪的，可以幫我報修嗎？",null,null),auth);
        assertThat(reply.result().get("text")).asString().contains("INC-NEW");
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REQUEST","evidenceQuote":"先存草稿","payload":{"notes":"還在查原因"}}}
                """);
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("不要結案，先存草稿，還在查原因",null,null),auth).draft()).isNotNull();
        verify(mcp,never()).call(eq("scope"),eq("update_maintenance_incident_status"),anyMap());
    }

    @Test
    void reportCannotAuthorizeFormalRecordAndQuoteCannotComeFromDocument() {
        for (String speechAct : List.of("REPORT","REQUEST")) {
            when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn(
                    "{\"type\":\"COMMAND\",\"command\":{\"operation\":\"CONFIRM_RECORD\",\"speechAct\":\"" + speechAct + "\",\"evidenceQuote\":\"幫我建立正式紀錄\"}}");
            assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("清完灰塵了，目前正常",null,null),auth).result()).containsEntry("type","NEEDS_INFO");
        }
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
        verify(mcp,never()).call(anyString(),eq("create_maintenance_record"),anyMap());
    }

    @Test
    void chatNeverClosesEvenWithConfirmedRecord() {
        selectedIncident = true;
        when(maintenance.hasConfirmedRecovery(incidentId)).thenReturn(true);
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"UPDATE_STATUS","speechAct":"REQUEST","evidenceQuote":"這張可以收掉了","closeRequested":true,"closeQuote":"這張可以收掉了","status":"CLOSED"}}
                """);
        var result = service.send(sessionId,new ChatService.ChatMessageCreate("這張可以收掉了",null,null),auth).result();
        assertThat(result).containsEntry("type", "NEEDS_INFO");
        verify(mcp,never()).call(eq("scope"),eq("update_maintenance_incident_status"),anyMap());
    }

    @Test
    @SuppressWarnings("unchecked")
    void priorRecoverySentenceDoesNotAuthorizeChatClosure() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"UPDATE_STATUS","speechAct":"REQUEST","evidenceQuote":"幫我結案","closeRequested":true,"closeQuote":"幫我結案","recoveryQuote":"現在正常運轉","status":"CLOSED"}}
                """);
        when(jdbc.query(startsWith("SELECT role,content"),any(org.springframework.jdbc.core.RowMapper.class),eq(sessionId)))
                .thenReturn(List.of(Map.of("role","ASSISTANT","content","排除後確認現在正常運轉")));
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("幫我結案",null,null),auth).result()).containsEntry("type","NEEDS_INFO");
        verify(maintenance,never()).advanceIncident(any(),any(),any());
        when(jdbc.query(startsWith("SELECT role,content"),any(org.springframework.jdbc.core.RowMapper.class),eq(sessionId)))
                .thenReturn(List.of(Map.of("role","USER","content","清過灰塵，現在正常運轉")));
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("幫我結案",null,null),auth).result()).containsEntry("type","NEEDS_INFO");
        verify(mcp,never()).call(eq("scope"),eq("update_maintenance_incident_status"),anyMap());
    }

    @Test
    void databaseFieldNamesAreRepairedBeforeDraftWrite() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REPORT","evidenceQuote":"清過灰塵了","payload":{"action_taken":"清除灰塵","result":"RESOLVED"}}}
                """, """
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REPORT","evidenceQuote":"清過灰塵了","payload":{"actionTaken":"清除灰塵","result":"RESOLVED"}}}
                """);
        clearInvocations(model);
        when(maintenance.createDraft(eq(sessionId),anyMap(),eq(auth))).thenAnswer(i -> new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(),0,"PENDING",i.getArgument(1),List.of(),java.time.Instant.now().plusSeconds(1800)));
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("清過灰塵了，現在正常",null,null),auth).draft().payload()).containsEntry("actionTaken","清除灰塵").doesNotContainKey("action_taken");
        verify(model,times(2)).call(any(Prompt.class));
    }

    @Test
    void draftKeepsSpecificClarificationForAmbiguousSpeech() {
        selectedIncident = true;
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"SAVE_DRAFT","speechAct":"REPORT","evidenceQuote":"風熱不良","clarification":"你說的是散熱不良嗎？","payload":{"notes":"使用者回報風熱不良，待確認用詞","actionTaken":"清除灰塵","causeStatus":"UNCONFIRMED","result":"RESOLVED"}}}
                """);
        when(maintenance.createDraft(eq(sessionId),anyMap(),eq(auth))).thenAnswer(i -> new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(),0,"PENDING",i.getArgument(1),List.of(),java.time.Instant.now().plusSeconds(1800)));
        var reply = service.send(sessionId,new ChatService.ChatMessageCreate("風熱不良，清過灰塵了，現在正常",null,null),auth);
        assertThat(reply.result().get("text")).asString().contains("你說的是散熱不良嗎");
        assertThat(reply.draft().payload()).containsEntry("causeStatus","UNCONFIRMED");
    }

    @Test
    void shortConfirmationWithoutPendingDraftNeverDuplicatesRecord() {
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"COMMAND","command":{"operation":"CONFIRM_RECORD","speechAct":"CONFIRM","evidenceQuote":"好"}}
                """);
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("好",null,null),auth).result()).containsEntry("type","NEEDS_INFO");
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
        verify(mcp,never()).call(anyString(),eq("create_maintenance_record"),anyMap());
    }

    @Test
    void followUpQuestionKeepsExistingDraftVisibleWithoutWriting() {
        var pending = new ApiDtos.MaintenanceDraftResponse(UUID.randomUUID(),2,"PENDING",Map.of("equipmentCode","CV-001"),List.of("actionTaken"),java.time.Instant.now().plusSeconds(1800));
        when(maintenance.sessionDraft(sessionId,auth)).thenReturn(pending);
        when(model.call(any(Prompt.class)).getResult().getOutput().getText()).thenReturn("""
                {"type":"ANSWER","text":"先核對草稿內容，再告訴我內容是否正確。"}
                """);
        assertThat(service.send(sessionId,new ChatService.ChatMessageCreate("要怎麼確認？",null,null),auth).draft()).isEqualTo(pending);
        verify(maintenance,never()).patchDraft(any(),anyInt(),anyMap(),any());
        verify(maintenance,never()).createDraft(any(),anyMap(),any());
    }

}
