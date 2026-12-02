package com.smartlineops.synthetic;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 專供固定 seed 產生器使用的 UTF-8 JSON 讀寫器，避免增加執行期依賴。 */
final class Json {
    private Json() {}

    static Object parse(String source) {
        Parser parser = new Parser(source);
        Object result = parser.value();
        parser.space();
        if (parser.index != source.length()) throw parser.error("JSON 結尾有多餘內容");
        return result;
    }

    static String pretty(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out, 0);
        return out.append('\n').toString();
    }

    private static void write(Object value, StringBuilder out, int depth) {
        if (value == null) { out.append("null"); return; }
        if (value instanceof String s) { quote(s, out); return; }
        if (value instanceof Number || value instanceof Boolean) { out.append(value); return; }
        if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                newline(out, depth + 1); quote(String.valueOf(entry.getKey()), out); out.append(": ");
                write(entry.getValue(), out, depth + 1); first = false;
            }
            if (!map.isEmpty()) newline(out, depth);
            out.append('}'); return;
        }
        if (value instanceof Iterable<?> values) {
            out.append('['); boolean first = true;
            for (Object item : values) {
                if (!first) out.append(','); newline(out, depth + 1); write(item, out, depth + 1); first = false;
            }
            if (!first) newline(out, depth);
            out.append(']'); return;
        }
        throw new IllegalArgumentException("無法輸出 JSON 型別：" + value.getClass().getName());
    }

    private static void quote(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> { if (c < 0x20) out.append(String.format("\\u%04x", (int) c)); else out.append(c); }
            }
        }
        out.append('"');
    }

    private static void newline(StringBuilder out, int depth) {
        out.append('\n').append("  ".repeat(depth));
    }

    private static final class Parser {
        private final String source;
        private int index;
        private Parser(String source) { this.source = source; }

        private Object value() {
            space();
            if (index >= source.length()) throw error("缺少 JSON 值");
            return switch (source.charAt(index)) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        private Map<String, Object> object() {
            index++; space(); Map<String, Object> result = new LinkedHashMap<>();
            if (take('}')) return result;
            while (true) {
                space(); if (index >= source.length() || source.charAt(index) != '"') throw error("物件鍵必須是字串");
                String key = string(); space(); expect(':');
                if (result.putIfAbsent(key, value()) != null) throw error("重複的 JSON 欄位：" + key);
                space(); if (take('}')) return result; expect(',');
            }
        }

        private List<Object> array() {
            index++; space(); List<Object> result = new ArrayList<>();
            if (take(']')) return result;
            while (true) { result.add(value()); space(); if (take(']')) return result; expect(','); }
        }

        private String string() {
            expect('"'); StringBuilder out = new StringBuilder();
            while (index < source.length()) {
                char c = source.charAt(index++);
                if (c == '"') return out.toString();
                if (c != '\\') { if (c < 0x20) throw error("字串含控制字元"); out.append(c); continue; }
                if (index >= source.length()) throw error("不完整的跳脫字元");
                char esc = source.charAt(index++);
                switch (esc) {
                    case '"', '\\', '/' -> out.append(esc);
                    case 'b' -> out.append('\b'); case 'f' -> out.append('\f'); case 'n' -> out.append('\n');
                    case 'r' -> out.append('\r'); case 't' -> out.append('\t');
                    case 'u' -> { if (index + 4 > source.length()) throw error("不完整的 Unicode 跳脫"); out.append((char) Integer.parseInt(source.substring(index, index + 4), 16)); index += 4; }
                    default -> throw error("未知的跳脫字元");
                }
            }
            throw error("字串未結束");
        }

        private Object number() {
            int start = index;
            if (take('-')) { /* 負號後仍需數字 */ }
            while (index < source.length() && Character.isDigit(source.charAt(index))) index++;
            if (take('.')) while (index < source.length() && Character.isDigit(source.charAt(index))) index++;
            if (index < source.length() && (source.charAt(index) == 'e' || source.charAt(index) == 'E')) {
                index++; if (index < source.length() && (source.charAt(index) == '+' || source.charAt(index) == '-')) index++;
                while (index < source.length() && Character.isDigit(source.charAt(index))) index++;
            }
            if (start == index) throw error("無效的 JSON 值");
            try { return new BigDecimal(source.substring(start, index)); } catch (NumberFormatException ex) { throw error("無效數字"); }
        }

        private Object literal(String token, Object value) {
            if (!source.startsWith(token, index)) throw error("無效的 JSON 常數");
            index += token.length(); return value;
        }

        private void space() { while (index < source.length() && Character.isWhitespace(source.charAt(index))) index++; }
        private boolean take(char c) { if (index < source.length() && source.charAt(index) == c) { index++; return true; } return false; }
        private void expect(char c) { if (!take(c)) throw error("預期字元 " + c); }
        private IllegalArgumentException error(String message) { return new IllegalArgumentException(message + "，位置 " + index); }
    }
}
