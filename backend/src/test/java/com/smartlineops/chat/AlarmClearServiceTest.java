package com.smartlineops.chat;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.industrial.IndustrialService;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AlarmClearServiceTest {
    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final IndustrialService industrial = mock(IndustrialService.class);
    final AlarmClearService service = new AlarmClearService(jdbc, industrial);
    final UUID equipmentId = UUID.randomUUID();
    final String equipmentCode = "CV-001";
    final String occurrence = UUID.randomUUID().toString();
    List<Map<String,Object>> active = new ArrayList<>();

    UsernamePasswordAuthenticationToken auth(String role) {
        return new UsernamePasswordAuthenticationToken("user", "", List.of(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setup() {
        active = new ArrayList<>(List.of(Map.of("code","CV-E003","occurrenceId",occurrence)));
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), any(Object[].class))).thenAnswer(call -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.next()).thenReturn(true,false);
            when(rs.getObject(1,UUID.class)).thenReturn(equipmentId);
            return ((ResultSetExtractor<?>)call.getArgument(1)).extractData(rs);
        });
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            RowMapper<Object> mapper = call.getArgument(1);
            List<Object> rows = new ArrayList<>();
            int index = 0;
            for (Map<String,Object> item : active) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getString("code")).thenReturn(item.get("code").toString());
                when(rs.getObject("occurrence_id")).thenReturn(UUID.fromString(item.get("occurrenceId").toString()));
                rows.add(mapper.mapRow(rs,index++));
            }
            return rows;
        });
    }

    @Test
    void operatorCannotPreviewOrClear() {
        assertThatThrownBy(() -> service.preview(equipmentCode,List.of("CV-E003"),false,null,auth("OPERATOR")))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(industrial);
    }

    @Test
    void previewSelectsOnlyRequestedActiveAlarmOccurrence() {
        var preview = service.preview(equipmentCode,List.of("CV-E003"),false,null,auth("ENGINEER"));
        assertThat(preview.get("equipmentCode")).isEqualTo(equipmentCode);
        assertThat(preview.get("alarms")).isEqualTo(List.of(Map.of("code","CV-E003","occurrenceId",occurrence)));
        verifyNoInteractions(industrial);
    }

    @Test
    void previewRejectsCodeThatIsNotCurrentlyActive() {
        assertThatThrownBy(() -> service.preview(equipmentCode,List.of("CV-E005"),false,null,auth("ADMIN")))
                .isInstanceOf(ApiException.class).hasMessageContaining("目前未作用中");
        verifyNoInteractions(industrial);
    }

    @Test
    void confirmRechecksAndSendsOnlyThePreviewedOccurrence() {
        when(industrial.sendCommand(any(),anyMap())).thenReturn(new ApiDtos.CommandResponse(UUID.randomUUID(),true));
        var alarms = List.of(Map.<String,Object>of("code","CV-E003","occurrenceId",occurrence));
        var result = service.confirm(equipmentCode,alarms,auth("ENGINEER"));
        assertThat(result.accepted()).isTrue();
        verify(industrial).sendCommand(new ApiDtos.CommandRequest("CLEAR_ALARM",equipmentCode,List.of("CV-E003"),null),
                Map.of("CV-E003",occurrence));
    }

    @Test
    void confirmationRejectsAlarmThatClearedOrRecurredAfterPreview() {
        active = new ArrayList<>(List.of(Map.of("code","CV-E003","occurrenceId",UUID.randomUUID().toString())));
        var alarms = List.of(Map.<String,Object>of("code","CV-E003","occurrenceId",occurrence));
        assertThatThrownBy(() -> service.confirm(equipmentCode,alarms,auth("ADMIN")))
                .isInstanceOf(ApiException.class).hasMessageContaining("狀態已改變");
        verifyNoInteractions(industrial);
    }
    @Test
    void restoreRequiresOperatorAndNoActiveAlarms() {
        assertThatThrownBy(() -> service.restore(equipmentCode, auth("OPERATOR"))).isInstanceOf(ApiException.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(equipmentCode))).thenReturn(1);
        assertThatThrownBy(() -> service.restore(equipmentCode, auth("ENGINEER"))).isInstanceOf(ApiException.class);
        verifyNoInteractions(industrial);
    }

    @Test
    void restoreSendsSingleEquipmentWithOccurrenceGuard() {
        active.clear();
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(equipmentCode))).thenReturn(1);
        when(industrial.sendCommand(any(), anyMap())).thenReturn(new ApiDtos.CommandResponse(UUID.randomUUID(), true));
        assertThat(service.restore(equipmentCode, auth("ENGINEER")).accepted()).isTrue();
        verify(industrial).sendCommand(new ApiDtos.CommandRequest("RESTORE", equipmentCode, null, null), Map.of());
    }

}
