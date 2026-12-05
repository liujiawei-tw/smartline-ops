package com.smartlineops.maintenance;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ReportCauseTest {
    @Test void derivesAndReplacesCauseFromActualWork() {
        Map<String,Object> body = new HashMap<>(Map.of("actionTaken","檢查發現軸承卡死，已更換軸承。","confirmedCause","舊原因"));
        ReportCause.normalize(body);
        assertThat(body).containsEntry("confirmedCause","軸承卡死").containsEntry("causeStatus","CONFIRMED");
        body.put("actionTaken","檢查發現接頭鬆脫，已重新固定。");
        ReportCause.normalize(body);
        assertThat(body).containsEntry("confirmedCause","接頭鬆脫");
        body.put("actionTaken","更換零件後運轉正常。");
        ReportCause.normalize(body);
        assertThat(body).containsEntry("confirmedCause","").containsEntry("causeStatus","UNCONFIRMED");
    }
    @Test void doesNotPromoteSpeculationOrRetractedCause() {
        assertThat(ReportCause.extract("確認馬達過載原因為軸承卡死。已更換軸承。")).isEqualTo("軸承卡死");
        assertThat(ReportCause.extract("疑似原因為軸承磨損。")).isEmpty();
        assertThat(ReportCause.extract("原因為軸承卡死。後續確認原因尚未查明。")).isEmpty();
    }
}
