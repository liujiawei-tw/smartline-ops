package com.smartlineops.knowledge;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/knowledge/documents")
@RequiredArgsConstructor
public class KnowledgeController {

    private final KnowledgeService knowledgeService;

    @GetMapping
    public ApiDtos.PageResponse<ApiDtos.KnowledgeDocumentSummary> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String documentType) {
        return knowledgeService.list(page, size, q, documentType);
    }

    @GetMapping("/{id}")
    public ApiDtos.KnowledgeDocumentSummary get(@PathVariable UUID id) { return knowledgeService.get(id); }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiDtos.KnowledgeUploadResponse> upload(
            @RequestParam("file") MultipartFile file, @RequestParam("title") String title,
            @RequestParam("documentType") String documentType, @RequestParam(required = false) String modelCode,
            @RequestParam(required = false) UUID logicalDocumentId, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(knowledgeService.upload(file, title, documentType, modelCode, logicalDocumentId, authentication));
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<FileSystemResource> download(@PathVariable UUID id) {
        var path = knowledgeService.download(id);
        FileSystemResource resource = new FileSystemResource(path);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(path.getFileName().toString(), StandardCharsets.UTF_8).build().toString())
                .body(resource);
    }

    @PostMapping("/{id}/reindex")
    public ResponseEntity<ApiDtos.KnowledgeUploadResponse> reindex(@PathVariable UUID id) {
        knowledgeService.reindex(id);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new ApiDtos.KnowledgeUploadResponse(id, "PENDING"));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> disable(@PathVariable UUID id) {
        knowledgeService.disable(id);
        return ResponseEntity.noContent().build();
    }
}
