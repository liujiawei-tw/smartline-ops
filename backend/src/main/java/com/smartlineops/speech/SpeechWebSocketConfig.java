package com.smartlineops.speech;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class SpeechWebSocketConfig implements WebSocketConfigurer {
    private final GeminiLiveSpeechHandler handler;

    public SpeechWebSocketConfig(GeminiLiveSpeechHandler handler) { this.handler = handler; }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/api/speech/live");
    }
}
