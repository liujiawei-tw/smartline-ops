package com.smartlineops.auth;

import java.time.Instant;
import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class UserManagementDtos {
    private UserManagementDtos() { }

    public record ManagedUser(UUID id, String username, String role, boolean enabled, long version,
                              Instant createdAt, Instant updatedAt) { }
    public record UserCreate(@NotBlank @Size(max = 80) String username,
                             @NotNull @Size(min = 1, max = 8) String password,
                             @NotBlank String role) { }
    public record UserUpdate(@NotNull Long version, @NotBlank String role, @NotNull Boolean enabled) { }
    public record UserDelete(@NotNull Long version, @NotBlank String usernameConfirmation) { }
    public record PasswordReset(@NotNull Long version, @NotNull @Size(min = 1, max = 8) String newPassword) { }
}
