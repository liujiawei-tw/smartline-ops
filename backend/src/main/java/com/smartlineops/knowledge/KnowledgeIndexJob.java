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

    @Async("ingestionExecutor")
    @EventListener
    public void enqueue(KnowledgeIndexRequested request) {
        try {
            knowledgeService.index(request.documentId());
        } catch (Exception exception) {
            log.warn("知識文件索引工作失敗 documentId={} errorType={}", request.documentId(), exception.getClass().getSimpleName());
        }
    }
}
