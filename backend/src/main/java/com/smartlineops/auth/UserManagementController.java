package com.smartlineops.auth;

import java.util.UUID;
import com.smartlineops.api.ApiDtos;
import com.smartlineops.auth.UserManagementDtos.*;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class UserManagementController {
    private final UserManagementService service;

    @GetMapping
    public ApiDtos.PageResponse<ManagedUser> list(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String q, Authentication authentication) {
        return service.list(page, size, q, authentication);
    }
    @PostMapping
    public ResponseEntity<ManagedUser> create(@Valid @RequestBody UserCreate request, Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request, authentication));
    }
    @PatchMapping("/{id}")
    public ManagedUser update(@PathVariable UUID id, @Valid @RequestBody UserUpdate request, Authentication authentication) {
        return service.update(id, request, authentication);
    }
    @PostMapping("/{id}/password")
    public ManagedUser resetPassword(@PathVariable UUID id, @Valid @RequestBody PasswordReset request, Authentication authentication) {
        return service.resetPassword(id, request, authentication);
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id, @Valid @RequestBody UserDelete request, Authentication authentication) {
        service.delete(id, request, authentication);
        return ResponseEntity.noContent().build();
    }

}
