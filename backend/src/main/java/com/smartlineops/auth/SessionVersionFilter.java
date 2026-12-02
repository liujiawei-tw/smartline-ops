package com.smartlineops.auth;

import java.io.IOException;
import java.util.UUID;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

@RequiredArgsConstructor
public class SessionVersionFilter extends OncePerRequestFilter {
    private final JdbcTemplate jdbcTemplate;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") || path.startsWith("/api/internal/")
                || path.equals("/api/auth/csrf") || path.equals("/api/auth/login") || path.equals("/api/auth/logout");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof DatabaseUserDetails principal) {
            String role = principal.getAuthorities().iterator().next().getAuthority().substring(5);
            Integer valid = jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM app_users WHERE id=? AND username=? AND enabled=true AND role=? AND auth_version=?
                    """, Integer.class, principal.getUserId(), principal.getUsername(), role, principal.getAuthVersion());
            // 每次使用受保護 API 時核對資料庫版本，停用、改角色或改密碼後舊 session 立即失效。
            if (valid == null || valid != 1) {
                SecurityContextHolder.clearContext();
                var session = request.getSession(false);
                if (session != null) session.invalidate();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":\"SESSION_EXPIRED\",\"message\":\"帳號權限或密碼已更新，請重新登入。\",\"requestId\":\"" + UUID.randomUUID() + "\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
