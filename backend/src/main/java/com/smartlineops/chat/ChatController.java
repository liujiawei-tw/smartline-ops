package com.smartlineops.chat;

import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.prepost.PreAuthorize;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;

    @PostMapping("/sessions")
    public ApiDtos.ChatSessionResponse createSession(@Valid @RequestBody ChatService.ChatSessionCreate request,
                                                     Authentication authentication) {
        return chatService.createSession(request, authentication);
    }

    @GetMapping("/sessions")
    public ApiDtos.PageResponse<ApiDtos.ChatSessionResponse> sessions(Authentication authentication,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return chatService.sessions(authentication, page, size);
    }

    @GetMapping("/sessions/{id}/messages")
    public ApiDtos.PageResponse<ApiDtos.ChatMessageListItem> messages(@PathVariable UUID id, Authentication authentication,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "asc") String order) {
        return chatService.messages(id, authentication, page, size, order);
    }

    @GetMapping("/sessions/{id}/draft")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ApiDtos.MaintenanceDraftResponse draft(@PathVariable UUID id, Authentication authentication) {
        return chatService.sessionDraft(id, authentication);
    }

    @PostMapping("/sessions/{id}/messages")
    public ApiDtos.ChatReply send(@PathVariable UUID id, @Valid @RequestBody ChatService.ChatMessageCreate request,
                                  Authentication authentication) {
        return chatService.send(id, request, authentication);
    }
}
