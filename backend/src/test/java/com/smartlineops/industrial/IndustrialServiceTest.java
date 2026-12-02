package com.smartlineops.industrial;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Constructor;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.client.RestClient;

class IndustrialServiceTest {

    private static final UUID RUN_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID EQUIPMENT_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID MODEL_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID FAULT_CODE_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID PREVIOUS_RUN_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final UUID ACTIVE_EVENT_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");

    @Test
    void registrationRejectsCurrentRunId() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(contains("SELECT current_run_id FROM industrial_run_state"), any(RowMapper.class)))
                .thenReturn(RUN_ID);
        when(jdbc.update(contains("INSERT INTO industrial_run_registry"), eq(RUN_ID), any(Timestamp.class)))
                .thenReturn(0);
        IndustrialService service = service(jdbc, 0, null);

        assertThatThrownBy(() -> service.registerRun(new ApiDtos.RunRegistration(RUN_ID, Instant.now())))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("不可重複註冊");
    }

    @Test
    void registrationRejectsRetiredRunId() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(contains("SELECT current_run_id FROM industrial_run_state"), any(RowMapper.class)))
                .thenReturn(PREVIOUS_RUN_ID);
        when(jdbc.update(contains("INSERT INTO industrial_run_registry"), eq(RUN_ID), any(Timestamp.class)))
                .thenReturn(0);

        assertThatThrownBy(() -> service(jdbc, 0, null).registerRun(new ApiDtos.RunRegistration(RUN_ID, Instant.now())))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("不可重複註冊");
    }

    @Test
    void duplicateEventIsAcknowledgedAndStaleSequenceIsRejected() throws Exception {
        JdbcTemplate duplicateJdbc = mock(JdbcTemplate.class);
        when(duplicateJdbc.query(contains("FROM industrial_event_receipts"), any(ResultSetExtractor.class), any(UUID.class)))
                .thenReturn(1);
        ApiDtos.IndustrialSnapshot duplicate = snapshot(UUID.randomUUID(), RUN_ID, 1, List.of());

        assertThat(service(duplicateJdbc, 50, 1).acceptSnapshot(duplicate))
                .isEqualTo(new ApiDtos.SnapshotAck(duplicate.eventId(), true, true));

        JdbcTemplate staleJdbc = mock(JdbcTemplate.class);
        when(staleJdbc.query(contains("FROM industrial_event_receipts"), any(ResultSetExtractor.class), any(UUID.class)))
                .thenReturn(null);
        ApiDtos.IndustrialSnapshot stale = snapshot(UUID.randomUUID(), RUN_ID, 5, List.of());
        assertThatThrownBy(() -> service(staleJdbc, 5, null).acceptSnapshot(stale))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("sequence 已過期");
    }

    @Test
    void fullSnapshotPersistsEachActiveAlarmAndRejectsDuplicateCodes() throws Exception {
        JdbcTemplate jdbc = configuredSnapshotJdbc();
        Instant observed = Instant.now();
        List<ApiDtos.ActiveAlarmSnapshot> alarms = List.of(
                new ApiDtos.ActiveAlarmSnapshot("CV100-A01", UUID.randomUUID(), observed.minusSeconds(3)),
                new ApiDtos.ActiveAlarmSnapshot("CV100-A02", UUID.randomUUID(), observed.minusSeconds(2)));
        ApiDtos.IndustrialSnapshot snapshot = snapshot(UUID.randomUUID(), RUN_ID, 1,
                List.of(new ApiDtos.EquipmentSnapshot("CV-001", "RUNNING", java.util.Map.of("speed", 1), alarms)));

        ApiDtos.SnapshotAck ack = service(jdbc, 0, null).acceptSnapshot(snapshot);

        assertThat(ack.accepted()).isTrue();
        assertThat(ack.duplicate()).isFalse();
        verify(jdbc, times(2)).update(contains("INSERT INTO fault_events"), any(Object[].class));
        verify(jdbc).update(contains("INSERT INTO equipment_status"), any(Object[].class));
        ArgumentCaptor<String> statements = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(statements.capture(), any(Object[].class));
        assertJsonbCast(statements.getAllValues(), "INSERT INTO equipment_status");
        assertJsonbCast(statements.getAllValues(), "INSERT INTO equipment_telemetry");

        JdbcTemplate duplicateCodeJdbc = configuredSnapshotJdbc();
        List<ApiDtos.ActiveAlarmSnapshot> duplicateCodes = List.of(
                new ApiDtos.ActiveAlarmSnapshot("CV100-A01", UUID.randomUUID(), observed.minusSeconds(3)),
                new ApiDtos.ActiveAlarmSnapshot("CV100-A01", UUID.randomUUID(), observed.minusSeconds(2)));
        ApiDtos.IndustrialSnapshot invalid = snapshot(UUID.randomUUID(), RUN_ID, 1,
                List.of(new ApiDtos.EquipmentSnapshot("CV-001", "RUNNING", java.util.Map.of(), duplicateCodes)));

        assertThatThrownBy(() -> service(duplicateCodeJdbc, 0, null).acceptSnapshot(invalid))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("不可重複包含相同故障代碼");
    }

    @Test
    void sequenceGapMarksReconciledClearAndUsesObservedAt() throws Exception {
        Instant observedAt = Instant.now().minusSeconds(1);
        JdbcTemplate jdbc = jdbcWithAlarmToReconcile(RUN_ID);
        ApiDtos.IndustrialSnapshot snapshot = snapshotAt(UUID.randomUUID(), RUN_ID, 6, observedAt,
                List.of(new ApiDtos.EquipmentSnapshot("CV-001", "RUNNING", java.util.Map.of(), List.of())));

        service(jdbc, 4, null).acceptSnapshot(snapshot);

        assertReconciledAlarmHasGapEvidence(jdbc, observedAt, "SEQUENCE_GAP");
    }

    @Test
    void runChangeMarksReconciledClearAsDataGap() throws Exception {
        Instant observedAt = Instant.now().minusSeconds(1);
        JdbcTemplate jdbc = jdbcWithAlarmToReconcile(PREVIOUS_RUN_ID);
        ApiDtos.IndustrialSnapshot snapshot = snapshotAt(UUID.randomUUID(), RUN_ID, 1, observedAt,
                List.of(new ApiDtos.EquipmentSnapshot("CV-001", "RUNNING", java.util.Map.of(), List.of())));

        service(jdbc, 0, null).acceptSnapshot(snapshot);

        assertReconciledAlarmHasGapEvidence(jdbc, observedAt, "RUN_CHANGE");
    }

    private JdbcTemplate configuredSnapshotJdbc() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(contains("FROM industrial_event_receipts"), any(ResultSetExtractor.class), any(UUID.class)))
                .thenReturn(null);
        when(jdbc.query(contains("SELECT e.id,e.model_id"), any(ResultSetExtractor.class), eq("CV-001")))
                .thenReturn(record("com.smartlineops.industrial.IndustrialService$EquipmentRef", EQUIPMENT_ID, MODEL_ID));
        when(jdbc.query(contains("FROM fault_events f JOIN fault_codes fc"), any(RowMapper.class), eq(EQUIPMENT_ID)))
                .thenReturn(List.of());
        when(jdbc.queryForObject(contains("SELECT count(*) FROM fault_codes"), eq(Integer.class), any(UUID.class), anyString()))
                .thenReturn(1);
        when(jdbc.queryForObject(contains("SELECT id FROM fault_codes"), eq(UUID.class), any(UUID.class), anyString()))
                .thenReturn(FAULT_CODE_ID);
        when(jdbc.queryForObject(contains("SELECT CASE WHEN count(*)"), eq(String.class), eq(EQUIPMENT_ID)))
                .thenReturn("WARNING");
        when(jdbc.query(contains("SELECT max(sampled_at)"), any(ResultSetExtractor.class), eq(EQUIPMENT_ID)))
                .thenReturn(null);
        return jdbc;
    }

    private JdbcTemplate jdbcWithAlarmToReconcile(UUID previousRunId) throws Exception {
        JdbcTemplate jdbc = configuredSnapshotJdbc();
        when(jdbc.query(contains("FROM fault_events f JOIN fault_codes fc"), any(RowMapper.class), eq(EQUIPMENT_ID)))
                .thenReturn(List.of(record("com.smartlineops.industrial.IndustrialService$ExistingAlarm",
                        "CV100-A01", ACTIVE_EVENT_ID, UUID.randomUUID())));
        when(jdbc.query(contains("SELECT run_id,sequence FROM equipment_status"), any(ResultSetExtractor.class), eq(EQUIPMENT_ID)))
                .thenReturn(record("com.smartlineops.industrial.IndustrialService$EquipmentProgress", previousRunId, 2L));
        return jdbc;
    }

    private IndustrialService service(JdbcTemplate jdbc, long sequence, Integer receipt) throws Exception {
        when(jdbc.queryForObject(contains("SELECT current_run_id,last_sequence"), any(RowMapper.class)))
                .thenReturn(record("com.smartlineops.industrial.IndustrialService$RunState", RUN_ID, sequence));
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SmartLineOpsProperties properties = new SmartLineOpsProperties();
        properties.getSecurity().setIndustrialSecret("test-secret");
        return new IndustrialService(jdbc, new ObjectMapper(), events, mock(RestClient.class), properties);
    }

    private ApiDtos.IndustrialSnapshot snapshot(UUID eventId, UUID runId, long sequence,
                                                 List<ApiDtos.EquipmentSnapshot> equipment) {
        List<ApiDtos.EquipmentSnapshot> completeEquipment = equipment.isEmpty()
                ? List.of(new ApiDtos.EquipmentSnapshot("CV-001", "RUNNING", java.util.Map.of(), List.of()))
                : equipment;
        return snapshotAt(eventId, runId, sequence, Instant.now(), completeEquipment);
    }

    private ApiDtos.IndustrialSnapshot snapshotAt(UUID eventId, UUID runId, long sequence, Instant observedAt,
                                                    List<ApiDtos.EquipmentSnapshot> equipment) {
        return new ApiDtos.IndustrialSnapshot(eventId, runId, sequence, observedAt, equipment);
    }

    private Object record(String className, Object... values) throws Exception {
        Class<?> type = Class.forName(className);
        Constructor<?> constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        return constructor.newInstance(values);
    }

    private void assertJsonbCast(List<String> statements, String insert) {
        assertThat(statements).filteredOn(statement -> statement.contains(insert))
                .singleElement().satisfies(statement -> assertThat(statement).contains("?::jsonb"));
    }

    private void assertReconciledAlarmHasGapEvidence(JdbcTemplate jdbc, Instant observedAt, String gapType) throws Exception {
        ArgumentCaptor<String> statements = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).update(statements.capture(), any(Object[].class));
        assertThat(statements.getAllValues()).filteredOn(statement -> statement.contains("UPDATE fault_events"))
                .singleElement().satisfies(statement -> assertThat(statement)
                        .contains("evidence=COALESCE(evidence,'{}'::jsonb)", "||?::jsonb"));

        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).update(contains("UPDATE fault_events"), parameters.capture());
        assertThat(parameters.getValue()[0]).isEqualTo(Timestamp.from(observedAt));
        assertThat(new ObjectMapper().readTree((String) parameters.getValue()[1]).path("dataGap").path("types").toString())
                .contains(gapType);
    }
}
