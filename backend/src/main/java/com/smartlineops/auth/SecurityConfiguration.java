package com.smartlineops.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

@Configuration
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfiguration {

    private final InternalSecretFilter internalSecretFilter;
    private final JdbcTemplate jdbcTemplate;

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        HttpSessionCsrfTokenRepository repository = new HttpSessionCsrfTokenRepository();
        repository.setHeaderName("X-CSRF-TOKEN");
        return repository;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            CsrfTokenRepository csrfTokenRepository,
                                            SecurityContextRepository securityContextRepository) throws Exception {
        http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository)
                        .ignoringRequestMatchers("/api/internal/industrial/**", "/mcp", "/mcp/"))
                .securityContext(context -> context.securityContextRepository(securityContextRepository))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/api/auth/csrf", "/api/auth/login").permitAll()
                        .requestMatchers("/api/internal/industrial/**", "/mcp", "/mcp/").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // 報修與既有查詢保留給產線角色；工程寫入仍由後續明確限制。
                        .requestMatchers(HttpMethod.GET, "/api/incidents/**", "/api/maintenance/resolve",
                                "/api/maintenance/records", "/api/maintenance/records/**", "/api/maintenance/pending-reports")
                        .hasAnyRole("OPERATOR", "ENGINEER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/requests")
                        .hasAnyRole("OPERATOR", "ENGINEER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/maintenance/requests/accept")
                        .hasAnyRole("ENGINEER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/simulation/**").hasAnyRole("ENGINEER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/knowledge/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/knowledge/**").hasRole("ADMIN")
                        .requestMatchers("/api/knowledge/**").authenticated()
                        .requestMatchers("/api/incidents/**", "/api/maintenance/**", "/api/diagnosis/feedback").hasAnyRole("ENGINEER", "ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .addFilterBefore(internalSecretFilter, AnonymousAuthenticationFilter.class)
                // 僅加入安全鏈，不註冊成 servlet Filter bean，避免在安全上下文載入前執行或重複執行。
                .addFilterAfter(new SessionVersionFilter(jdbcTemplate), SecurityContextHolderFilter.class);
        return http.build();
    }
}
