package com.smartlineops.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartlineops.monitoring.MonitoringService;
import com.smartlineops.api.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class McpReadToolsTest {

    @Test
    void incidentBusinessNumberResolvesToCanonicalSourceId() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000123");
        when(jdbc.queryForList(anyString(), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", id, "incident_no", "INC-0001", "alarms", "[]")));

        Map<String, Object> result = tools(jdbc).getMaintenanceIncident("INC-0001");

        assertThat(result.get("sourceRefs")).isEqualTo(List.of("incident:" + id));
        assertThat(((Map<?, ?>) result.get("data")).get("incident_no")).isEqualTo("INC-0001");
    }

    @Test
    void recordLookupBindsExactBusinessNumberAndNormalizesAlarmEvidence() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        UUID id = UUID.fromString("00000000-0000-4000-8000-000000000456");
        String reference = "MR-0001' OR '1'='1";
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of(
                "id", id, "record_no", reference, "incident_id", UUID.randomUUID(), "equipment_code", "CV-001",
                "alarms", "[{\"occurrenceId\":\"alarm-id\",\"code\":\"CV-E003\"}]")));

        Map<String, Object> result = tools(jdbc).getMaintenanceRecord(reference);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(reference), eq(reference));
        assertThat(sql.getValue()).contains("r.id::text=? OR lower(r.record_no)=lower(?)").doesNotContain(reference);
        assertThat(result.get("sourceRefs")).isEqualTo(List.of("record:" + id));
        List<?> records = (List<?>) ((Map<?, ?>) result.get("data")).get("records");
        Map<?, ?> record = (Map<?, ?>) records.getFirst();
        assertThat(record.get("alarms")).isEqualTo(List.of(Map.of("occurrenceId", "alarm-id", "code", "CV-E003")));
    }

    @Test
    void unknownReferencesReturnNoSourcesAndAnExplicitWarning() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());

        Map<String, Object> incident = tools(jdbc).getMaintenanceIncident("INC-missing");
        Map<String, Object> record = tools(jdbc).getMaintenanceRecord(UUID.randomUUID().toString());

        assertThat(incident.get("data")).isEqualTo(Map.of());
        assertThat(record.get("data")).isEqualTo(Map.of("records", List.of()));
        for (Map<String, Object> result : List.of(incident, record)) {
            assertThat(result.get("sourceRefs")).isEqualTo(List.of());
            assertThat((List<?>) result.get("warnings")).hasSize(1);
        }
    }

    @Test
    void incidentListUsesNullablePostgresCastAndBindsEquipmentAndLimit() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());

        Map<String, Object> result = tools(jdbc).listMaintenanceIncidents(null, 5);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).queryForList(sql.capture(), parameters.capture());
        assertThat(parameters.getValue()).containsExactly(null,null,null,null,null,null,null,null,5,0L);
        assertThat(sql.getValue()).contains("?::varchar IS NULL", "ORDER BY i.opened_at DESC,i.id ASC LIMIT ?");
        assertThat(result.get("data")).isEqualTo(Map.of("incidents",List.of(),"total",0L,"page",0,"limit",5,"hasMore",false));
    }

    @Test
    void invalidLimitsOrReferencesAreRejectedBeforeQuerying() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        McpReadTools tools = tools(jdbc);
        assertThatThrownBy(() -> tools.listMaintenanceIncidents("CV-001", 0)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> tools.listMaintenanceIncidents("CV-001", 6)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> tools.listMaintenanceIncidents("unknown", 1)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> tools.getMaintenanceRecord(" ")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> tools.getMaintenanceIncident("x".repeat(65))).isInstanceOf(ApiException.class);
        verifyNoInteractions(jdbc);
    }

    private McpReadTools tools(JdbcTemplate jdbc) {
        return new McpReadTools(jdbc, new ObjectMapper(), mock(MonitoringService.class));
    }
}
