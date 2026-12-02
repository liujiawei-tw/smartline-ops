package com.smartlineops.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import tools.jackson.databind.ObjectMapper;
import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionTemplate;

class KnowledgeServiceTest {

    @Test
    void hasReadyDocumentsWithoutEquipmentUsesUntypedQuery() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        KnowledgeService service = service(jdbc);
        when(jdbc.queryForObject(contains("FROM knowledge_documents WHERE status='READY'"), eq(Long.class))).thenReturn(1L);

        assertThat(service.hasReadyDocuments(null)).isTrue();
        verify(jdbc).queryForObject(contains("FROM knowledge_documents WHERE status='READY'"), eq(Long.class));
    }

    @Test
    void searchWithoutModelHasExplicitNullableUuidCast() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        GeminiEmbeddingService embedding = mock(GeminiEmbeddingService.class);
        when(embedding.available()).thenReturn(true);
        when(embedding.embedQuery("pump vibration" )).thenReturn(new float[768]);
        KnowledgeService service = service(jdbc, embedding);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(List.of());

        assertThat(service.search("pump vibration", null, 5)).isEmpty();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        assertThat(sql.getValue()).contains("?::uuid IS NULL");
    }

    private KnowledgeService service(JdbcTemplate jdbc) {
        return service(jdbc, mock(GeminiEmbeddingService.class));
    }

    private KnowledgeService service(JdbcTemplate jdbc, GeminiEmbeddingService embedding) {
        return new KnowledgeService(jdbc, new ObjectMapper(), mock(DocumentExtractor.class), embedding,
                mock(TransactionTemplate.class), mock(ApplicationEventPublisher.class), new SmartLineOpsProperties());
    }
}
