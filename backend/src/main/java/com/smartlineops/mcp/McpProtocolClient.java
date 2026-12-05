package com.smartlineops.mcp;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import com.smartlineops.api.ApiException;
import com.smartlineops.config.SmartLineOpsProperties;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class McpProtocolClient {

    private final ObjectMapper objectMapper;
    private final String endpoint;
    private final String internalSecret;

    public McpProtocolClient(ObjectMapper objectMapper,
                             @Value("${server.port:8080}") int port,
                             SmartLineOpsProperties properties,
                             @Value("${SMARTLINEOPS_MCP_BASE_URL:}") String configuredBaseUrl) {
        this.objectMapper = objectMapper;
        this.internalSecret = properties.getSecurity().getMcpInternalSecret();
        String base = configuredBaseUrl == null || configuredBaseUrl.isBlank() ? "http://127.0.0.1:" + port : configuredBaseUrl;
        this.endpoint = base.replaceAll("/$", "") + "/mcp";
    }

    public List<String> listToolNames(String userScope) {
        return withClient(userScope, client -> client.listTools().tools().stream().map(McpSchema.Tool::name).toList());
    }

    /** 取得真實 MCP schema，而非以問題文字猜測工具。 */
    public List<Map<String, Object>> listToolDefinitions(String userScope) {
        return withClient(userScope, client -> client.listTools().tools().stream().map(tool -> {
            Map<String, Object> definition = new LinkedHashMap<>();
            definition.put("name", tool.name());
            definition.put("description", tool.description());
            definition.put("inputSchema", objectMapper.convertValue(tool.inputSchema(), new TypeReference<Map<String, Object>>() { }));
            return definition;
        }).toList());
    }

    public ToolCallResult call(String userScope, String toolName, Map<String, Object> arguments) {
        long started = System.nanoTime();
        ToolCallResult result = withClient(userScope, client -> {
            List<McpSchema.Tool> serverTools = client.listTools().tools();
            if (serverTools.stream().noneMatch(tool -> tool.name().equals(toolName))) {
                throw ApiException.invalid("MCP 伺服器未提供此工具。");
            }
            McpSchema.CallToolResult call = client.callTool(new McpSchema.CallToolRequest(toolName, arguments));
            boolean toolError = Boolean.TRUE.equals(call.isError());
            if (toolError) log.warn("MCP 工具失敗 tool={} error={}", toolName, sanitizedToolError(call));
            Object data = call.structuredContent();
            if (data == null) {
                String text = call.content().stream().filter(McpSchema.TextContent.class::isInstance)
                        .map(McpSchema.TextContent.class::cast).map(McpSchema.TextContent::text).findFirst().orElse("{}");
                try { data = objectMapper.readValue(text, new TypeReference<Map<String, Object>>() { }); }
                catch (Exception exception) { data = Map.of("text", text); }
            }
            return new ToolCallResult(data, toolError,
                    Duration.ofNanos(System.nanoTime() - started).toMillis());
        });
        return result;
    }

    private String sanitizedToolError(McpSchema.CallToolResult result) {
        String message = result.content() == null ? "" : result.content().stream()
                .filter(McpSchema.TextContent.class::isInstance)
                .map(McpSchema.TextContent.class::cast)
                .map(McpSchema.TextContent::text)
                .filter(value -> value != null && !value.isBlank())
                .findFirst().orElse("");
        if (message.isBlank()) return "工具回傳錯誤";
        String sanitized = message
                .replaceAll("(?i)(secret|token|password|api[-_]?key|authorization)(\\s*[:=]\\s*|\\s+)[^\\s,;]+", "$1=[redacted]")
                .replaceAll("AIza[0-9A-Za-z_-]{20,}", "[redacted]")
                .replaceAll("[\\r\\n\\t]+", " ").strip();
        return sanitized.length() <= 240 ? sanitized : sanitized.substring(0, 240);
    }

    private <T> T withClient(String userScope, ClientOperation<T> operation) {
        if (internalSecret == null || internalSecret.isBlank()) throw ApiException.unavailable("MCP internal secret 尚未設定。");
        if (userScope == null || userScope.isBlank()) throw ApiException.unavailable("MCP 使用者 scope 尚未建立。");
        var transport = HttpClientStreamableHttpTransport.builder(endpoint)
                .connectTimeout(Duration.ofSeconds(5))
                .httpRequestCustomizer((builder, method, uri, body, context) -> builder
                        .header("X-Mcp-Internal-Secret", internalSecret)
                        .header("X-Mcp-User-Scope", userScope))
                .build();
        try (McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(45))
                .initializationTimeout(Duration.ofSeconds(10))
                .clientInfo(McpSchema.Implementation.builder("smartline-ops-backend", "0.1.0").build())
                .build()) {
            client.initialize();
            return operation.run(client);
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw ApiException.unavailable("MCP Streamable HTTP 連線或工具呼叫失敗。");
        }
    }

    @FunctionalInterface
    private interface ClientOperation<T> { T run(McpSyncClient client); }

    public record ToolCallResult(Object data, boolean isError, long durationMs) { }
}
