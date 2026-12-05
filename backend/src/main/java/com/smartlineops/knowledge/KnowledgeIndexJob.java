package com.smartlineops.knowledge;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeIndexJob {

    private final KnowledgeService knowledgeService;

    @EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void resumeInterrupted() {
        try { knowledgeService.resumeInterruptedIndexes(); }
        catch (RuntimeException exception) {
            log.warn("無法恢復未完成的知識索引 errorType={}", exception.getClass().getSimpleName());
        }
    }

    @Async("ingestionExecutor")
    @EventListener
    public void enqueue(KnowledgeIndexRequested request) {
        try {
            knowledgeService.index(request.documentId());
        } catch (Exception exception) {
            log.warn("知識文件索引工作失敗 documentId={} errorType={}", request.documentId(), exception.getClass().getSimpleName());
        } finally {
            knowledgeService.indexJobFinished(request.documentId());
        }
    }
}
