package com.tomato.tomato_live.dto;

import com.tomato.tomato_live.entity.Role;

import java.time.Instant;
import java.util.UUID;

public class UserProfileResponse {

    private final UUID id;
    private final String email;
    private final String fullName;
    private final Role role;
    private final boolean enabled;
    private final Instant createdAt;

    public UserProfileResponse(
            UUID id,
            String email,
            String fullName,
            Role role,
            boolean enabled,
            Instant createdAt) {
        this.id = id;
        this.email = email;
        this.fullName = fullName;
        this.role = role;
        this.enabled = enabled;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public Role getRole() {
        return role;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
