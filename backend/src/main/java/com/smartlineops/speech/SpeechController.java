package com.smartlineops.speech;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/speech")
@RequiredArgsConstructor
public class SpeechController {

    private final GeminiSpeechService speechService;

    @PostMapping("/transcribe")
    public GeminiSpeechService.Transcription transcribe(@RequestParam("audio") MultipartFile audio,
            @RequestParam(required = false) String locale, Authentication authentication) {
        return speechService.transcribe(authentication.getName(), audio, locale);
    }
}
