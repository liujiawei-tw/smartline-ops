package com.smartlineops.mcp;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;
import java.util.Base64;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.smartlineops.auth.DatabaseUserDetails;
import com.smartlineops.api.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Component
@RequiredArgsConstructor
public class McpUserScopeRegistry {

    private static final long VALID_SECONDS = 120;
    private static final Set<String> CURRENT_ROLES = Set.of("OPERATOR", "ENGINEER", "ADMIN");
    private final SecureRandom secureRandom = new SecureRandom();
    private final Map<String, UserScope> scopes = new ConcurrentHashMap<>();
    private final Map<String, WriteGrant> writeGrants = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public String issue(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal)) throw new IllegalArgumentException("需要資料庫驗證的使用者。");
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String role = authentication.getAuthorities().stream().map(authority -> authority.getAuthority())
                .filter(authority -> authority.startsWith("ROLE_")).map(authority -> authority.substring(5))
                .filter(CURRENT_ROLES::contains).findFirst().orElse("OPERATOR");
        Instant now = Instant.now();
        scopes.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        writeGrants.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
        scopes.put(token, new UserScope(principal.getUserId(), authentication.getName(), role, principal.getAuthVersion(), now.plusSeconds(VALID_SECONDS)));
        return token;
    }

    public boolean isValid(String token) {
        if (token == null || token.isBlank()) return false;
        UserScope scope = scopes.get(token);
        if (scope == null) return false;
        if (scope.expiresAt().isBefore(Instant.now())) {
            scopes.remove(token);
            return false;
        }
        // 短效 scope 也綁憑證版號，避免已撤銷的 session 透過先前工具授權繼續操作。
        Integer active = jdbcTemplate.queryForObject("SELECT count(*) FROM app_users WHERE id=? AND username=? AND role=? AND enabled=true AND auth_version=?",
                Integer.class, scope.userId(), scope.username(), scope.role(), scope.authVersion());
        return active != null && active == 1;
    }

    /** 明確經後端語意及權限驗證後，建立僅能呼叫一次且綁定參數的 MCP 寫入授權。 */
    public String issueWriteGrant(String scopeToken, Authentication authentication, String toolName, Map<String, Object> arguments) {
        if (!isValid(scopeToken) || authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof DatabaseUserDetails principal)) {
            throw ApiException.forbidden("MCP 寫入授權已失效，請重新送出操作。");
        }
        UserScope scope = scopes.get(scopeToken);
        if (scope == null || !scope.userId().equals(principal.getUserId()) || !scope.username().equals(authentication.getName()) || scope.authVersion() != principal.getAuthVersion()) {
            throw ApiException.forbidden("MCP 使用者 scope 與目前登入資料不一致。");
        }
        String role = authentication.getAuthorities().stream().map(authority -> authority.getAuthority())
                .filter(authority -> authority.equals("ROLE_ENGINEER") || authority.equals("ROLE_ADMIN"))
                .map(authority -> authority.substring(5)).findFirst().orElse(null);
        if (role == null || !role.equals(scope.role())) throw ApiException.forbidden("此角色不可執行維修寫入。");
        String token = randomToken();
        writeGrants.put(token, new WriteGrant(scopeToken, scope.userId(), scope.username(), scope.role(), scope.authVersion(),
                toolName, canonicalJson(arguments), Instant.now().plusSeconds(VALID_SECONDS)));
        return token;
    }

    /** MCP 寫入工具消耗一次性授權並重建伺服器確認過的使用者身分。 */
    public Authentication consumeWriteGrant(String grantToken, String scopeToken, String toolName, Map<String, Object> arguments) {
        WriteGrant grant = grantToken == null ? null : writeGrants.remove(grantToken);
        if (grant == null || grant.expiresAt().isBefore(Instant.now())
                || !grant.scopeToken().equals(scopeToken) || !grant.toolName().equals(toolName)
                || !grant.argumentsJson().equals(canonicalJson(arguments)) || !isValid(scopeToken)) {
            throw ApiException.forbidden("MCP 寫入授權無效、已使用或內容已變更。");
        }
        UserScope scope = scopes.get(scopeToken);
        if (scope == null || !scope.userId().equals(grant.userId()) || !scope.username().equals(grant.username()) || !scope.role().equals(grant.role())
                || scope.authVersion() != grant.authVersion()) throw ApiException.forbidden("MCP 使用者權限已變更。");
        // 交給共用業務服務的身分必須保留 UUID 與 authVersion；不可退化為僅有帳號名稱。
        var principal = new DatabaseUserDetails(grant.userId(), grant.username(), "mcp-write-grant", grant.role(), true, grant.authVersion());
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    /** 唯讀工具使用後端 scope 重建身份；不接受模型指定的角色。 */
    public Authentication readAuthentication(String token) {
        if (!isValid(token)) throw ApiException.forbidden("MCP 使用者權限已失效。");
        UserScope scope = scopes.get(token);
        if (scope == null) throw ApiException.forbidden("MCP 使用者權限已失效。");
        var principal = new DatabaseUserDetails(scope.userId(), scope.username(), "mcp-read-scope", scope.role(), true, scope.authVersion());
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities());
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String canonicalJson(Object value) {
        return canonical(objectMapper.valueToTree(value)).toString();
    }

    private JsonNode canonical(JsonNode source) {
        if (source == null || source.isValueNode()) return source;
        if (source.isObject()) {
            ObjectNode sorted = objectMapper.createObjectNode();
            List<String> names = new ArrayList<>();
            names.addAll(source.propertyNames());
            names.stream().sorted().forEach(name -> sorted.set(name, canonical(source.get(name))));
            return sorted;
        }
        if (source.isArray()) {
            ArrayNode result = objectMapper.createArrayNode();
            source.forEach(value -> result.add(canonical(value)));
            return result;
        }
        return source.deepCopy();
    }

    private record UserScope(UUID userId, String username, String role, long authVersion, Instant expiresAt) { }
    private record WriteGrant(String scopeToken, UUID userId, String username, String role, long authVersion, String toolName,
                              String argumentsJson, Instant expiresAt) { }
}
