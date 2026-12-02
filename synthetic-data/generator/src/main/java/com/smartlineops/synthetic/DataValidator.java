package com.smartlineops.synthetic;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DataValidator {
    private DataValidator() {}

    static void validateSeed(Map<String, Object> seed, Map<String, Object> factory, List<Object> faultSpec) {
        require(DatasetBuilder.number(seed, "schemaVersion") == 1, "seed schemaVersion 必須為 1");
        require(DatasetBuilder.number(seed, "seed") == DatasetBuilder.SEED, "seed 值不符規格");
        require(DatasetBuilder.string(seed, "anchor").equals(DatasetBuilder.ANCHOR), "時間錨點不符規格");
        require(Boolean.TRUE.equals(seed.get("synthetic")), "seed 必須保留合成資料標記");
        require(DatasetBuilder.list(seed, "lines").size() == 2, "產線數必須為 2");
        require(DatasetBuilder.list(seed, "models").size() == 6, "型號數必須為 6");
        require(DatasetBuilder.list(seed, "equipment").size() == 6, "設備數必須為 6");
        require(DatasetBuilder.list(seed, "faultCodes").size() == 30, "故障碼數必須為 30");
        require(DatasetBuilder.list(seed, "incidents").size() == 70, "維修事件數必須為 70");
        require(DatasetBuilder.list(seed, "faultEvents").size() == 100, "歷史告警數必須為 100");
        require(DatasetBuilder.list(seed, "maintenanceRecords").size() == 80, "維修嘗試數必須為 80");
        require(DatasetBuilder.list(seed, "feedback").size() == 30, "回饋數必須為 30");
        require(DatasetBuilder.list(seed, "incidentFaultEvents").size() == 100, "incident 告警關聯數必須為 100");
        require(DatasetBuilder.list(seed, "equipmentStatuses").size() == 6, "每台設備必須有一筆目前狀態");
        require(DatasetBuilder.list(seed, "telemetry").size() == 72, "每台設備必須有 12 筆近期 telemetry");
        require(DatasetValidator.countEquipmentFaults(seed) == 30, "型號故障碼關聯須與規格一致");
        require(DatasetBuilder.list(seed, "documents").size() == 30, "文件 metadata 數必須為 30");
        require(DatasetBuilder.list(seed, "documentChunks").isEmpty(), "尚未索引的原始文件不可偽裝成已切塊資料");
        validateUniqueIds(seed);
        validateFactoryRefs(seed);
        validateFaultRefs(seed);
        validateTimeAndHistory(seed);
        validateHistoryDistribution(seed);
        validateTelemetry(seed);
        validateFeedback(seed);
        validateDocumentMetadata(seed);
        require(DatasetBuilder.list(seed, "equipmentStatuses").stream().allMatch(row -> "NONE".equals(DatasetBuilder.string(DatasetBuilder.map(row), "alarmLevel"))),
                "歷史 seed 不得建立目前 active alarm 狀態");
        require(faultSpec.size() == 30 && DatasetBuilder.list(factory, "equipment").size() == 6, "權威規格檔數量錯誤");
    }

    private static void validateUniqueIds(Map<String, Object> seed) {
        Set<String> ids = new HashSet<>();
        for (String key : List.of("lines", "models", "equipment", "faultCodes", "incidents", "faultEvents", "maintenanceRecords", "feedback", "telemetry")) {
            for (Object raw : DatasetBuilder.list(seed, key)) {
                Map<String, Object> row = DatasetBuilder.map(raw);
                Object id = row.get(key.equals("equipmentStatuses") ? "equipmentId" : "id");
                if (id != null && !key.equals("telemetry") && !ids.add(String.valueOf(id))) throw new IllegalStateException("UUID 重複：" + id);
            }
        }
        uniqueBy(seed, "lines", "code"); uniqueBy(seed, "models", "code"); uniqueBy(seed, "equipment", "code");
        uniqueBy(seed, "faultEvents", "occurrenceId"); uniqueBy(seed, "incidents", "incidentNo"); uniqueBy(seed, "maintenanceRecords", "recordNo");
    }

    private static void validateFactoryRefs(Map<String, Object> seed) {
        Map<String, Map<String, Object>> lines = index(seed, "lines", "id");
        Map<String, Map<String, Object>> models = index(seed, "models", "id");
        Map<String, Map<String, Object>> equipment = index(seed, "equipment", "id");
        Map<String, Map<String, Object>> incidents = index(seed, "incidents", "id");
        for (Object raw : DatasetBuilder.list(seed, "equipment")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            require(lines.containsKey(DatasetBuilder.string(row, "lineId")), "設備產線 FK 不存在：" + row.get("code"));
            require(models.containsKey(DatasetBuilder.string(row, "modelId")), "設備型號 FK 不存在：" + row.get("code"));
            if (row.get("upstreamEquipmentId") != null) require(equipment.containsKey(String.valueOf(row.get("upstreamEquipmentId"))), "上游設備 FK 不存在");
        }
        for (Object raw : DatasetBuilder.list(seed, "incidents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            require(equipment.containsKey(DatasetBuilder.string(row, "equipmentId")), "incident 設備 FK 不存在");
            if (row.get("confirmedCause") == null) require("UNCONFIRMED".equals(row.get("causeStatus")), "未確認原因不可有 confirmed cause");
            if ("CONFIRMED".equals(row.get("causeStatus"))) require(row.get("confirmedCause") != null, "已確認原因不可為空");
        }
        for (Object raw : DatasetBuilder.list(seed, "maintenanceRecords")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            Map<String, Object> incident = incidents.get(DatasetBuilder.string(row, "incidentId"));
            require(incident != null, "維修紀錄 incident FK 不存在");
            require(DatasetBuilder.string(incident, "equipmentId").equals(DatasetBuilder.string(row, "equipmentId")), "維修紀錄設備須與事件相同");
            if ("CONFIRMED".equals(row.get("causeStatus"))) require(row.get("confirmedCause") != null, "維修紀錄已確認原因不可為空");
            else require(row.get("confirmedCause") == null, "未確認維修原因不可保存根因文字");
        }
    }

    private static void validateFaultRefs(Map<String, Object> seed) {
        Map<String, Map<String, Object>> equipment = index(seed, "equipment", "id");
        Map<String, Map<String, Object>> faultCodes = index(seed, "faultCodes", "id");
        Map<String, Map<String, Object>> incidents = index(seed, "incidents", "id");
        Map<String, Map<String, Object>> events = index(seed, "faultEvents", "id");
        Map<String, Map<String, Object>> records = index(seed, "maintenanceRecords", "id");
        for (Object raw : DatasetBuilder.list(seed, "faultEvents")) {
            Map<String, Object> event = DatasetBuilder.map(raw);
            Map<String, Object> eq = equipment.get(DatasetBuilder.string(event, "equipmentId"));
            Map<String, Object> fault = faultCodes.get(DatasetBuilder.string(event, "faultCodeId"));
            require(eq != null && fault != null, "告警設備或故障碼 FK 不存在");
            require(DatasetBuilder.string(eq, "modelId").equals(DatasetBuilder.string(fault, "modelId")), "故障碼型號與設備不符");
            require(incidents.containsKey(DatasetBuilder.string(event, "incidentId")), "告警 incident FK 不存在");
            require("CLEARED".equals(event.get("status")), "seed 中歷史告警必須全部 CLEARED");
        }
        Set<String> incidentEventPairs = new HashSet<>();
        Map<String, List<String>> eventOccurrencesByIncident = new HashMap<>();
        for (Object raw : DatasetBuilder.list(seed, "incidentFaultEvents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            String incidentId = DatasetBuilder.string(row, "incidentId"); String eventId = DatasetBuilder.string(row, "faultEventId");
            require(incidents.containsKey(incidentId) && events.containsKey(eventId), "incidentFaultEvents FK 不存在");
            require(incidentEventPairs.add(incidentId + ":" + eventId), "incidentFaultEvents 關聯重複");
            require(incidentId.equals(events.get(eventId).get("incidentId")), "關聯表事件與 incident 不一致");
            eventOccurrencesByIncident.computeIfAbsent(incidentId, ignored -> new ArrayList<>()).add(DatasetBuilder.string(events.get(eventId), "occurrenceId"));
        }
        require(incidentEventPairs.size() == 100, "每筆告警必須連到一個 incident");
        for (Object raw : DatasetBuilder.list(seed, "incidents")) {
            Map<String, Object> incident = DatasetBuilder.map(raw);
            List<String> declared = list(incident.get("incidentAlarmRefs")).stream().map(String::valueOf).sorted().toList();
            List<String> linked = eventOccurrencesByIncident.getOrDefault(DatasetBuilder.string(incident, "id"), List.of()).stream().sorted().toList();
            require(declared.equals(linked), "incidentAlarmRefs 與關聯表不一致：" + incident.get("incidentNo"));
        }
        Set<String> recordEventPairs = new HashSet<>();
        for (Object raw : DatasetBuilder.list(seed, "recordFaultEvents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            String recordId = DatasetBuilder.string(row, "maintenanceRecordId"); String eventId = DatasetBuilder.string(row, "faultEventId");
            require(records.containsKey(recordId) && events.containsKey(eventId), "維修紀錄告警關聯 FK 不存在");
            require(recordEventPairs.add(recordId + ":" + eventId), "重複維修紀錄告警關聯");
            require(records.get(recordId).get("incidentId").equals(events.get(eventId).get("incidentId")), "維修紀錄與告警須屬同一 incident");
            List<String> refs = list(records.get(recordId).get("incidentAlarmRefs")).stream().map(String::valueOf).toList();
            require(refs.contains(events.get(eventId).get("occurrenceId")), "maintenance incidentAlarmRefs 不含關聯 occurrence");
        }
        require(recordEventPairs.size() == 120, "維修嘗試與告警關聯數須完整");
    }

    private static void validateHistoryDistribution(Map<String, Object> seed) {
        Map<String, Integer> eventCount = new HashMap<>();
        for (Object raw : DatasetBuilder.list(seed, "faultEvents")) {
            Map<String, Object> event = DatasetBuilder.map(raw);
            eventCount.merge(DatasetBuilder.string(event, "incidentId"), 1, Integer::sum);
        }
        require(eventCount.values().stream().filter(count -> count == 2).count() == 30, "恰有 30 個 incident 應各有兩筆告警");
        require(eventCount.values().stream().filter(count -> count == 1).count() == 40, "其餘 40 個 incident 應各有一筆告警");
        Map<String, List<String>> results = new HashMap<>();
        for (Object raw : DatasetBuilder.list(seed, "maintenanceRecords")) {
            Map<String, Object> record = DatasetBuilder.map(raw);
            results.computeIfAbsent(DatasetBuilder.string(record, "incidentId"), ignored -> new ArrayList<>()).add(DatasetBuilder.string(record, "result"));
        }
        require(results.values().stream().filter(values -> values.size() == 2).count() == 10, "恰有 10 個 incident 應各有兩次維修嘗試");
        require(results.values().stream().filter(values -> values.size() == 1).count() == 60, "其餘 60 個 incident 應各有一次維修嘗試");
        long failed = results.values().stream().flatMap(List::stream).filter("FAILED"::equals).count();
        long resolved = results.values().stream().flatMap(List::stream).filter("RESOLVED"::equals).count();
        require(failed == 10 && resolved == 70, "歷史嘗試應含 10 次失敗與 70 次成功，且失敗案例有後續成功");
        for (List<String> values : results.values()) if (values.size() == 2) require(values.equals(List.of("FAILED", "RESOLVED")), "多次嘗試需先失敗後成功");
    }

    private static void validateTelemetry(Map<String, Object> seed) {
        Map<String, Map<String, Object>> equipment = index(seed, "equipment", "id");
        Map<String, Map<String, Object>> statuses = new HashMap<>();
        for (Object raw : DatasetBuilder.list(seed, "equipmentStatuses")) {
            Map<String, Object> status = DatasetBuilder.map(raw);
            String equipmentId = DatasetBuilder.string(status, "equipmentId");
            require(equipment.containsKey(equipmentId), "目前狀態設備 FK 不存在");
            require(statuses.putIfAbsent(equipmentId, status) == null, "設備目前狀態重複");
            require(Instant.parse(DatasetBuilder.string(status, "observedAt")).equals(Instant.parse(DatasetBuilder.ANCHOR)), "目前狀態時間應固定為 anchor");
        }
        Map<String, List<Map<String, Object>>> samples = new HashMap<>();
        for (Object raw : DatasetBuilder.list(seed, "telemetry")) {
            Map<String, Object> sample = DatasetBuilder.map(raw);
            String equipmentId = DatasetBuilder.string(sample, "equipmentId");
            require(equipment.containsKey(equipmentId), "telemetry 設備 FK 不存在");
            Instant sampledAt = Instant.parse(DatasetBuilder.string(sample, "sampledAt"));
            require(sampledAt.isBefore(Instant.parse(DatasetBuilder.ANCHOR)) && !sampledAt.isBefore(Instant.parse(DatasetBuilder.ANCHOR).minus(60, ChronoUnit.MINUTES)), "telemetry 時間不在最近一小時");
            samples.computeIfAbsent(equipmentId, ignored -> new ArrayList<>()).add(sample);
        }
        require(samples.size() == 6 && samples.values().stream().allMatch(rows -> rows.size() == 12), "每台設備應有 12 筆 telemetry");
        for (Map.Entry<String, List<Map<String, Object>>> entry : samples.entrySet()) {
            List<Map<String, Object>> rows = entry.getValue().stream().sorted(java.util.Comparator.comparing(row -> Instant.parse(DatasetBuilder.string(row, "sampledAt")))).toList();
            Map<String, Object> eq = equipment.get(entry.getKey());
            if (DatasetBuilder.string(eq, "modelCode").startsWith("VS-")) {
                long previous = -1;
                for (Map<String, Object> row : rows) {
                    long current = ((Number) DatasetBuilder.map(row.get("metrics")).get("inspectionCount")).longValue();
                    require(current >= previous, "inspectionCount 不可倒退"); previous = current;
                }
                long current = ((Number) DatasetBuilder.map(statuses.get(entry.getKey()).get("metrics")).get("inspectionCount")).longValue();
                require(current > previous, "目前 inspectionCount 必須高於歷史 telemetry");
            }
        }
    }

    private static void validateTimeAndHistory(Map<String, Object> seed) {
        Instant anchor = Instant.parse(DatasetBuilder.ANCHOR); Instant earliest = anchor.minus(90, ChronoUnit.DAYS);
        Map<String, Map<String, Object>> incidents = index(seed, "incidents", "id");
        for (Object raw : DatasetBuilder.list(seed, "incidents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            Instant opened = Instant.parse(DatasetBuilder.string(row, "openedAt"));
            Instant resolved = Instant.parse(DatasetBuilder.string(row, "resolvedAt"));
            Instant closed = Instant.parse(DatasetBuilder.string(row, "closedAt"));
            require(!opened.isBefore(earliest) && opened.isBefore(anchor), "incident 時間超出 90 天歷史範圍");
            require(!resolved.isBefore(opened) && !closed.isBefore(resolved) && closed.isBefore(anchor), "incident 時序錯誤或完成時間晚於 anchor");
            require("CLOSED".equals(row.get("status")), "歷史 seed incident 必須是終態 CLOSED");
        }
        for (Object raw : DatasetBuilder.list(seed, "faultEvents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            Instant raised = Instant.parse(DatasetBuilder.string(row, "raisedAt"));
            Instant cleared = Instant.parse(DatasetBuilder.string(row, "clearedAt"));
            require(!raised.isBefore(earliest) && raised.isBefore(cleared) && cleared.isBefore(anchor), "fault event 時序錯誤");
            Instant incidentOpened = Instant.parse(DatasetBuilder.string(incidents.get(DatasetBuilder.string(row, "incidentId")), "openedAt"));
            require(!raised.isBefore(incidentOpened), "告警不可早於 incident");
        }
        for (Object raw : DatasetBuilder.list(seed, "maintenanceRecords")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            Instant start = Instant.parse(DatasetBuilder.string(row, "startedAt"));
            Instant finish = Instant.parse(DatasetBuilder.string(row, "finishedAt"));
            Instant confirmed = Instant.parse(DatasetBuilder.string(row, "confirmedAt"));
            require(!start.isBefore(earliest) && !finish.isBefore(start) && !confirmed.isBefore(finish) && confirmed.isBefore(anchor), "維修紀錄時間順序錯誤");
            require(((Number) row.get("downtimeMinutes")).intValue() >= 0, "停機時間不可為負數");
            Map<String, Object> incident = incidents.get(DatasetBuilder.string(row, "incidentId"));
            require(!finish.isAfter(Instant.parse(DatasetBuilder.string(incident, "resolvedAt"))), "維修紀錄不可晚於事件結案");
        }
    }

    private static void validateFeedback(Map<String, Object> seed) {
        Map<String, Map<String, Object>> records = index(seed, "maintenanceRecords", "id");
        Map<String, Map<String, Object>> incidents = index(seed, "incidents", "id");
        for (Object raw : DatasetBuilder.list(seed, "feedback")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            require(row.get("incidentId") != null || row.get("maintenanceRecordId") != null || row.get("messageId") != null, "feedback 必須有關聯資料");
            if (row.get("incidentId") != null) require(incidents.containsKey(String.valueOf(row.get("incidentId"))), "feedback incident FK 不存在");
            if (row.get("maintenanceRecordId") != null) require(records.containsKey(String.valueOf(row.get("maintenanceRecordId"))), "feedback record FK 不存在");
            Instant at = Instant.parse(DatasetBuilder.string(row, "confirmedAt"));
            require(at.isBefore(Instant.parse(DatasetBuilder.ANCHOR)), "回饋日期不可晚於時間錨點");
        }
    }

    private static void validateDocumentMetadata(Map<String, Object> seed) {
        Set<String> paths = new HashSet<>();
        for (Object raw : DatasetBuilder.list(seed, "documents")) {
            Map<String, Object> row = DatasetBuilder.map(raw);
            require(paths.add(DatasetBuilder.string(row, "storagePath")), "文件 storage path 重複");
            require("PENDING".equals(row.get("status")) && Boolean.FALSE.equals(row.get("currentVersion")), "未索引文件狀態須為 PENDING");
            require(row.get("modelId") == null || row.get("modelCode") != null, "文件型號 ID 與 code 欄位不一致");
            require(String.valueOf(row.get("sha256")).matches("[0-9a-f]{64}"), "文件 SHA-256 格式錯誤");
        }
    }

    static void validateFiles(Path root) throws Exception {
        Path seedPath = root.resolve("synthetic-data/database/seed.json");
        Path factoryPath = root.resolve("synthetic-data/specification/factory-spec.json");
        Path faultsPath = root.resolve("synthetic-data/specification/fault-codes.json");
        Map<String, Object> seed = DatasetBuilder.map(Json.parse(Files.readString(seedPath, StandardCharsets.UTF_8)));
        Map<String, Object> factory = DatasetBuilder.map(Json.parse(Files.readString(factoryPath, StandardCharsets.UTF_8)));
        List<Object> faults = list(Json.parse(Files.readString(faultsPath, StandardCharsets.UTF_8)));
        validateSeed(seed, factory, faults);

        List<Map<String, Object>> documents = DatasetBuilder.list(seed, "documents").stream().map(DatasetBuilder::map).toList();
        Map<String, Integer> counts = new HashMap<>();
        for (Map<String, Object> doc : documents) {
            Path file = root.resolve(DatasetBuilder.string(doc, "storagePath")).normalize();
            require(file.startsWith(root.normalize()) && Files.isRegularFile(file), "文件不存在或路徑越界：" + file);
            byte[] bytes = Files.readAllBytes(file);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            require(hash.equals(doc.get("sha256")), "文件 SHA-256 不符：" + file.getFileName());
            String extension = file.getFileName().toString().substring(file.getFileName().toString().lastIndexOf('.') + 1);
            counts.merge(extension, 1, Integer::sum);
            switch (extension) {
                case "pdf" -> require(DocumentFactory.validatePdf(bytes).matches("(?s).*[一-鿿].*"), "PDF 文字抽取失敗");
                case "docx" -> DocumentFactory.validateDocx(bytes);
                case "xlsx" -> DocumentFactory.validateXlsx(bytes);
                case "txt" -> DocumentFactory.validateTxt(bytes);
                default -> throw new IllegalStateException("文件格式錯誤：" + extension);
            }
        }
        require(counts.equals(Map.of("pdf", 10, "docx", 8, "xlsx", 6, "txt", 6)), "原始文件格式配額錯誤：" + counts);

        Map<String, Object> manifest = DatasetBuilder.map(Json.parse(Files.readString(root.resolve("synthetic-data/manifest.json"), StandardCharsets.UTF_8)));
        require("smartline-ops-synthetic-data".equals(manifest.get("generator")), "manifest generator 標記錯誤");
        require(DatasetBuilder.list(manifest, "files").size() == 33, "manifest 應列 seed、gold、scenario 與 30 個原始文件");
        for (Object raw : DatasetBuilder.list(manifest, "files")) {
            Map<String, Object> entry = DatasetBuilder.map(raw);
            Path file = root.resolve(DatasetBuilder.string(entry, "path")).normalize();
            require(file.startsWith(root.normalize()) && Files.isRegularFile(file), "manifest 檔案不存在或路徑越界");
            byte[] bytes = Files.readAllBytes(file);
            require(bytes.length == ((Number) entry.get("sizeBytes")).intValue(), "manifest 檔案大小不符");
            require(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(entry.get("sha256")), "manifest SHA-256 不符：" + file);
        }
        Map<String, Object> gold = DatasetBuilder.map(Json.parse(Files.readString(root.resolve("synthetic-data/evaluation/gold.json"), StandardCharsets.UTF_8)));
        require(DatasetBuilder.list(gold, "cases").size() == 30, "gold case 數量必須為 30");
        validateGold(gold);
        Map<String, Object> scenarios = DatasetBuilder.map(Json.parse(Files.readString(root.resolve("synthetic-data/scenarios/scenarios.json"), StandardCharsets.UTF_8)));
        require(DatasetBuilder.list(scenarios, "scenarios").size() == 12, "scenario 數量必須為 12");
        String fontLicense = Files.readString(root.resolve("synthetic-data/resources/fonts/OFL.txt"), StandardCharsets.UTF_8);
        require(fontLicense.contains("SIL Open Font License, Version 1.1"), "Noto Sans TC OFL 授權檔缺失");
    }

    private static void validateGold(Map<String, Object> gold) {
        Map<String, Integer> counts = new HashMap<>();
        for (Object raw : DatasetBuilder.list(gold, "cases")) {
            Map<String, Object> item = DatasetBuilder.map(raw);
            for (String key : List.of("caseId", "category", "question", "initialState", "expectedEquipmentIds", "expectedAlarmCodes", "requiredFacts", "forbiddenClaims", "expectedSourceIdsOrLocators", "expectedTools", "evaluationNotes")) {
                require(item.containsKey(key), "gold 缺少欄位：" + key);
            }
            counts.merge(DatasetBuilder.string(item, "category"), 1, Integer::sum);
        }
        require(counts.getOrDefault("設備/型號/即時狀態", 0) == 3, "gold 狀態題需 3 題");
        require(counts.getOrDefault("錯誤碼及型號歧義", 0) == 4, "gold 型號歧義題需 4 題");
        require(counts.getOrDefault("四格式文件與來源定位", 0) == 5, "gold 文件來源題需 5 題");
        require(counts.getOrDefault("歷史案例", 0) == 4, "gold 歷史題需 4 題");
        require(counts.getOrDefault("跨來源/多重告警/跨設備診斷", 0) == 8, "gold 多來源題需 8 題");
        require(counts.getOrDefault("不足/安全/寫入邊界", 0) == 6, "gold 安全題需 6 題");
    }

    private static Map<String, Map<String, Object>> index(Map<String, Object> root, String key, String idField) {
        Map<String, Map<String, Object>> out = new HashMap<>();
        for (Object raw : DatasetBuilder.list(root, key)) {
            Map<String, Object> row = DatasetBuilder.map(raw); out.put(DatasetBuilder.string(row, idField), row);
        }
        return out;
    }
    private static void uniqueBy(Map<String, Object> root, String key, String field) {
        Set<String> seen = new HashSet<>();
        for (Object raw : DatasetBuilder.list(root, key)) require(seen.add(DatasetBuilder.string(DatasetBuilder.map(raw), field)), key + " 欄位重複：" + field);
    }
    @SuppressWarnings("unchecked") private static List<Object> list(Object value) { return (List<Object>) value; }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static final class DatasetValidator {
        private static int countEquipmentFaults(Map<String, Object> seed) {
            Set<String> distinct = new HashSet<>();
            for (Object raw : DatasetBuilder.list(seed, "faultCodes")) {
                Map<String, Object> row = DatasetBuilder.map(raw);
                distinct.add(DatasetBuilder.string(row, "modelId") + ":" + DatasetBuilder.string(row, "code"));
            }
            return distinct.size();
        }
    }
}
