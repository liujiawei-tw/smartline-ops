package com.smartlineops.maintenance;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class ReportCauseTest {
    @Test void normalizesNewDraftWithoutChangingWorkText() {
        String work = "檢查發現軸承卡死，已更換軸承。";
        Map<String,Object> body = new HashMap<>(Map.of("actionTaken",work,"confirmedCause","舊原因","causeStatus","CONFIRMED"));
        ReportCause.normalize(body);
        assertThat(body).containsEntry("confirmedCause","").containsEntry("causeStatus","UNCONFIRMED").containsEntry("actionTaken",work);
        assertThat(ReportCause.matches(body)).isTrue();
        assertThat(ReportCause.extract(work)).isEmpty();
    }
}
