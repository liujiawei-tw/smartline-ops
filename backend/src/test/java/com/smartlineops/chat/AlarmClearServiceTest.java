package com.smartlineops.chat;

import com.smartlineops.industrial.IndustrialService;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class AlarmClearServiceTest {
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final IndustrialService industrial = mock(IndustrialService.class);
    final AlarmClearService service = new AlarmClearService(jdbc, new ObjectMapper(), industrial);
    final UUID session = UUID.randomUUID();
    UsernamePasswordAuthenticationToken auth(String role) {
        return new UsernamePasswordAuthenticationToken("user", "", List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }
    @Test void maintenanceCompletionDoesNotClearAlarms() {
        assertThat(service.handle(session,"維修完成，請結案","CV-001",auth("ADMIN"))).isNull();
        verifyNoInteractions(industrial, jdbc);
    }
    @Test void viewerCannotClearAlarms() {
        var reply = service.handle(session,"請解除 CV-001 的警報","CV-001",auth("VIEWER"));
        assertThat(reply.result().get("text")).asString().contains("維修工程師或管理者權限");
        verifyNoInteractions(industrial);
    }
    @Test void questionAndNegationNeverExecute() {
        for (String text : List.of("不要解除警報", "可以解除警報嗎？", "如果解除警報")) {
            assertThat(service.handle(session,text,"CV-001",auth("ADMIN")).result().get("text")).asString().contains("尚未解除");
        }
        verifyNoInteractions(industrial);
    }
    @Test void confirmationWithoutPreviewNeverExecutes() {
        var reply = service.handle(session,"確認解除警報","CV-001",auth("ADMIN"));
        assertThat(reply.result().get("text")).asString().contains("沒有有效");
        verifyNoInteractions(industrial);
    }
    @Test void missingEquipmentRequiresClarification() {
        assertThat(service.handle(session,"請解除全部警報",null,auth("ADMIN")).result().get("text")).asString().contains("設備代碼");
        verifyNoInteractions(industrial);
    }
    @Test void engineerPreviewAndConfirmationUseExactOccurrence() {
        String occurrence = UUID.randomUUID().toString();
        var alarm = Map.<String,Object>of("code","CV-E003","occurrenceId",occurrence);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Object>>any(), any(Object[].class)))
                .thenAnswer(call -> call.<String>getArgument(0).contains("structured_result")
                    ? List.of(new ObjectMapper().writeValueAsString(Map.of("alarmClearPreview",Map.of("equipmentCode","CV-001","alarms",List.of(alarm)))))
                    : List.of(alarm));
        var preview = service.handle(session,"請解除 CV-E003 警報","CV-001",auth("ENGINEER"));
        assertThat(preview.result()).containsKey("alarmClearPreview");
        verifyNoInteractions(industrial);
        when(industrial.sendCommand(any(),anyMap())).thenReturn(new com.smartlineops.api.ApiDtos.CommandResponse(UUID.randomUUID(),true));
        var reply = service.handle(session,"確認解除警報","CV-001",auth("ENGINEER"));
        assertThat(reply.result().get("text")).asString().contains("已送出解除命令");
        verify(industrial).sendCommand(new com.smartlineops.api.ApiDtos.CommandRequest("CLEAR_ALARM","CV-001",List.of("CV-E003"),null),Map.of("CV-E003",occurrence));
    }
}
