package com.smartlineops.synthetic;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

final class DatasetBuilder {
    static final String GENERATOR_VERSION = "1.0.0";
    static final String ANCHOR = "2026-12-02T00:00:00Z";
    static final long SEED = 20261202L;
    private static final Instant ANCHOR_INSTANT = Instant.parse(ANCHOR);
    private final Map<String, Object> factory;
    private final List<Object> faults;
    private final Random random = new Random(SEED);
    private final Map<String, Map<String, Object>> lineByCode = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> modelByCode = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> equipmentByCode = new LinkedHashMap<>();
    private final Map<String, List<Map<String, Object>>> faultsByModel = new LinkedHashMap<>();
    private final Map<String, UUID> lineIds = new LinkedHashMap<>();
    private final Map<String, UUID> modelIds = new LinkedHashMap<>();
    private final Map<String, UUID> equipmentIds = new LinkedHashMap<>();
    private final Map<String, UUID> faultIds = new LinkedHashMap<>();

    DatasetBuilder(Map<String, Object> factory, List<Object> faults) {
        this.factory = factory;
        this.faults = faults;
        indexSpecifications();
    }

    Map<String, Object> build(List<Map<String, Object>> documents) {
        List<Map<String, Object>> lines = buildLines();
        List<Map<String, Object>> models = buildModels();
        List<Map<String, Object>> equipment = buildEquipment();
        List<Map<String, Object>> faultCodes = buildFaultCodes();
        List<Map<String, Object>> incidents = new ArrayList<>();
        List<Map<String, Object>> faultEvents = new ArrayList<>();
        List<Map<String, Object>> records = new ArrayList<>();
        List<Map<String, Object>> recordFaultEvents = new ArrayList<>();
        List<Map<String, Object>> incidentFaultEvents = new ArrayList<>();
        List<Map<String, Object>> feedback = new ArrayList<>();
        buildHistory(incidents, faultEvents, records, incidentFaultEvents, recordFaultEvents, feedback);
        List<Map<String, Object>> statuses = buildEquipmentStatuses();
        List<Map<String, Object>> telemetry = buildTelemetry();

        Map<String, Object> seed = obj(
                "schemaVersion", 1, "generatorVersion", GENERATOR_VERSION, "seed", SEED,
                "anchor", ANCHOR, "synthetic", true, "source", "SEED",
                "lines", lines, "models", models, "equipment", equipment, "faultCodes", faultCodes,
                "equipmentStatuses", statuses, "telemetry", telemetry,
                "incidents", incidents, "faultEvents", faultEvents, "incidentFaultEvents", incidentFaultEvents,
                "maintenanceRecords", records, "recordFaultEvents", recordFaultEvents,
                "feedback", feedback, "documents", documents, "documentChunks", List.of());
        DataValidator.validateSeed(seed, factory, faults);
        return seed;
    }

    private void indexSpecifications() {
        for (Object raw : list(factory, "lines")) {
            Map<String, Object> row = map(raw);
            String code = string(row, "code"); lineByCode.put(code, row); lineIds.put(code, id("line:" + code));
        }
        for (Object raw : list(factory, "models")) {
            Map<String, Object> row = map(raw);
            String code = string(row, "code"); modelByCode.put(code, row); modelIds.put(code, id("model:" + code)); faultsByModel.put(code, new ArrayList<>());
        }
        for (Object raw : list(factory, "equipment")) {
            Map<String, Object> row = map(raw);
            String code = string(row, "code"); equipmentByCode.put(code, row); equipmentIds.put(code, id("equipment:" + code));
        }
        for (Object raw : faults) {
            Map<String, Object> row = map(raw);
            String modelCode = string(row, "modelCode"); String code = string(row, "code");
            Map<String, Object> enriched = new LinkedHashMap<>(row);
            enriched.put("id", id("fault:" + modelCode + ":" + code).toString());
            enriched.put("modelId", modelIds.get(modelCode).toString());
            faultsByModel.get(modelCode).add(enriched);
            faultIds.put(modelCode + ":" + code, id("fault:" + modelCode + ":" + code));
        }
    }

    private List<Map<String, Object>> buildLines() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object raw : list(factory, "lines")) {
            Map<String, Object> spec = map(raw);
            out.add(obj("id", lineIds.get(string(spec, "code")).toString(), "code", string(spec, "code"),
                    "name", string(spec, "name"), "description", string(spec, "description"), "sortOrder", number(spec, "sortOrder")));
        }
        return out;
    }

    private List<Map<String, Object>> buildModels() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object raw : list(factory, "models")) {
            Map<String, Object> spec = map(raw);
            out.add(obj("id", modelIds.get(string(spec, "code")).toString(), "code", string(spec, "code"),
                    "type", string(spec, "type"), "description", string(spec, "description"),
                    "synthetic", true, "specs", spec.get("specs")));
        }
        return out;
    }

    private List<Map<String, Object>> buildEquipment() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object raw : list(factory, "equipment")) {
            Map<String, Object> spec = map(raw); String code = string(spec, "code");
            Object upstream = spec.get("upstreamCode");
            out.add(obj("id", equipmentIds.get(code).toString(), "code", code,
                    "lineId", lineIds.get(string(spec, "lineCode")).toString(),
                    "lineCode", string(spec, "lineCode"), "modelId", modelIds.get(string(spec, "modelCode")).toString(),
                    "modelCode", string(spec, "modelCode"), "name", string(spec, "name"),
                    "position", number(spec, "position"), "upstreamEquipmentId", upstream == null ? null : equipmentIds.get(String.valueOf(upstream)).toString(),
                    "upstreamCode", upstream, "synthetic", true));
        }
        return out;
    }

    private List<Map<String, Object>> buildFaultCodes() {
        List<Map<String, Object>> out = new ArrayList<>();
        faultsByModel.values().forEach(out::addAll);
        return out;
    }

    private void buildHistory(List<Map<String, Object>> incidents, List<Map<String, Object>> events,
                              List<Map<String, Object>> records, List<Map<String, Object>> incidentRefs,
                              List<Map<String, Object>> recordRefs, List<Map<String, Object>> feedback) {
        List<Map<String, Object>> equipmentSpecs = list(factory, "equipment").stream().map(DatasetBuilder::map).toList();
        List<String> causeText = List.of(
                "機構阻力增加，清理後運轉恢復；此結論僅適用本筆模擬事件。",
                "感測回饋接點狀態不穩，依模擬流程重新固定後觀察正常。",
                "工件進料節拍不一致，調整流程銜接後完成空載觀察。",
                "視覺樣本與光源同步狀態偏移，重新確認流程後結果穩定。",
                "經授權人員檢查後確認固定狀態異常，依廠內程序處置。");
        List<List<Map<String, Object>>> recordRowsByIncident = new ArrayList<>();

        for (int i = 0; i < 70; i++) {
            Map<String, Object> eq = equipmentSpecs.get(i % equipmentSpecs.size());
            String equipmentCode = string(eq, "code"); String modelCode = string(eq, "modelCode");
            List<Map<String, Object>> availableFaults = faultsByModel.get(modelCode);
            Instant opened = historicalInstant();
            String incidentNo = String.format("INC-%04d", i + 1);
            String incidentId = id("incident:" + incidentNo).toString();
            List<Map<String, Object>> incidentEvents = new ArrayList<>();
            int incidentEventCount = i < 30 ? 2 : 1;
            for (int e = 0; e < incidentEventCount; e++) {
                Map<String, Object> fault = availableFaults.get(Math.floorMod(i * 3 + e * 2, availableFaults.size()));
                Instant raised = opened.plusSeconds(e * (60L + random.nextInt(180)));
                Instant cleared = opened.plusSeconds(6L * 3600 + random.nextInt(9 * 3600) + e * 120L);
                String eventId = id("fault-event:" + incidentNo + ":" + e).toString();
                String occurrenceId = id("occurrence:" + incidentNo + ":" + e).toString();
                Map<String, Object> event = obj("id", eventId, "equipmentId", equipmentIds.get(equipmentCode).toString(),
                        "equipmentCode", equipmentCode, "modelCode", modelCode,
                        "faultCodeId", string(fault, "id"), "faultCode", string(fault, "code"),
                        "occurrenceId", occurrenceId, "incidentId", incidentId,
                        "raisedAt", raised.toString(), "clearedAt", cleared.toString(),
                        "acknowledgedAt", raised.plusSeconds(120).toString(), "status", "CLEARED",
                        "evidence", evidence(modelCode, string(fault, "code"), i), "synthetic", true);
                events.add(event); incidentEvents.add(event);
                incidentRefs.add(obj("incidentId", incidentId, "faultEventId", eventId, "linkedAt", raised.toString()));
            }
            int attempts = i < 10 ? 2 : 1;
            boolean causeConfirmed = (i % 4 != 0) && (i % 7 != 0);
            String confirmedCause = causeConfirmed ? causeText.get(i % causeText.size()) : null;
            // 未確認原因一律不存文字，避免把推測包裝成已確認事實。
            if (!causeConfirmed) confirmedCause = null;
            Instant firstStart = opened.plusSeconds(20L * 60 + random.nextInt(20 * 60));
            List<Map<String, Object>> incidentRecords = new ArrayList<>();
            Instant finalFinish = firstStart;
            for (int attempt = 0; attempt < attempts; attempt++) {
                Instant started = attempt == 0 ? firstStart : finalFinish.plusSeconds(30L * 60 + random.nextInt(90 * 60));
                Instant finished = started.plusSeconds(30L * 60 + random.nextInt(150 * 60));
                finalFinish = finished;
                String recordNo = String.format("MR-%04d", records.size() + 1);
                String recordId = id("maintenance-record:" + recordNo).toString();
                boolean failedFirstAttempt = attempts == 2 && attempt == 0;
                String result = failedFirstAttempt ? "FAILED" : "RESOLVED";
                String action = failedFirstAttempt
                        ? "依安全程序停止並記錄現象；本次檢查未排除異常，轉交授權工程師接續處理。"
                        : "由授權工程師依實際廠區安全程序檢查並處置，完成空載觀察後確認本次模擬設備狀態正常。";
                boolean recordCauseConfirmed = causeConfirmed && !failedFirstAttempt;
                Map<String, Object> record = obj("id", recordId, "recordNo", recordNo,
                        "incidentId", incidentId, "equipmentId", equipmentIds.get(equipmentCode).toString(),
                        "equipmentCode", equipmentCode, "causeStatus", recordCauseConfirmed ? "CONFIRMED" : "UNCONFIRMED",
                        "confirmedCause", recordCauseConfirmed ? confirmedCause : null, "actionTaken", action, "result", result,
                        "startedAt", started.toString(), "finishedAt", finished.toString(),
                        "downtimeMinutes", Math.toIntExact(ChronoUnit.MINUTES.between(opened, finished)),
                        "createdByUsername", "admin", "confirmedAt", finished.plusSeconds(300).toString(),
                        "source", "SEED", "synthetic", true, "incidentAlarmRefs", incidentEvents.stream().map(e -> e.get("occurrenceId")).toList());
                records.add(record); incidentRecords.add(record);
                for (Map<String, Object> event : incidentEvents) {
                    recordRefs.add(obj("maintenanceRecordId", recordId, "faultEventId", event.get("id")));
                }
            }
            recordRowsByIncident.add(incidentRecords);
            Instant resolved = finalFinish.plusSeconds(300);
            Instant closed = opened.plusSeconds(20L * 3600 + random.nextInt(4 * 3600));
            incidents.add(obj("id", incidentId, "equipmentId", equipmentIds.get(equipmentCode).toString(),
                    "equipmentCode", equipmentCode, "incidentNo", incidentNo, "status", "CLOSED",
                    "openedAt", opened.toString(), "resolvedAt", resolved.toString(), "closedAt", closed.toString(),
                    "confirmedCause", causeConfirmed ? confirmedCause : null,
                    "causeStatus", causeConfirmed ? "CONFIRMED" : "UNCONFIRMED", "assignedUsername", "admin",
                    "version", 0, "incidentAlarmRefs", incidentEvents.stream().map(e -> e.get("occurrenceId")).toList()));
        }

        for (int i = 0; i < 30; i++) {
            int incidentIndex = (i * 11 + 3) % 70;
            Map<String, Object> incident = incidents.get(incidentIndex);
            List<Map<String, Object>> relatedRecords = recordRowsByIncident.get(incidentIndex);
            Map<String, Object> linkedRecord = relatedRecords.get(relatedRecords.size() - 1);
            String comment = i % 3 == 0
                    ? "步驟說明清楚，仍依現場安全程序確認後再處置。"
                    : i % 3 == 1 ? "有助於整理觀察方向；根因由工程師依現場資料確認。"
                    : "建議補上發生前後的設備狀態與量測時間。";
            Instant submitted = Instant.parse(string(linkedRecord, "confirmedAt")).plusSeconds(600 + random.nextInt(86400));
            feedback.add(obj("id", id("feedback:" + i).toString(), "messageId", null,
                    "maintenanceRecordId", linkedRecord.get("id"), "incidentId", incident.get("id"),
                    "helpful", i % 4 != 0, "comment", comment, "submittedByUsername", "admin",
                    "confirmedAt", submitted.toString(), "synthetic", true));
        }
    }

    private Map<String, Object> evidence(String modelCode, String code, int index) {
        Map<String, Object> metrics = metrics(modelCode, index);
        // 事件 evidence 只保存故障判讀所需指標，避免把無時間序列依據的計數當作趨勢資料。
        if (modelCode.startsWith("VS-")) metrics.remove("inspectionCount");
        Map<String, Object> evidence = obj("modelCode", modelCode, "faultCode", code, "metricSnapshot", metrics,
                "observation", "模擬歷史資料；此 evidence 不代表真實設備量測。");
        if (code.endsWith("E003")) evidence.put("preStopMotorCurrentPeakA", new BigDecimal("12.8"));
        if (modelCode.equals("CV-A100") && code.equals("CV-E007")) evidence.put("motorTempC", 84);
        if (modelCode.equals("CV-B200") && code.equals("CV-E007")) evidence.put("driveTempC", 80);
        return evidence;
    }

    private List<Map<String, Object>> buildEquipmentStatuses() {
        List<Map<String, Object>> out = new ArrayList<>(); int i = 0;
        for (Object raw : list(factory, "equipment")) {
            Map<String, Object> spec = map(raw); String code = string(spec, "code"); String model = string(spec, "modelCode");
            int metricsIndex = model.startsWith("VS-") ? 26_000 + i : i;
            out.add(obj("equipmentId", equipmentIds.get(code).toString(), "equipmentCode", code,
                    "operatingState", "RUNNING", "alarmLevel", "NONE", "metrics", metrics(model, metricsIndex),
                    "observedAt", ANCHOR, "receivedAt", ANCHOR,
                    "runId", id("run:seed:20261202").toString(), "sequence", i + 1)); i++;
        }
        return out;
    }

    private List<Map<String, Object>> buildTelemetry() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object raw : list(factory, "equipment")) {
            Map<String, Object> spec = map(raw); String code = string(spec, "code"); String model = string(spec, "modelCode");
            int baseCount = 20_000 + random.nextInt(5000);
            for (int sample = 0; sample < 12; sample++) {
                Instant sampledAt = ANCHOR_INSTANT.minusSeconds((12L - sample) * 300L);
                out.add(obj("id", id("telemetry:" + code + ":" + sample).toString(),
                        "equipmentId", equipmentIds.get(code).toString(), "equipmentCode", code,
                        "sampledAt", sampledAt.toString(), "metrics", metrics(model, baseCount + sample),
                        "runId", id("run:seed:20261202").toString()));
            }
        }
        return out;
    }

    private Map<String, Object> metrics(String model, int index) {
        if (model.startsWith("CV-")) {
            Map<String, Object> m = obj("motorTempC", decimal(47 + Math.floorMod(index, 9), 1),
                    "motorCurrentA", decimal(3.5 + Math.floorMod(index, 24) / 10.0, 1),
                    "speedMps", decimal(0.68 + Math.floorMod(index, 17) / 100.0, 2));
            if (model.equals("CV-B200")) m.put("driveTempC", decimal(49 + Math.floorMod(index, 10), 1));
            return m;
        }
        if (model.startsWith("RB-")) return obj("servoLoadPct", decimal(34 + Math.floorMod(index, 24), 1),
                "cycleTimeS", decimal(4.2 + Math.floorMod(index, 17) / 10.0, 1),
                "positionDeviationMm", decimal(0.15 + Math.floorMod(index, 30) / 100.0, 2));
        return obj("cameraConnected", true, "inspectionCount", Math.max(0, index),
                "imageQualityPct", decimal(91 + Math.floorMod(index, 8), 1));
    }

    private Instant historicalInstant() {
        int dayOffset = 3 + random.nextInt(88); // 保留完成維修與交接時間，且歷史最早不超過 90 天。
        int secondOfDay = random.nextInt(24 * 60 * 60);
        return ANCHOR_INSTANT.minus(dayOffset, ChronoUnit.DAYS).plusSeconds(secondOfDay);
    }

    private static BigDecimal decimal(double value, int scale) { return BigDecimal.valueOf(value).setScale(scale, java.math.RoundingMode.HALF_UP); }
    static UUID id(String name) { return UUID.nameUUIDFromBytes(("smartline-ops:" + name).getBytes(StandardCharsets.UTF_8)); }
    static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put(String.valueOf(pairs[i]), pairs[i + 1]);
        return result;
    }
    @SuppressWarnings("unchecked") static Map<String, Object> map(Object value) { return (Map<String, Object>) value; }
    @SuppressWarnings("unchecked") static List<Object> list(Map<String, Object> value, String key) { return (List<Object>) value.get(key); }
    static String string(Map<String, Object> value, String key) { return String.valueOf(value.get(key)); }
    static int number(Map<String, Object> value, String key) { return ((Number) value.get(key)).intValue(); }
}
