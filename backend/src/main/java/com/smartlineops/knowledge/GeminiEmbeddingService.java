package com.smartlineops.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.genai.Client;
import com.google.genai.types.EmbedContentConfig;
import com.smartlineops.api.ApiException;
import com.smartlineops.config.SmartLineOpsProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class GeminiEmbeddingService {

    private static final int DIMENSIONS = 768;
    private static final int BATCH_SIZE = 64;

    private final SmartLineOpsProperties properties;

    @Value("${spring.ai.google.genai.api-key:}")
    private String apiKey;

    public GeminiEmbeddingService(SmartLineOpsProperties properties) {
        this.properties = properties;
        // pgvector schema 固定為 768 維；不相容設定需在啟動時明確失敗。
        if (properties.getEmbedding().getDimensions() != DIMENSIONS) {
            throw new IllegalStateException("embedding 維度必須與資料庫 vector(768) 相同。");
        }
    }

    public boolean available() { return apiKey != null && !apiKey.isBlank(); }

    public List<float[]> embedDocuments(List<String> texts) {
        return embed(texts, "RETRIEVAL_DOCUMENT");
    }

    public float[] embedQuery(String text) {
        List<float[]> vectors = embed(List.of(text), "RETRIEVAL_QUERY");
        return vectors.getFirst();
    }

    private List<float[]> embed(List<String> texts, String taskType) {
        if (!available()) throw ApiException.unavailable("尚未設定 Gemini API Key，知識索引目前無法使用。");
        if (texts == null || texts.isEmpty()) return List.of();
        try (Client client = Client.builder().apiKey(apiKey).build()) {
            List<float[]> vectors = new ArrayList<>(texts.size());
            EmbedContentConfig config = EmbedContentConfig.builder()
                    .taskType(taskType).outputDimensionality(DIMENSIONS).build();
            for (int start = 0; start < texts.size(); start += BATCH_SIZE) {
                List<String> batch = texts.subList(start, Math.min(texts.size(), start + BATCH_SIZE));
                var response = client.models.embedContent(properties.getEmbedding().getModel(), batch, config);
                var embeddings = response.embeddings().orElseThrow(() -> new IllegalStateException("Gemini 未回傳 embedding。"));
                if (embeddings.size() != batch.size()) throw new IllegalStateException("Gemini embedding 回應數量不符。");
                for (var embedding : embeddings) {
                    List<Float> values = embedding.values().orElseThrow(() -> new IllegalStateException("Gemini embedding 缺少向量值。"));
                    if (values.size() != DIMENSIONS) throw new IllegalStateException("Gemini embedding 維度不等於 768。");
                    vectors.add(normalize(values));
                }
            }
            return vectors;
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw ApiException.unavailable("Gemini embedding 服務暫時無法使用，請稍後重試。");
        }
    }

    private float[] normalize(List<Float> values) {
        double norm = 0;
        for (float value : values) norm += (double) value * value;
        norm = Math.sqrt(norm);
        if (norm == 0 || !Double.isFinite(norm)) throw new IllegalStateException("Gemini 回傳無效向量。");
        float[] normalized = new float[DIMENSIONS];
        for (int i = 0; i < DIMENSIONS; i++) normalized[i] = (float) (values.get(i) / norm);
        return normalized;
    }
}
