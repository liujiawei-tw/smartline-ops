package com.smartlineops.monitoring;

import com.smartlineops.api.ApiDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MonitoringController {

    private final MonitoringService monitoringService;
    private final MonitoringEventHub eventHub;

    @GetMapping("/lines")
    public ApiDtos.LineListResponse lines() { return monitoringService.lines(); }

    @GetMapping("/equipment/{code}")
    public ApiDtos.EquipmentDetails equipment(@PathVariable String code) { return monitoringService.equipment(code); }

    @GetMapping("/equipment/{code}/telemetry")
    public ApiDtos.TelemetryResponse telemetry(@PathVariable String code, @RequestParam(defaultValue = "60") int minutes) {
        return monitoringService.telemetry(code, minutes);
    }

    @GetMapping("/alarms")
    public ApiDtos.PageResponse<ApiDtos.AlarmResponse> alarms(
            @RequestParam(defaultValue = "ACTIVE") String status, @RequestParam(required = false) String lineCode,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return monitoringService.alarms(status, lineCode, page, size);
    }

    @GetMapping(value = "/monitoring/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication authentication) { return eventHub.subscribe(monitoringService.currentSnapshot(), authentication); }
}
