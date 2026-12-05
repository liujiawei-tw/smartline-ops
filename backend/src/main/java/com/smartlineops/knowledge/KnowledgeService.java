package com.smartlineops.knowledge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.text.BreakIterator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import com.smartlineops.config.SmartLineOpsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeService {

    private static final Pattern TOKEN = Pattern.compile("\\p{IsHan}|[\\p{L}\\p{N}_]+|[^\\s]");
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final DocumentExtractor documentExtractor;
    private final GeminiEmbeddingService embeddingService;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final SmartLineOpsProperties properties;
    private final java.util.Set<UUID> scheduledIndexes = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public ApiDtos.PageResponse<ApiDtos.KnowledgeDocumentSummary> list(int page, int size) {
        return list(page, size, "", "");
    }

    // 搜尋與計數使用相同條件；不在前端截斷文件庫後才篩選。
    public ApiDtos.PageResponse<ApiDtos.KnowledgeDocumentSummary> list(int page, int size, String q, String documentType) {
        validatePage(page, size);
        String term = q == null ? "" : q.trim();
        String kind = documentType == null ? "" : documentType.trim();
        if (term.length() > 120 || kind.length() > 32) throw ApiException.invalid("文件搜尋條件過長。");
        String where = """
                 FROM knowledge_documents d LEFT JOIN equipment_models m ON m.id=d.model_id
                WHERE (? = '' OR strpos(lower(d.title), lower(?)) > 0
                       OR strpos(lower(d.filename), lower(?)) > 0
                       OR strpos(lower(coalesce(m.code,'')), lower(?)) > 0)
                  AND (? = '' OR d.document_type = ?)
                """;
        Long total = jdbcTemplate.queryForObject("SELECT count(*) " + where, Long.class, term, term, term, term, kind, kind);
        List<ApiDtos.KnowledgeDocumentSummary> items = jdbcTemplate.query("""
                SELECT d.id,d.logical_document_id,d.title,d.filename,d.document_type,m.code AS model_code,d.version,d.status,
                       d.created_at,d.error_summary,d.current_version,(SELECT count(*) FROM document_chunks c WHERE c.document_id=d.id) AS chunk_count
                """ + where + " ORDER BY d.created_at DESC,d.id LIMIT ? OFFSET ?",
                summaryMapper(), term, term, term, term, kind, kind, size, page * size);
        return page(items, page, size, total == null ? 0 : total);
    }

    public ApiDtos.KnowledgeDocumentSummary get(UUID id) {
        List<ApiDtos.KnowledgeDocumentSummary> values = jdbcTemplate.query("""
                SELECT d.id,d.logical_document_id,d.title,d.filename,d.document_type,m.code AS model_code,d.version,d.status,
                       d.created_at,d.error_summary,d.current_version,(SELECT count(*) FROM document_chunks c WHERE c.document_id=d.id) AS chunk_count
                  FROM knowledge_documents d LEFT JOIN equipment_models m ON m.id=d.model_id WHERE d.id=?
                """, summaryMapper(), id);
        if (values.isEmpty()) throw ApiException.notFound("找不到指定知識文件。");
        return values.getFirst();
    }

    public ApiDtos.KnowledgeUploadResponse upload(MultipartFile file, String title, String documentType,
                                                   String modelCode, UUID logicalDocumentId,
                                                   Authentication authentication) {
        if (!embeddingService.available()) throw ApiException.unavailable("尚未設定 Gemini API Key，目前無法新增或索引知識文件。");
        if (file == null || file.isEmpty()) throw ApiException.invalid("請選擇知識文件。");
        int maxFileSizeMb = properties.getIngestion().getMaxFileSizeMb();
        if (file.getSize() > maxFileSizeMb * 1024L * 1024L) {
            throw new ApiException("FILE_TOO_LARGE", "文件大小不可超過 " + maxFileSizeMb + " MiB。", org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE);
        }
        if (title == null || title.isBlank() || title.length() > 240) throw ApiException.invalid("title 必填且不可超過 240 字元。");
        if (documentType == null || documentType.isBlank() || documentType.length() > 32) throw ApiException.invalid("documentType 格式不正確。");
        String filename = Path.of(file.getOriginalFilename() == null ? "" : file.getOriginalFilename()).getFileName().toString();
        String extension = extension(filename);
        if (!List.of("pdf", "docx", "xlsx", "txt").contains(extension)) throw ApiException.invalid("僅支援 PDF、DOCX、XLSX 與 TXT 文件。");
        UUID documentId = UUID.randomUUID();
        UUID logicalId = logicalDocumentId == null ? UUID.randomUUID() : logicalDocumentId;
        UUID modelId = modelCode == null || modelCode.isBlank() ? null : findModelId(modelCode);
        String contentType = file.getContentType() == null ? "application/octet-stream" : file.getContentType();
        Path storageRoot = storageRoot();
        Path stored = storageRoot.resolve("uploads").resolve(documentId.toString()).resolve(filename).normalize();
        if (!stored.startsWith(storageRoot)) throw ApiException.invalid("文件名稱無效。");
        boolean registered = false;
        try {
            Files.createDirectories(stored.getParent());
            try (var input = file.getInputStream()) { Files.copy(input, stored); }
            String hash = sha256(stored);
            UUID actor = userId(authentication.getName());
            Integer version = transactionTemplate.execute(status -> {
                lockLogicalDocument(logicalId);
                if (logicalDocumentId != null && !Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM knowledge_documents WHERE logical_document_id=?)", Boolean.class, logicalId)))
                    throw ApiException.notFound("找不到要更新的文件系列。");
                Integer next = jdbcTemplate.queryForObject("SELECT COALESCE(max(version),0)+1 FROM knowledge_documents WHERE logical_document_id=?",
                        Integer.class, logicalId);
                jdbcTemplate.update("""
                        INSERT INTO knowledge_documents(id,logical_document_id,title,filename,content_type,storage_path,sha256,
                            version,document_type,model_id,status,current_version,synthetic,uploaded_by,created_at)
                        VALUES (?,?,?,?,?,?,?,?,?,?,'PENDING',false,false,?,now())
                        """, documentId, logicalId, title.trim(), filename, contentType, stored.toString(), hash,
                        next, documentType, modelId, actor);
                return next;
            });
            registered = true;
            // DB 已持久化後，排程失敗不可刪掉已登記的文件。
            enqueueAfterCommit(documentId);
            return new ApiDtos.KnowledgeUploadResponse(documentId, get(documentId).status());
        } catch (ApiException exception) {
            if (!registered) deleteNewUpload(stored);
            throw exception;
        } catch (Exception exception) {
            if (!registered) deleteNewUpload(stored);
            throw new ApiException("INGESTION_FAILED", "無法安全儲存知識文件。", org.springframework.http.HttpStatus.BAD_REQUEST);
        }
    }

    public void reindex(UUID id) {
        if (!embeddingService.available()) throw ApiException.unavailable("尚未設定 Gemini API Key，知識索引目前無法使用。");
        if ("INACTIVE".equals(get(id).status())) throw ApiException.conflict("已停用的文件不可建立索引。");
        enqueueAfterCommit(id);
    }

    public Path download(UUID id) {
        String storedPath = jdbcTemplate.query("SELECT storage_path FROM knowledge_documents WHERE id=?",
                rs -> rs.next() ? rs.getString(1) : null, id);
        if (storedPath == null) throw ApiException.notFound("找不到指定知識文件。");
        Path root = storageRoot();
        Path path = Path.of(storedPath).toAbsolutePath().normalize();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) throw ApiException.notFound("找不到指定知識文件。");
        return path;
    }

    public void disable(UUID id) {
        int updated = jdbcTemplate.update("UPDATE knowledge_documents SET status='INACTIVE',current_version=false WHERE id=? AND status<>'INACTIVE'", id);
        if (updated == 0 && jdbcTemplate.queryForObject("SELECT count(*) FROM knowledge_documents WHERE id=?", Integer.class, id) == 0) {
            throw ApiException.notFound("找不到指定知識文件。");
        }
    }

    public void index(UUID id) {
        DocumentToIndex document = loadForIndex(id);
        if (document == null) throw ApiException.notFound("找不到指定知識文件。");
        if ("INACTIVE".equals(document.status())) return;
        try {
            if (!embeddingService.available()) throw ApiException.unavailable("尚未設定 Gemini API Key，知識索引目前無法使用。");
            // 重建 READY 文件時，既有向量保留可讀直到新索引交易成功。
            if (!"READY".equals(document.status())) updateStatus(id, "PARSING", null);
            List<DocumentExtractor.TextBlock> blocks = documentExtractor.extract(Path.of(document.storagePath()), document.filename());
            int extractedCharacters = blocks.stream().mapToInt(block -> block.text().length()).sum();
            int maxExtractedCharacters = properties.getIngestion().getMaxExtractedCharacters();
            if (extractedCharacters > maxExtractedCharacters) {
                throw new IllegalArgumentException("文件抽取文字超過 " + maxExtractedCharacters + " 字元。");
            }
            List<ChunkDraft> chunks = chunk(blocks);
            if (chunks.isEmpty()) throw new IllegalArgumentException("文件沒有可建立索引的內容。");
            if (!"READY".equals(document.status())) updateStatus(id, "EMBEDDING", null);
            List<float[]> vectors = embeddingService.embedDocuments(chunks.stream().map(ChunkDraft::content).toList());
            if (vectors.size() != chunks.size()) throw new IllegalStateException("embedding 數量與文件分塊不一致。");
            // 新版分塊與 current_version 切換放在同一交易；失敗時舊版仍是唯一可檢索版本。
            transactionTemplate.executeWithoutResult(status -> {
                // 與版本新增共用 logical document 鎖；停用及新版完成不能被較慢的舊索引覆蓋。
                lockLogicalDocument(document.logicalDocumentId());
                String currentStatus = jdbcTemplate.query("SELECT status FROM knowledge_documents WHERE id=? FOR UPDATE",
                        rs -> rs.next() ? rs.getString(1) : null, id);
                if (currentStatus == null || "INACTIVE".equals(currentStatus)) return;
                jdbcTemplate.update("DELETE FROM document_chunks WHERE document_id=?", id);
                for (int index = 0; index < chunks.size(); index++) {
                    ChunkDraft chunk = chunks.get(index);
                    UUID chunkId = UUID.randomUUID();
                    jdbcTemplate.update("""
                            INSERT INTO document_chunks(id,document_id,chunk_no,content,location,metadata,embedding,embedding_model,dimensions)
                            VALUES (?,?,?, ?,?::jsonb,?::jsonb,?::vector,?,?)
                            """, chunkId, id, index, chunk.content(), json(chunk.location()),
                            json(Map.of("documentType", document.documentType(), "modelCode", document.modelCode() == null ? "" : document.modelCode(),
                                    "synthetic", document.synthetic())), vectorLiteral(vectors.get(index)),
                            properties.getEmbedding().getModel(), properties.getEmbedding().getDimensions());
                }
                boolean newerReady = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                        SELECT EXISTS (SELECT 1 FROM knowledge_documents
                         WHERE logical_document_id=? AND current_version=true AND status='READY'
                           AND version>(SELECT version FROM knowledge_documents WHERE id=?))
                        """, Boolean.class, document.logicalDocumentId(), id));
                // 重建歷史 READY 版本只更新自身索引，不重新啟用；目前版本停用時也不暗中回退。
                boolean historicalReady = "READY".equals(currentStatus) && !Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                        "SELECT current_version FROM knowledge_documents WHERE id=?",Boolean.class,id));
                boolean promote = !newerReady && !historicalReady;
                if (promote) {
                    jdbcTemplate.update("UPDATE knowledge_documents SET current_version=false WHERE logical_document_id=? AND id<>? AND current_version=true",
                            document.logicalDocumentId(), id);
                }
                jdbcTemplate.update("UPDATE knowledge_documents SET status='READY',current_version=?,error_summary=NULL WHERE id=?", promote, id);
            });
        } catch (Exception exception) {
            markFailed(id, safeError(exception), document.status());
            if (exception instanceof ApiException apiException) throw apiException;
            throw new IllegalStateException("知識文件索引失敗。", exception);
        }
    }

    public List<ApiDtos.KnowledgeRetrievedChunk> search(String query, String modelCode, int limit) {
        if (!embeddingService.available()) throw ApiException.unavailable("尚未設定 Gemini API Key，知識檢索目前無法使用。");
        String modelId = modelCode == null || modelCode.isBlank() ? null : jdbcTemplate.query("SELECT id FROM equipment_models WHERE code=?",
                rs -> rs.next() ? rs.getString(1) : null, modelCode);
        if (modelCode != null && !modelCode.isBlank() && modelId == null)
            throw ApiException.invalid("找不到指定設備型號，不能改用其他型號的文件回答。");
        String vectorValue = vectorLiteral(embeddingService.embedQuery(query));
        int topK = Math.max(1, Math.min(limit, properties.getRag().getTopK()));
        return jdbcTemplate.query("""
                SELECT c.id AS chunk_id,d.id AS document_id,d.logical_document_id,d.title,d.document_type,m.code AS model_code,
                       d.version,c.content,c.location,(1 - (c.embedding <=> ?::vector)) AS similarity
                  FROM document_chunks c JOIN knowledge_documents d ON d.id=c.document_id
                  LEFT JOIN equipment_models m ON m.id=d.model_id
                 WHERE d.status='READY' AND d.current_version=true AND c.embedding IS NOT NULL
                   AND c.embedding_model=? AND c.dimensions=?
                   AND (?::uuid IS NULL OR d.model_id IS NULL OR d.model_id=?::uuid)
                 ORDER BY c.embedding <=> ?::vector,c.id LIMIT ?
                """, (rs, row) -> new ApiDtos.KnowledgeRetrievedChunk(rs.getObject("chunk_id", UUID.class),
                rs.getObject("document_id", UUID.class), rs.getObject("logical_document_id", UUID.class),
                rs.getString("title"), rs.getString("document_type"), rs.getString("model_code"), rs.getInt("version"),
                rs.getString("content"), readLocation(rs.getString("location")), rs.getDouble("similarity")),
                vectorValue, properties.getEmbedding().getModel(), properties.getEmbedding().getDimensions(),
                modelId, modelId, vectorValue, topK).stream()
                .filter(chunk -> chunk.similarity() >= properties.getRag().getSimilarityThreshold()).toList();
    }

    public boolean hasReadyDocuments(String modelCode) {
        if (modelCode == null || modelCode.isBlank()) {
            Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM knowledge_documents WHERE status='READY' AND current_version=true",
                    Long.class);
            return count != null && count > 0;
        }
        Long count = jdbcTemplate.queryForObject("""
                SELECT count(*) FROM knowledge_documents d
                 WHERE d.status='READY' AND d.current_version=true
                   AND (d.model_id IS NULL OR d.model_id=(SELECT id FROM equipment_models WHERE code=?))
                """, Long.class, modelCode);
        return count != null && count > 0;
    }

    private List<ChunkDraft> chunk(List<DocumentExtractor.TextBlock> blocks) {
        int maximum = Math.max(100, properties.getRag().getChunkSize());
        int overlap = Math.max(0, Math.min(maximum - 1, properties.getRag().getChunkOverlap()));
        List<ChunkDraft> output = new ArrayList<>();
        for (DocumentExtractor.TextBlock block : blocks) {
            Matcher matcher = TOKEN.matcher(block.text());
            List<Integer> starts = new ArrayList<>();
            List<Integer> ends = new ArrayList<>();
            while (matcher.find()) { starts.add(matcher.start()); ends.add(matcher.end()); }
            for (int first = 0; first < starts.size();) {
                int last = Math.min(starts.size(), first + maximum);
                String text = block.text().substring(starts.get(first), ends.get(last - 1)).strip();
                if (!text.isBlank()) {
                    Map<String, Object> locator = new LinkedHashMap<>(block.locator());
                    locator.put("startToken", first + 1);
                    locator.put("endToken", last);
                    output.add(new ChunkDraft(text, locator));
                }
                if (last == starts.size()) break;
                first = last - overlap;
            }
        }
        return output;
    }

    private DocumentToIndex loadForIndex(UUID id) {
        List<DocumentToIndex> rows = jdbcTemplate.query("""
                SELECT d.id,d.logical_document_id,d.filename,d.document_type,d.storage_path,d.synthetic,m.code AS model_code,d.status
                  FROM knowledge_documents d LEFT JOIN equipment_models m ON m.id=d.model_id WHERE d.id=?
                """, (rs, row) -> new DocumentToIndex(rs.getObject("id", UUID.class),
                rs.getObject("logical_document_id", UUID.class), rs.getString("filename"), rs.getString("document_type"),
                rs.getString("storage_path"), rs.getBoolean("synthetic"), rs.getString("model_code"), rs.getString("status")), id);
        if (rows.isEmpty()) return null;
        if ("INACTIVE".equals(rows.getFirst().status())) throw ApiException.conflict("已停用的文件不可建立索引。");
        return rows.getFirst();
    }

    public void enqueueAfterCommit(UUID id) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatchIndex(id);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { dispatchIndex(id); }
        });
    }

    private void dispatchIndex(UUID id) {
        if (!scheduledIndexes.add(id)) return;
        try {
            eventPublisher.publishEvent(new KnowledgeIndexRequested(id));
        } catch (RuntimeException failure) {
            scheduledIndexes.remove(id);
            log.warn("知識文件未能排入索引 documentId={} errorType={}", id, failure.getClass().getSimpleName());
            // 保留原文件、原已就緒的索引，讓管理者可以重新排程。
            try {
                jdbcTemplate.update("""
                        UPDATE knowledge_documents SET status=CASE WHEN status='READY' THEN 'READY' ELSE 'FAILED' END,
                            error_summary='索引工作暫時無法排程，請稍後重新索引。' WHERE id=? AND status<>'INACTIVE'
                        """, id);
            } catch (RuntimeException persistenceFailure) {
                log.warn("無法更新索引排程錯誤 documentId={}", id);
            }
        }
    }

    // 重啟前已接受、尚未完成的工作仍保留於資料庫。重啟後恢復排程，去重避免同一文件並行重建。
    public void resumeInterruptedIndexes() {
        if (!embeddingService.available()) return;
        List<UUID> ids = jdbcTemplate.query("""
                SELECT id FROM knowledge_documents WHERE status IN ('PENDING','PARSING','EMBEDDING')
                ORDER BY created_at,id
                """, (rs, row) -> rs.getObject(1, UUID.class));
        ids.forEach(this::dispatchIndex);
    }

    public void indexJobFinished(UUID id) { scheduledIndexes.remove(id); }

    private void markFailed(UUID id, String message, String priorStatus) {
        // 避免較晚完成的失敗覆蓋已成功的 READY 版本。
        jdbcTemplate.update("""
                UPDATE knowledge_documents SET status=CASE WHEN status='READY' THEN 'READY' ELSE 'FAILED' END,
                       error_summary=? WHERE id=? AND status<>'INACTIVE'
                """,message,id);
    }

    private void updateStatus(UUID id, String status, String error) {
        jdbcTemplate.update("UPDATE knowledge_documents SET status=?,error_summary=? WHERE id=? AND status<>'INACTIVE'", status, error, id);
    }

    private String safeError(Exception exception) {
        if (exception instanceof ApiException) return exception.getMessage();
        String message = exception.getMessage();
        if (message == null || message.isBlank()) return "文件解析或索引失敗，請檢查格式後重試。";
        return message.length() > 900 ? message.substring(0, 900) : message;
    }

    private void lockLogicalDocument(UUID id) {
        jdbcTemplate.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) connection -> {
            try (var statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
                statement.setString(1, id.toString());
                statement.execute();
            }
            return null;
        });
    }

    private UUID findModelId(String code) {
        UUID id = jdbcTemplate.query("SELECT id FROM equipment_models WHERE code=?", rs -> rs.next() ? rs.getObject(1, UUID.class) : null, code);
        if (id == null) throw ApiException.invalid("modelCode 不存在。");
        return id;
    }

    private UUID userId(String username) {
        UUID id = jdbcTemplate.query("SELECT id FROM app_users WHERE username=? AND enabled=true",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, username);
        if (id == null) throw ApiException.notFound("找不到登入使用者。");
        return id;
    }

    private Path storageRoot() { return Path.of(properties.getIngestion().getStoragePath()).toAbsolutePath().normalize(); }
    private String extension(String name) { int dot = name.lastIndexOf('.'); return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT); }
    private String sha256(Path path) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))); }
    private String json(Object value) { try { return objectMapper.writeValueAsString(value); } catch (Exception exception) { throw new IllegalStateException("無法序列化文件索引資料。", exception); } }
    private String vectorLiteral(float[] vector) {
        if (vector.length != 768) throw new IllegalArgumentException("向量維度必須為 768。");
        StringBuilder value = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) { if (i > 0) value.append(','); value.append(Float.toString(vector[i])); }
        return value.append(']').toString();
    }

    private Map<String, Object> readLocation(String location) {
        try { return objectMapper.readValue(location, new TypeReference<>() { }); }
        catch (Exception exception) { return Map.of(); }
    }

    private RowMapper<ApiDtos.KnowledgeDocumentSummary> summaryMapper() {
        return (rs, row) -> new ApiDtos.KnowledgeDocumentSummary(rs.getObject("id", UUID.class),
                rs.getObject("logical_document_id", UUID.class), rs.getString("title"), rs.getString("filename"),
                rs.getString("document_type"), rs.getString("model_code"), rs.getInt("version"), rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(), rs.getLong("chunk_count"), rs.getString("error_summary"), rs.getBoolean("current_version"));
    }

    private void validatePage(int page, int size) { if (page < 0 || size < 1 || size > 100) throw ApiException.invalid("分頁參數超出允許範圍。"); }
    private <T> ApiDtos.PageResponse<T> page(List<T> items, int page, int size, long total) {
        return new ApiDtos.PageResponse<>(items, page, size, total, total == 0 ? 0 : (int) Math.ceil((double) total / size));
    }

    private void deleteNewUpload(Path path) {
        try { Files.deleteIfExists(path); } catch (IOException ignored) { }
    }

    private record ChunkDraft(String content, Map<String, Object> location) { }
    private record DocumentToIndex(UUID id, UUID logicalDocumentId, String filename, String documentType,
                                   String storagePath, boolean synthetic, String modelCode, String status) { }
}
