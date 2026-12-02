package com.smartlineops.auth;

import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AppUserDetailsService implements UserDetailsService {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        return jdbcTemplate.query("SELECT id, username, password_hash, role, enabled, auth_version FROM app_users WHERE username = ?",
                resultSet -> {
                    if (!resultSet.next()) {
                        throw new UsernameNotFoundException("找不到帳號。");
                    }
                    return new DatabaseUserDetails(resultSet.getObject("id", UUID.class), resultSet.getString("username"),
                            resultSet.getString("password_hash"), resultSet.getString("role"), resultSet.getBoolean("enabled"),
                            resultSet.getLong("auth_version"));
                }, username);
    }

    public ApiDtos.UserResponse getPublicUser(String username) {
        return jdbcTemplate.query("SELECT id, username, role FROM app_users WHERE username = ? AND enabled = true",
                resultSet -> {
                    if (!resultSet.next()) {
                        throw new UsernameNotFoundException("找不到啟用中的帳號。");
                    }
                    return new ApiDtos.UserResponse(resultSet.getObject("id", UUID.class),
                            resultSet.getString("username"), resultSet.getString("role"));
                }, username);
    }
}
