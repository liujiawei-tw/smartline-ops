package com.smartlineops.seed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;

import tools.jackson.databind.ObjectMapper;
import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class SeedDataLoaderTest {

    @Test
    void seedStatusAndTelemetryJsonUsePostgresJsonbCasts() throws Exception {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        SeedDataLoader loader = new SeedDataLoader(jdbcTemplate, new ObjectMapper(), mock(TransactionTemplate.class),
                mock(ApplicationEventPublisher.class), new SmartLineOpsProperties());
        ObjectMapper mapper = new ObjectMapper();
        var statuses = mapper.readTree("""
                [{"equipmentId":"22222222-2222-4222-8222-222222222222","operatingState":"RUNNING",
                  "alarmLevel":"NONE","metrics":{"speed":1.2},"observedAt":"2026-12-02T00:00:00Z",
                  "receivedAt":"2026-12-02T00:00:00Z","sequence":1}]
                """);
        var telemetry = mapper.readTree("""
                [{"id":"33333333-3333-4333-8333-333333333333","equipmentId":"22222222-2222-4222-8222-222222222222",
                  "sampledAt":"2026-12-02T00:00:00Z","metrics":{"speed":1.2},
                  "runId":"11111111-1111-4111-8111-111111111111"}]
                """);
        var models = mapper.readTree("""
                [{"id":"44444444-4444-4444-8444-444444444444","code":"CV100","type":"CONVEYOR",
                  "synthetic":true,"description":"測試型號","specs":{"speed":1.2}}]
                """);
        var faultEvents = mapper.readTree("""
                [{"id":"55555555-5555-4555-8555-555555555555","equipmentId":"22222222-2222-4222-8222-222222222222",
                  "faultCodeId":"66666666-6666-4666-8666-666666666666","occurrenceId":"77777777-7777-4777-8777-777777777777",
                  "raisedAt":"2026-12-02T00:00:00Z","clearedAt":"2026-12-02T00:01:00Z","status":"CLEARED",
                  "evidence":{"source":"seed"},"synthetic":true}]
                """);

        ReflectionTestUtils.invokeMethod(loader, "insertEquipmentStatuses", statuses);
        ReflectionTestUtils.invokeMethod(loader, "insertTelemetry", telemetry);
        ReflectionTestUtils.invokeMethod(loader, "insertModels", models);
        ReflectionTestUtils.invokeMethod(loader, "insertFaultEvents", faultEvents);

        ArgumentCaptor<String> statements = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, times(4)).update(statements.capture(), any(Object[].class));
        List<String> sql = statements.getAllValues();
        assertThat(sql).hasSize(4).allSatisfy(statement -> assertThat(statement).contains("?::jsonb"));
        assertThat(sql).anyMatch(statement -> statement.contains("INSERT INTO equipment_status"));
        assertThat(sql).anyMatch(statement -> statement.contains("INSERT INTO equipment_telemetry"));
        assertThat(sql).anyMatch(statement -> statement.contains("INSERT INTO equipment_models"));
        assertThat(sql).anyMatch(statement -> statement.contains("INSERT INTO fault_events"));
    }
}
