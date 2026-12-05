package com.smartlineops.maintenance;

import java.util.Map;

/** 舊資料結構相容：新維修不再獨立擷取、確認或儲存原因。 */
final class ReportCause {
    private ReportCause() { }

    static String extract(String body) { return ""; }

    static void normalize(Map<String, Object> payload) {
        payload.put("causeStatus", "UNCONFIRMED");
        payload.put("confirmedCause", "");
    }

    static boolean matches(Map<String, Object> payload) {
        return "UNCONFIRMED".equals(payload.get("causeStatus"))
                && (payload.get("confirmedCause") == null || "".equals(payload.get("confirmedCause")));
    }
}
