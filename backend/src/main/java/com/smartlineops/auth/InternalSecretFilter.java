package com.smartlineops.auth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import com.smartlineops.mcp.McpUserScopeRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class InternalSecretFilter extends OncePerRequestFilter {

    private final McpUserScopeRegistry mcpUserScopeRegistry;

    @Value("${smartlineops.security.industrial-secret:}")
    private String industrialSecret;

    @Value("${smartlineops.security.mcp-internal-secret:}")
    private String mcpSecret;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/internal/industrial/") && !path.equals("/mcp") && !path.equals("/mcp/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String expected = path.startsWith("/api/internal/industrial/") ? industrialSecret : mcpSecret;
        String headerName = path.startsWith("/api/internal/industrial/")
                ? "X-Industrial-Secret" : "X-Mcp-Internal-Secret";
        String provided = request.getHeader(headerName);
        if (expected == null || expected.isBlank() || provided == null ||
                !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                        provided.getBytes(StandardCharsets.UTF_8))) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "未通過內部服務驗證。");
            return;
        }
        if (path.equals("/mcp") || path.equals("/mcp/")) {
            if (!mcpUserScopeRegistry.isValid(request.getHeader("X-Mcp-User-Scope"))) {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "MCP 使用者權限已失效。");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }
}
