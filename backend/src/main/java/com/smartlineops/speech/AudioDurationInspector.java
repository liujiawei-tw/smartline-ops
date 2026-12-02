package com.smartlineops.speech;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.OptionalDouble;

import org.springframework.stereotype.Component;

@Component
public class AudioDurationInspector {

    public OptionalDouble durationSeconds(byte[] audio, String mimeType) {
        if (isWav(audio)) return wavDuration(audio);
        if (isMp4(audio)) return mp4Duration(audio);
        if (isWebm(audio)) return webmDuration(audio);
        return OptionalDouble.empty();
    }

    public boolean signatureMatches(byte[] bytes, String mimeType) {
        String mime = baseMime(mimeType);
        return switch (mime) {
            case "audio/webm" -> isWebm(bytes);
            case "audio/mp4", "audio/x-m4a", "audio/m4a" -> isMp4(bytes);
            case "audio/wav", "audio/x-wav" -> isWav(bytes);
            case "audio/mpeg", "audio/mp3" -> has(bytes, 0, "ID3") || (bytes.length > 1 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xe0) == 0xe0);
            case "audio/aac" -> bytes.length > 1 && (bytes[0] & 0xff) == 0xff && (bytes[1] & 0xf6) == 0xf0;
            case "audio/ogg" -> has(bytes, 0, "OggS");
            case "audio/flac" -> has(bytes, 0, "fLaC");
            default -> false;
        };
    }

    // 依 WAV chunk 標頭計算時長，逐段檢查長度以避免不可信的 chunk size 越界。
    private OptionalDouble wavDuration(byte[] bytes) {
        try {
            int sampleRate = 0;
            int bytesPerSecond = 0;
            long dataSize = -1;
            for (int offset = 12; offset + 8 <= bytes.length;) {
                String id = new String(bytes, offset, 4, java.nio.charset.StandardCharsets.US_ASCII);
                long chunkSize = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
                if (chunkSize > bytes.length || offset + 8L + chunkSize > bytes.length) break;
                if ("fmt ".equals(id) && chunkSize >= 16) {
                    sampleRate = ByteBuffer.wrap(bytes, offset + 12, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    bytesPerSecond = ByteBuffer.wrap(bytes, offset + 16, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                } else if ("data".equals(id)) dataSize = chunkSize;
                offset += 8 + (int) chunkSize + ((int) chunkSize & 1);
            }
            if (dataSize >= 0 && bytesPerSecond > 0) return OptionalDouble.of((double) dataSize / bytesPerSecond);
        } catch (Exception ignored) { }
        return OptionalDouble.empty();
    }

    // 讀取 MP4 mvhd 時間刻度；檔案副檔名或瀏覽器宣告的 MIME 不作為格式判斷依據。
    private OptionalDouble mp4Duration(byte[] bytes) {
        for (int i = 4; i + 28 < bytes.length; i++) {
            if (bytes[i] != 'm' || bytes[i + 1] != 'v' || bytes[i + 2] != 'h' || bytes[i + 3] != 'd') continue;
            int version = bytes[i + 4] & 0xff;
            try {
                ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
                long timeScale;
                long duration;
                if (version == 1 && i + 40 <= bytes.length) {
                    timeScale = Integer.toUnsignedLong(buffer.getInt(i + 24));
                    duration = buffer.getLong(i + 28);
                } else {
                    timeScale = Integer.toUnsignedLong(buffer.getInt(i + 16));
                    duration = Integer.toUnsignedLong(buffer.getInt(i + 20));
                }
                if (timeScale > 0 && duration > 0) return OptionalDouble.of((double) duration / timeScale);
            } catch (Exception ignored) { }
        }
        return OptionalDouble.empty();
    }

    // WebM 使用 EBML 元素中的 timecode scale 與 duration，缺少 duration 時交由上層拒絕。
    private OptionalDouble webmDuration(byte[] bytes) {
        long timecodeScale = findUnsignedElement(bytes, new byte[]{0x2a, (byte) 0xd7, (byte) 0xb1}, 1_000_000L);
        OptionalDouble duration = findFloatElement(bytes, new byte[]{0x44, (byte) 0x89});
        if (duration.isEmpty()) return duration;
        return OptionalDouble.of(duration.getAsDouble() * timecodeScale / 1_000_000_000d);
    }

    private OptionalDouble findFloatElement(byte[] bytes, byte[] id) {
        for (int i = 0; i + id.length + 2 < bytes.length; i++) if (matches(bytes, i, id)) {
            int sizeLength = vintLength(bytes[i + id.length]);
            if (sizeLength < 1 || sizeLength > 8 || i + id.length + sizeLength >= bytes.length) continue;
            long size = readVint(bytes, i + id.length, sizeLength);
            int start = i + id.length + sizeLength;
            if ((size == 4 || size == 8) && start + size <= bytes.length) {
                ByteBuffer value = ByteBuffer.wrap(bytes, start, (int) size).order(ByteOrder.BIG_ENDIAN);
                double seconds = size == 4 ? value.getFloat() : value.getDouble();
                if (Double.isFinite(seconds) && seconds > 0) return OptionalDouble.of(seconds);
            }
        }
        return OptionalDouble.empty();
    }

    private long findUnsignedElement(byte[] bytes, byte[] id, long fallback) {
        for (int i = 0; i + id.length + 2 < bytes.length; i++) if (matches(bytes, i, id)) {
            int sizeLength = vintLength(bytes[i + id.length]);
            if (sizeLength < 1 || sizeLength > 8 || i + id.length + sizeLength >= bytes.length) continue;
            long size = readVint(bytes, i + id.length, sizeLength);
            int start = i + id.length + sizeLength;
            if (size > 0 && size <= 8 && start + size <= bytes.length) {
                long value = 0;
                for (int j = 0; j < size; j++) value = (value << 8) | (bytes[start + j] & 0xffL);
                if (value > 0) return value;
            }
        }
        return fallback;
    }

    private int vintLength(byte first) {
        int value = first & 0xff;
        for (int marker = 0x80, length = 1; length <= 8; marker >>= 1, length++) if ((value & marker) != 0) return length;
        return -1;
    }

    private long readVint(byte[] bytes, int offset, int length) {
        long value = bytes[offset] & (0xff >>> length);
        for (int i = 1; i < length; i++) value = (value << 8) | (bytes[offset + i] & 0xffL);
        return value;
    }

    private boolean isWebm(byte[] bytes) { return bytes.length >= 4 && (bytes[0] & 0xff) == 0x1a && (bytes[1] & 0xff) == 0x45 && (bytes[2] & 0xff) == 0xdf && (bytes[3] & 0xff) == 0xa3; }
    private boolean isWav(byte[] bytes) { return has(bytes, 0, "RIFF") && bytes.length >= 12 && has(bytes, 8, "WAVE"); }
    private boolean isMp4(byte[] bytes) { return bytes.length >= 12 && has(bytes, 4, "ftyp"); }
    private boolean has(byte[] bytes, int offset, String value) { return offset >= 0 && offset + value.length() <= bytes.length && new String(bytes, offset, value.length(), java.nio.charset.StandardCharsets.US_ASCII).equals(value); }
    private boolean matches(byte[] bytes, int offset, byte[] expected) { if (offset + expected.length > bytes.length) return false; for(int i=0;i<expected.length;i++)if(bytes[offset+i]!=expected[i])return false; return true; }
    private String baseMime(String value) { int split = value == null ? -1 : value.indexOf(';'); return (split >= 0 ? value.substring(0, split) : value == null ? "" : value).trim().toLowerCase(java.util.Locale.ROOT); }
}
