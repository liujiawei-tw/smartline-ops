package com.smartlineops.auth;

import java.util.UUID;

import com.smartlineops.api.ApiDtos;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.User;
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
        return jdbcTemplate.query("SELECT id, username, password_hash, role, enabled FROM app_users WHERE username = ?",
                resultSet -> {
                    if (!resultSet.next()) {
                        throw new UsernameNotFoundException("找不到帳號。");
                    }
                    String role = resultSet.getString("role");
                    return User.withUsername(resultSet.getString("username"))
                            .password(resultSet.getString("password_hash"))
                            .roles(role)
                            .disabled(!resultSet.getBoolean("enabled"))
                            .build();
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
