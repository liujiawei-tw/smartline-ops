package com.smartlineops.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import tools.jackson.databind.ObjectMapper;
import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;

class MaintenanceServiceTest {

    @Test
    void listFiltersAllowNullValuesWithExplicitPostgresCasts() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        MaintenanceService service = new MaintenanceService(jdbc, new ObjectMapper(), mock(TransactionTemplate.class),
                new SmartLineOpsProperties());
        when(jdbc.queryForObject(contains("SELECT count(*) FROM maintenance_incidents"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbc.queryForObject(contains("SELECT count(*) FROM maintenance_records"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        assertThat(service.listIncidents(0, 20, null).items()).isEmpty();
        assertThat(service.listRecords(0, 20, null, null, null, null).items()).isEmpty();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).queryForObject(sql.capture(), eq(Long.class), any(Object[].class));
        verify(jdbc, times(2)).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        assertThat(sql.getAllValues()).allSatisfy(statement -> {
            if (statement.contains("maintenance_incidents")) assertThat(statement).contains("?::varchar IS NULL");
            if (statement.contains("maintenance_records")) {
                assertThat(statement).contains("?::varchar IS NULL", "?::uuid IS NULL");
            }
        });
    }
}
