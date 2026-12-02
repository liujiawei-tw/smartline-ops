package com.smartlineops.seed;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import com.smartlineops.knowledge.KnowledgeIndexRequested;

/** 僅匯入合成資料 bundle；gold 與 scenario truth 不在執行期讀取路徑中。 */
@Slf4j
@Component
@Order(10)
@RequiredArgsConstructor
public class SeedDataLoader implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final SmartLineOpsProperties properties;

    @Value("${SYNTHETIC_DATA_PATH:./synthetic-data}")
    private String configuredSeedPath;

    @Value("${SYNTHETIC_DOCUMENTS_PATH:}")
    private String configuredDocumentsPath;

    @Override
    public void run(ApplicationArguments args) {
        Path seedRoot = Path.of(configuredSeedPath).toAbsolutePath().normalize();
        Path bundle = seedRoot.resolve("seed.json");
        if (!Files.isRegularFile(bundle)) bundle = seedRoot.resolve("database/seed.json");
        if (!Files.isRegularFile(bundle)) {
            log.info("未找到合成資料 bundle，略過初始資料匯入。");
            return;
        }
        Integer existing = jdbcTemplate.queryForObject("SELECT count(*) FROM production_lines", Integer.class);
        if (existing != null && existing > 0) {
            log.info("資料庫已有產線資料，保留現有資料並略過初始資料匯入。");
            return;
        }
        Integer adminCount = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE role='ADMIN' AND enabled=true", Integer.class);
        if (adminCount == null || adminCount == 0) {
            log.warn("尚未建立管理員，略過合成資料匯入；請先執行首次管理員建立命令，再重啟 backend。");
            return;
        }
        try {
            JsonNode root = objectMapper.readTree(bundle.toFile());
            validateBundle(root);
            Path documentRoot = configuredDocumentsPath == null || configuredDocumentsPath.isBlank()
                    ? seedRoot.resolve("documents") : Path.of(configuredDocumentsPath).toAbsolutePath().normalize();
            List<DocumentSource> sources = prepareDocumentCopies(root.path("documents"), seedRoot, documentRoot);
            transactionTemplate.executeWithoutResult(status -> importBundle(root, sources));
            for (DocumentSource source : sources) {
                eventPublisher.publishEvent(new KnowledgeIndexRequested(UUID.fromString(source.row().path("id").asText())));
            }
            log.info("合成 seed 匯入完成：產線 {} 台、設備 {} 台、故障碼 {} 組、文件 {} 份。",
                    count(root, "lines"), count(root, "equipment"), count(root, "faultCodes"), count(root, "documents"));
        } catch (Exception exception) {
            throw new IllegalStateException("合成資料 bundle 匯入失敗；資料庫交易已回復。", exception);
        }
    }

    private void validateBundle(JsonNode root) {
        if (root == null || !root.isObject() || root.path("schemaVersion").asInt(-1) != 1) {
            throw new IllegalStateException("seed.json schemaVersion 不支援。");
        }
        if (count(root, "lines") != 2 || count(root, "equipment") != 6 || count(root, "faultCodes") != 30) {
            throw new IllegalStateException("seed.json 的產線、設備或故障碼數量與固定資料規格不符。");
        }
        for (String field : List.of("lines", "models", "equipment", "faultCodes", "equipmentStatuses", "telemetry",
                "incidents", "faultEvents", "incidentFaultEvents", "maintenanceRecords", "recordFaultEvents",
                "feedback", "documents", "documentChunks")) {
            if (!root.path(field).isArray()) throw new IllegalStateException("seed.json 欄位格式錯誤：" + field);
        }
    }

    private List<DocumentSource> prepareDocumentCopies(JsonNode documents, Path seedRoot, Path documentRoot) throws Exception {
        Path storageRoot = Path.of(properties.getIngestion().getStoragePath()).toAbsolutePath().normalize();
        Files.createDirectories(storageRoot);
        List<DocumentSource> result = new ArrayList<>();
        for (JsonNode document : documents) {
            String relative = required(document, "storagePath");
            Path source = resolveSeedFile(seedRoot, documentRoot, relative);
            if (!Files.isRegularFile(source)) throw new IOException("找不到原始知識文件：" + relative);
            String expectedHash = required(document, "sha256").toLowerCase();
            String actualHash = sha256(source);
            if (!MessageDigest.isEqual(expectedHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    actualHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new IOException("原始知識文件 SHA-256 不符：" + relative);
            }
            String filename = Path.of(required(document, "filename")).getFileName().toString();
            Path target = storageRoot.resolve("seed").resolve(required(document, "id"))
                    .resolve(required(document, "version") + "-" + filename).normalize();
            if (!target.startsWith(storageRoot) || target.equals(storageRoot)) throw new IOException("知識文件目標路徑無效。");
            Files.createDirectories(target.getParent());
            if (Files.exists(target)) {
                if (!sha256(target).equalsIgnoreCase(expectedHash)) throw new IOException("現有知識文件雜湊不同，拒絕覆寫：" + filename);
            } else {
                try {
                    Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
                } catch (java.nio.file.FileAlreadyExistsException race) {
                    if (!sha256(target).equalsIgnoreCase(expectedHash)) throw race;
                }
            }
            result.add(new DocumentSource(document, target.toString()));
        }
        return result;
    }

    private Path resolveSeedFile(Path seedRoot, Path documentRoot, String storedPath) throws IOException {
        String relative = storedPath.replace('\\', '/');
        if (relative.startsWith("synthetic-data/documents/")) relative = relative.substring("synthetic-data/documents/".length());
        else if (relative.startsWith("documents/")) relative = relative.substring("documents/".length());
        else if (relative.startsWith("synthetic-data/")) relative = relative.substring("synthetic-data/".length());
        Path root = storedPath.contains("/documents/") || storedPath.startsWith("documents/")
                ? documentRoot : seedRoot;
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root) || resolved.equals(root)) throw new IOException("seed 文件路徑無效。");
        return resolved;
    }

    private void importBundle(JsonNode root, List<DocumentSource> documentSources) {
        insertLines(root.path("lines"));
        insertModels(root.path("models"));
        insertEquipment(root.path("equipment"));
        insertFaultCodes(root.path("faultCodes"));
        insertEquipmentStatuses(root.path("equipmentStatuses"));
        insertTelemetry(root.path("telemetry"));
        insertIncidents(root.path("incidents"));
        insertFaultEvents(root.path("faultEvents"));
        insertIncidentFaultEvents(root.path("incidentFaultEvents"));
        insertMaintenanceRecords(root.path("maintenanceRecords"));
        insertRecordFaultEvents(root.path("recordFaultEvents"));
        insertFeedback(root.path("feedback"));
        insertDocuments(documentSources);
        // seed bundle 不預置向量或評估答案，原始文件必須走正式解析與 embedding 流程。
    }

    private void insertLines(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO production_lines(id,code,name,description,sort_order) VALUES (?,?,?,?,?)
                ON CONFLICT DO NOTHING
                """, uuid(row, "id"), required(row, "code"), required(row, "name"), nullableText(row, "description"),
                row.path("sortOrder").asInt());
    }

    private void insertModels(JsonNode rows) {
        for (JsonNode row : rows) {
            ObjectNode specs = row.path("specs").isObject() ? (ObjectNode) row.path("specs") : objectMapper.createObjectNode();
            if (row.hasNonNull("description")) specs.put("description", row.path("description").asText());
            jdbcTemplate.update("""
                    INSERT INTO equipment_models(id,code,type,synthetic,specs) VALUES (?,?,?,?,?::jsonb)
                    ON CONFLICT DO NOTHING
                    """, uuid(row, "id"), required(row, "code"), required(row, "type"), row.path("synthetic").asBoolean(true), json(specs));
        }
    }

    private void insertEquipment(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO equipment(id,code,line_id,model_id,name,position,upstream_equipment_id,synthetic)
                VALUES (?,?,?,?,?,?,NULL,?) ON CONFLICT DO NOTHING
                """, uuid(row, "id"), required(row, "code"), uuid(row, "lineId"), uuid(row, "modelId"),
                required(row, "name"), row.path("position").asInt(), row.path("synthetic").asBoolean(true));
        for (JsonNode row : rows) if (row.hasNonNull("upstreamEquipmentId")) {
            jdbcTemplate.update("UPDATE equipment SET upstream_equipment_id=? WHERE id=? AND upstream_equipment_id IS NULL",
                    uuid(row, "upstreamEquipmentId"), uuid(row, "id"));
        }
    }

    private void insertFaultCodes(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO fault_codes(id,model_id,code,title,severity,description,synthetic) VALUES (?,?,?,?,?,?,?)
                ON CONFLICT DO NOTHING
                """, uuid(row, "id"), uuid(row, "modelId"), required(row, "code"), required(row, "title"),
                required(row, "severity"), required(row, "description"), row.path("synthetic").asBoolean(true));
    }

    private void insertEquipmentStatuses(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO equipment_status(equipment_id,operating_state,alarm_level,metrics,observed_at,received_at,run_id,sequence)
                VALUES (?,?,?,?::jsonb,?,?,?,?) ON CONFLICT DO NOTHING
                """, uuid(row, "equipmentId"), required(row, "operatingState"), required(row, "alarmLevel"),
                json(row.path("metrics")), timestamp(row, "observedAt"), timestamp(row, "receivedAt"),
                nullableUuid(row, "runId"), row.path("sequence").asLong());
    }

    private void insertTelemetry(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO equipment_telemetry(id,equipment_id,sampled_at,metrics,run_id) VALUES (?,?,?,?::jsonb,?)
                ON CONFLICT DO NOTHING
                """, uuid(row, "id"), uuid(row, "equipmentId"), timestamp(row, "sampledAt"), json(row.path("metrics")), uuid(row, "runId"));
    }

    private void insertIncidents(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO maintenance_incidents(id,equipment_id,incident_no,status,opened_at,resolved_at,closed_at,
                    confirmed_cause,cause_status,assigned_user_id,version)
                VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, uuid(row, "id"), uuid(row, "equipmentId"), required(row, "incidentNo"), required(row, "status"),
                timestamp(row, "openedAt"), nullableTimestamp(row, "resolvedAt"), nullableTimestamp(row, "closedAt"),
                nullableText(row, "confirmedCause"), required(row, "causeStatus"), userId(row, "assignedUsername"), row.path("version").asInt());
    }

    private void insertFaultEvents(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO fault_events(id,equipment_id,fault_code_id,occurrence_id,incident_id,raised_at,cleared_at,
                    acknowledged_at,status,evidence,synthetic)
                VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,?) ON CONFLICT DO NOTHING
                """, uuid(row, "id"), uuid(row, "equipmentId"), uuid(row, "faultCodeId"), uuid(row, "occurrenceId"),
                nullableUuid(row, "incidentId"), timestamp(row, "raisedAt"), nullableTimestamp(row, "clearedAt"),
                nullableTimestamp(row, "acknowledgedAt"), required(row, "status"), json(row.path("evidence")),
                row.path("synthetic").asBoolean(true));
    }

    private void insertIncidentFaultEvents(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO incident_fault_events(incident_id,fault_event_id,linked_at) VALUES (?,?,?) ON CONFLICT DO NOTHING
                """, uuid(row, "incidentId"), uuid(row, "faultEventId"), timestamp(row, "linkedAt"));
    }

    private void insertMaintenanceRecords(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO maintenance_records(id,record_no,incident_id,equipment_id,cause_status,confirmed_cause,action_taken,
                    result,started_at,finished_at,downtime_minutes,created_by,confirmed_at,source,idempotency_key,synthetic)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL,?) ON CONFLICT DO NOTHING
                """, uuid(row, "id"), required(row, "recordNo"), uuid(row, "incidentId"), uuid(row, "equipmentId"),
                required(row, "causeStatus"), nullableText(row, "confirmedCause"), required(row, "actionTaken"),
                required(row, "result"), nullableTimestamp(row, "startedAt"), nullableTimestamp(row, "finishedAt"),
                nullableInt(row, "downtimeMinutes"), userId(row, "createdByUsername"), timestamp(row, "confirmedAt"),
                required(row, "source"), row.path("synthetic").asBoolean(true));
    }

    private void insertRecordFaultEvents(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO maintenance_record_fault_events(maintenance_record_id,fault_event_id) VALUES (?,?) ON CONFLICT DO NOTHING
                """, uuid(row, "maintenanceRecordId"), uuid(row, "faultEventId"));
    }

    private void insertFeedback(JsonNode rows) {
        for (JsonNode row : rows) jdbcTemplate.update("""
                INSERT INTO diagnosis_feedback(id,message_id,maintenance_record_id,incident_id,helpful,comment,submitted_by,confirmed_at,synthetic)
                VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING
                """, uuid(row, "id"), nullableUuid(row, "messageId"), nullableUuid(row, "maintenanceRecordId"),
                nullableUuid(row, "incidentId"), nullableBoolean(row, "helpful"), nullableText(row, "comment"),
                userId(row, "submittedByUsername"), timestamp(row, "confirmedAt"), row.path("synthetic").asBoolean(true));
    }

    private void insertDocuments(List<DocumentSource> rows) {
        for (DocumentSource source : rows) {
            JsonNode row = source.row();
            jdbcTemplate.update("""
                    INSERT INTO knowledge_documents(id,logical_document_id,title,filename,content_type,storage_path,sha256,
                        version,document_type,model_id,status,current_version,error_summary,synthetic,uploaded_by,created_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,'PENDING',false,NULL,?,?,?) ON CONFLICT DO NOTHING
                    """, uuid(row, "id"), uuid(row, "logicalDocumentId"), required(row, "title"), required(row, "filename"),
                    required(row, "contentType"), source.storagePath(), required(row, "sha256"), row.path("version").asInt(),
                    required(row, "documentType"), nullableUuid(row, "modelId"), row.path("synthetic").asBoolean(true),
                    userId(row, "uploadedByUsername"), timestamp(row, "createdAt"));
        }
    }

    private UUID userId(JsonNode row, String key) {
        String username = required(row, key);
        List<UUID> ids = jdbcTemplate.query("SELECT id FROM app_users WHERE username=? AND enabled=true",
                (rs, index) -> rs.getObject(1, UUID.class), username);
        // 合成資料的來源帳號只是匯入歸屬，沒有同名帳號時由目前管理員承接，不另建固定密碼帳號。
        if (ids.isEmpty()) ids = jdbcTemplate.query("SELECT id FROM app_users WHERE role='ADMIN' AND enabled=true ORDER BY created_at,id LIMIT 1",
                (rs, index) -> rs.getObject(1, UUID.class));
        if (ids.isEmpty()) throw new IllegalStateException("尚無啟用中的管理員可匯入合成資料。");
        return ids.getFirst();
    }

    private String required(JsonNode row, String key) {
        JsonNode value = row.path(key);
        if (value.isMissingNode() || value.isNull() || value.asText().isBlank()) throw new IllegalStateException("seed 欄位缺少：" + key);
        return value.asText();
    }

    private UUID uuid(JsonNode row, String key) { return UUID.fromString(required(row, key)); }
    private UUID nullableUuid(JsonNode row, String key) { return row.path(key).isNull() || row.path(key).isMissingNode() ? null : UUID.fromString(row.path(key).asText()); }
    private String nullableText(JsonNode row, String key) { return row.path(key).isNull() || row.path(key).isMissingNode() ? null : row.path(key).asText(); }
    private Integer nullableInt(JsonNode row, String key) { return row.path(key).isNumber() ? row.path(key).asInt() : null; }
    private Boolean nullableBoolean(JsonNode row, String key) { return row.path(key).isBoolean() ? row.path(key).asBoolean() : null; }
    private Timestamp timestamp(JsonNode row, String key) { return Timestamp.from(Instant.parse(required(row, key))); }
    private Timestamp nullableTimestamp(JsonNode row, String key) { return row.path(key).isMissingNode() || row.path(key).isNull() ? null : timestamp(row, key); }
    private String json(JsonNode value) { return value == null || value.isMissingNode() || value.isNull() ? "{}" : value.toString(); }
    private int count(JsonNode root, String key) { return root.path(key).isArray() ? root.path(key).size() : -1; }
    private String sha256(Path path) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))); }

    private record DocumentSource(JsonNode row, String storagePath) { }
}
