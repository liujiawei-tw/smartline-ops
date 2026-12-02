package com.smartlineops.industrial;

import com.smartlineops.api.ApiDtos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/internal/industrial")
@RequiredArgsConstructor
public class IndustrialController {

    private final IndustrialService industrialService;

    @PostMapping("/runs")
    public ApiDtos.RunRegistrationResponse registerRun(@Valid @RequestBody ApiDtos.RunRegistration request) {
        return industrialService.registerRun(request);
    }

    @PostMapping("/snapshots")
    public ApiDtos.SnapshotAck snapshot(@Valid @RequestBody ApiDtos.IndustrialSnapshot snapshot) {
        return industrialService.acceptSnapshot(snapshot);
    }
}
