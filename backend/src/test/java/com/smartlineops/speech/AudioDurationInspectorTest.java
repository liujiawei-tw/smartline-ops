package com.smartlineops.speech;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import com.smartlineops.config.SmartLineOpsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

class AudioDurationInspectorTest {

    private final AudioDurationInspector inspector = new AudioDurationInspector();

    @Test
    void parsesWavDurationAndChecksMimeSignature() {
        byte[] wav = wav(8_000);

        assertThat(inspector.signatureMatches(wav, "audio/wav")).isTrue();
        assertThat(inspector.durationSeconds(wav, "audio/wav").orElseThrow()).isEqualTo(1.0);
        assertThat(inspector.signatureMatches(wav, "audio/webm")).isFalse();
    }

    @Test
    void serviceRejectsFormatsWhoseDurationCannotBeVerified() {
        GeminiSpeechService service = new GeminiSpeechService(inspector, new SmartLineOpsProperties());
        ReflectionTestUtils.setField(service, "apiKey", "test-key");
        MockMultipartFile mp3 = new MockMultipartFile("audio", "sample.mp3", "audio/mpeg", new byte[]{'I', 'D', '3'});

        assertThatThrownBy(() -> service.transcribe("engineer", mp3, "zh-TW"))
                .isInstanceOf(com.smartlineops.api.ApiException.class)
                .hasMessageContaining("不支援此音訊 MIME type");
    }

    private byte[] wav(int samples) {
        byte[] bytes = new byte[44 + samples];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        putAscii(bytes, 0, "RIFF");
        buffer.putInt(4, 36 + samples);
        putAscii(bytes, 8, "WAVE");
        putAscii(bytes, 12, "fmt ");
        buffer.putInt(16, 16);
        buffer.putShort(20, (short) 1);
        buffer.putShort(22, (short) 1);
        buffer.putInt(24, 8_000);
        buffer.putInt(28, 8_000);
        buffer.putShort(32, (short) 1);
        buffer.putShort(34, (short) 8);
        putAscii(bytes, 36, "data");
        buffer.putInt(40, samples);
        return bytes;
    }

    private void putAscii(byte[] target, int offset, String value) {
        for (int index = 0; index < value.length(); index++) target[offset + index] = (byte) value.charAt(index);
    }
}
