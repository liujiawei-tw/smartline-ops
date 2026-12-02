package com.smartlineops.industrial;

import com.smartlineops.api.ApiDtos;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/simulation")
@RequiredArgsConstructor
public class SimulationController {

    private final IndustrialService industrialService;

    @PostMapping("/commands")
    @PreAuthorize("hasAnyRole('ENGINEER','ADMIN')")
    public ResponseEntity<ApiDtos.CommandResponse> command(@Valid @RequestBody ApiDtos.CommandRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(industrialService.sendCommand(request));
    }
}
