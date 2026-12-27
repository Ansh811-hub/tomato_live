package com.tomato.tomato_live.dto;

import com.tomato.tomato_live.entity.Role;

import java.util.UUID;

public class AuthResponse {

    private final String accessToken;
    private final String tokenType;
    private final long expiresIn;
    private final UUID userId;
    private final String email;
    private final Role role;

    public AuthResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            UUID userId,
            String email,
            Role role) {
        this.accessToken = accessToken;
        this.tokenType = tokenType;
        this.expiresIn = expiresIn;
        this.userId = userId;
        this.email = email;
        this.role = role;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public String getTokenType() {
        return tokenType;
    }

    public long getExpiresIn() {
        return expiresIn;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getEmail() {
        return email;
    }

    public Role getRole() {
        return role;
    }
}
