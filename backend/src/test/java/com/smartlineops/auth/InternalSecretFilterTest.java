package com.smartlineops.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartlineops.config.SmartLineOpsProperties;
import com.smartlineops.mcp.McpUserScopeRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class InternalSecretFilterTest {

    private McpUserScopeRegistry scopeRegistry;
    private InternalSecretFilter filter;

    @BeforeEach
    void setUp() {
        scopeRegistry = mock(McpUserScopeRegistry.class);
        SmartLineOpsProperties properties = new SmartLineOpsProperties();
        properties.getSecurity().setIndustrialSecret("industrial-test-secret");
        properties.getSecurity().setMcpInternalSecret("mcp-test-secret");
        filter = new InternalSecretFilter(scopeRegistry, properties);
    }

    @Test
    void internalIndustrialEndpointRequiresExactSecret() throws Exception {
        MockHttpServletRequest request = request("/api/internal/industrial/runs");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void validIndustrialSecretAllowsRequest() throws Exception {
        MockHttpServletRequest request = request("/api/internal/industrial/runs");
        request.addHeader("X-Industrial-Secret", "industrial-test-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void mcpRequiresBothInternalSecretAndValidUserScope() throws Exception {
        MockHttpServletRequest request = request("/mcp");
        request.addHeader("X-Mcp-Internal-Secret", "mcp-test-secret");
        request.addHeader("X-Mcp-User-Scope", "scope-token");
        when(scopeRegistry.isValid("scope-token")).thenReturn(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isSameAs(request);
        verify(scopeRegistry).isValid("scope-token");
    }

    @Test
    void mcpRejectsMissingUserScope() throws Exception {
        MockHttpServletRequest request = request("/mcp");
        request.addHeader("X-Mcp-Internal-Secret", "mcp-test-secret");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(401);
    }

    private MockHttpServletRequest request(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI(path);
        return request;
    }
}
