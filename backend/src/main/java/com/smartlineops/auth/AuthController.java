package com.smartlineops.auth;

import com.smartlineops.api.ApiDtos;
import com.smartlineops.api.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final AppUserDetailsService userDetailsService;
    private final SecurityContextRepository securityContextRepository;
    private final CsrfTokenRepository csrfTokenRepository;
    private final PasswordService passwordService;

    @GetMapping("/csrf")
    public ApiDtos.CsrfResponse csrf(CsrfToken csrfToken) {
        return new ApiDtos.CsrfResponse(csrfToken.getToken(), csrfToken.getHeaderName());
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request,
                                   HttpServletRequest servletRequest,
                                   HttpServletResponse servletResponse) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(request.username(), request.password()));
        } catch (AuthenticationException exception) {
            throw new ApiException("INVALID_CREDENTIALS", "帳號或密碼不正確。", HttpStatus.UNAUTHORIZED);
        }

        servletRequest.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, servletRequest, servletResponse);

        csrfTokenRepository.saveToken(null, servletRequest, servletResponse);
        CsrfToken refreshed = csrfTokenRepository.generateToken(servletRequest);
        csrfTokenRepository.saveToken(refreshed, servletRequest, servletResponse);
        ApiDtos.UserResponse user = userDetailsService.getPublicUser(authentication.getName());
        return ResponseEntity.ok(user);
    }

    @GetMapping("/me")
    public ApiDtos.UserResponse me(Authentication authentication) {
        return userDetailsService.getPublicUser(authentication.getName());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        csrfTokenRepository.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody PasswordChangeRequest request,
                                               Authentication authentication) {
        passwordService.changePassword(authentication, request.currentPassword(), request.newPassword());
        return ResponseEntity.noContent().build();
    }

    public record LoginRequest(@NotBlank @Size(max = 80) String username,
                               @NotNull @Size(min = 1, max = 200) String password) {
    }

    public record PasswordChangeRequest(@NotNull @Size(min = 1, max = 200) String currentPassword,
                                        @NotNull @Size(min = 1, max = 8) String newPassword) { }
}
