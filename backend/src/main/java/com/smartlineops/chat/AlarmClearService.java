package com.smartlineops.chat;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.industrial.IndustrialService;
import java.util.*;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** 明確的模擬警報解除指令使用伺服器預覽與確認，不由模型決定設備或代碼。 */
@Service
@RequiredArgsConstructor
public class AlarmClearService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final IndustrialService industrial;
    private static final Pattern CODE = Pattern.compile("(?i)\\b(?:CV|RB|VS)-E\\d{3}\\b");

    @Transactional
    public ApiDtos.ChatReply handle(UUID sessionId, String text, String equipment, Authentication auth) {
        boolean confirm = text.strip().matches("確認(解除|清除)警報[。！!]?");
        boolean intent = text.matches("(?s).*(解除|清除|消除).*警報.*")
                || text.matches("(?s).*警報.*(解除|清除|消除).*");
        if (!intent && !confirm) return null;
        // 鎖定本人對話，重送確認不能重複執行上一個預覽。
        jdbc.queryForObject("SELECT id FROM chat_sessions WHERE id=? AND user_id=(SELECT id FROM app_users WHERE username=?) FOR UPDATE", UUID.class, sessionId, auth.getName());
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("type", "ANSWER");
        String answer;
        if (auth.getAuthorities().stream().noneMatch(a -> Set.of("ROLE_ENGINEER", "ROLE_ADMIN").contains(a.getAuthority()))) {
            answer = "解除模擬警報需要維修工程師或管理者權限，請由授權人員操作。";
        } else if (text.matches("(?s).*(不要|不必|先別|暫不|如果|假設|是否|能不能|可以嗎|怎麼|如何|[?？]).*")) {
            answer = "尚未解除警報。請明確指定設備與故障代碼，例如：請解除 CV-001 的 CV-E003 警報。";
        } else if (Pattern.compile("(?i)\\b(?:CV|RB|VS)-\\d{3}\\b").matcher(text).results().map(m -> m.group().toUpperCase(Locale.ROOT)).distinct().count() > 1) {
            answer = "請一次指定一台設備的警報。";
        } else if (confirm) {
            List<String> previous = jdbc.query("SELECT structured_result::text FROM chat_messages WHERE session_id=? AND role='ASSISTANT' AND created_at>now()-interval '5 minutes' ORDER BY created_at DESC,id DESC LIMIT 1", (rs,n) -> rs.getString(1), sessionId);
            Map<String,Object> pending = previous.isEmpty() ? Map.of() : read(previous.getFirst());
            if (!(pending.get("alarmClearPreview") instanceof Map<?,?> preview)) {
                answer = "沒有有效的警報解除預覽，請重新指定設備與警報。";
            } else {
                String target = String.valueOf(preview.get("equipmentCode"));
                List<Map<String,Object>> current = active(target);
                Object expected = preview.get("alarms");
                if (!current.containsAll((List<?>) expected)) {
                    answer = "設備或警報狀態已改變，請重新指定警報並確認。";
                } else {
                    List<?> alarms = (List<?>) expected;
                    List<String> codes = alarms.stream().map(a -> String.valueOf(((Map<?,?>)a).get("code"))).toList();
                    Map<String,String> expectedIds = new LinkedHashMap<>();
                    alarms.forEach(a -> { var item = (Map<?,?>) a; expectedIds.put(String.valueOf(item.get("code")), String.valueOf(item.get("occurrenceId"))); });
                    var response = industrial.sendCommand(new ApiDtos.CommandRequest("CLEAR_ALARM", target, codes, null), expectedIds);
                    result.put("commandId", response.commandId());
                    answer = "已送出解除命令：" + target + "／" + String.join("、", codes) + "。等待設備回報確認解除；可至產線監控查看結果。";
                }
            }
        } else if (equipment == null) {
            answer = "請指定要解除警報的設備代碼。";
        } else {
            List<String> codes = CODE.matcher(text).results().map(m -> m.group().toUpperCase(Locale.ROOT)).distinct().toList();
            List<Map<String,Object>> alarms = active(equipment);
            boolean all = text.matches("(?s).*(全部|所有).*警報.*");
            List<Map<String,Object>> selected = alarms.stream().filter(a -> all || codes.contains(a.get("code"))).toList();
            if (selected.isEmpty() || !all && selected.size() != codes.size()) {
                answer = "請指定此設備作用中的故障代碼，或明確說明解除全部警報。作用中警報：" + alarms.stream().map(a -> a.get("code")).toList();
            } else {
                result.put("alarmClearPreview", Map.of("equipmentCode", equipment, "alarms", selected));
                answer = "將解除 " + equipment + " 的警報：" + selected.stream().map(a -> a.get("code")).toList() + "。請在 5 分鐘內回覆「確認解除警報」；其他訊息會取代此預覽。";
            }
        }
        result.put("text", answer);
        UUID messageId = UUID.randomUUID();
        jdbc.update("INSERT INTO chat_messages(id,session_id,role,content,created_at) VALUES (?,?,'USER',?,now())", UUID.randomUUID(), sessionId, text);
        jdbc.update("INSERT INTO chat_messages(id,session_id,role,content,structured_result,source_refs,created_at) VALUES (?,?,'ASSISTANT',?,?::jsonb,'[]'::jsonb,now())", messageId, sessionId, answer, write(result));
        jdbc.update("UPDATE chat_sessions SET updated_at=now() WHERE id=?", sessionId);
        return new ApiDtos.ChatReply(messageId, sessionId, result, List.of(), List.of(), null);
    }

    private List<Map<String,Object>> active(String equipment) {
        return jdbc.query("SELECT f.occurrence_id,fc.code FROM fault_events f JOIN equipment e ON e.id=f.equipment_id JOIN fault_codes fc ON fc.id=f.fault_code_id WHERE e.code=? AND f.status='ACTIVE' ORDER BY fc.code", (rs,n) -> Map.<String,Object>of("occurrenceId", rs.getObject(1).toString(), "code", rs.getString(2)), equipment);
    }
    private Map<String,Object> read(String value) {
        try { return mapper.readValue(value, new TypeReference<>() {}); }
        catch (Exception e) { throw ApiException.invalid("警報預覽無法讀取，請重新指定。"); }
    }
    private String write(Object value) { return mapper.writeValueAsString(value); }
}
