package com.smartlineops.maintenance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 由實際維修正文推導原因；不得以獨立欄位覆蓋正文。 */
final class ReportCause {
    private static final Pattern EXPLICIT = Pattern.compile("(?:已核實(?:的)?(?:故障)?原因|已確認(?:的)?(?:故障)?原因|(?:故障|異常|停機|主要)?原因|根因)(?:為|是|[:：]|在於)\\s*(.+)$|(?:故障|異常|停機)(?:是|為)?(?:由於|因為|因)\\s*(.+)$");
    private static final Pattern OBSERVED = Pattern.compile("^(?:(?:經|現場|實際|拆機|拆解|檢查|檢測|排查|拆檢|測試|後|已|確認|核實)\\s*)*(?:發現|查出|查明|檢出|確認|核實)\\s*(.+)$");
    private static final Pattern DEFECT = Pattern.compile("(?:卡死|卡住|磨損|斷裂|破裂|破損|鬆脫|鬆動|接觸不良|短路|斷路|漏油|漏氣|堵塞|阻塞|燒毀|燒壞|失效|損壞|故障|過載|散熱不良|供電不足|偏移|變形|缺油|積碳|異物|過熱|皮帶斷掉|線路脫落)(?:所致|造成)?$");
    private static final Pattern UNCERTAIN = Pattern.compile("可能|疑似|推測|懷疑|尚未|未確認|未能確認|未查明|沒有確認|無法確認|不確定|待確認|假設|排除不了|並非|不是|未發現|沒有發現|未見|無異常|未損壞|沒有損壞|建議|應檢查|請檢查|若|如果");
    private static final Pattern RETRACTION = Pattern.compile("原因|根因|不是|並非|未確認|無法確認|未查明");
    private ReportCause() { }

    static String extract(String body) {
        List<String> candidates = new ArrayList<>();
        for (String line : (body == null ? "" : body).split("[\\n。！？；!?;，,]")) {
            String value = line.strip();
            if (value.isEmpty()) continue;
            if (UNCERTAIN.matcher(value).find()) {
                if (RETRACTION.matcher(value).find()) candidates.clear();
                continue;
            }
            var explicit = EXPLICIT.matcher(value);
            var observed = OBSERVED.matcher(value);
            String candidate = "";
            if (explicit.find()) candidate = explicit.group(1) != null ? explicit.group(1) : explicit.group(2);
            else if (observed.matches() && DEFECT.matcher(observed.group(1).strip()).find()) candidate = observed.group(1);
            candidate = candidate.strip();
            if (!candidate.isEmpty() && !candidates.contains(candidate)) candidates.add(candidate);
        }
        String cause = String.join("；", candidates);
        return cause.substring(0, Math.min(4000, cause.length()));
    }
    static void normalize(Map<String, Object> payload) {
        String cause = extract(payload.get("actionTaken") instanceof String body ? body : "");
        payload.put("causeStatus", cause.isEmpty() ? "UNCONFIRMED" : "CONFIRMED");
        payload.put("confirmedCause", cause);
    }
    static boolean matches(Map<String, Object> payload) {
        String cause = extract(payload.get("actionTaken") instanceof String body ? body : "");
        Object stored = payload.get("confirmedCause");
        return (cause.isEmpty() ? "UNCONFIRMED" : "CONFIRMED").equals(payload.get("causeStatus"))
                && cause.equals(stored == null ? "" : stored);
    }
}
