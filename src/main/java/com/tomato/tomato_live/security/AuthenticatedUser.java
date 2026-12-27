package com.tomato.tomato_live.security;

import com.tomato.tomato_live.entity.Role;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.util.Objects;
import java.util.UUID;

public record AuthenticatedUser(UUID id, Role role) {

    public AuthenticatedUser {
        Objects.requireNonNull(id, "User ID must not be null");
        Objects.requireNonNull(role, "Role must not be null");
    }

    public static AuthenticatedUser fromJwt(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) {
            throw unauthorized();
        }

        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException ex) {
            throw unauthorized();
        }

        String roleClaim = jwt.getClaimAsString("role");
        if (roleClaim == null || roleClaim.isBlank()) {
            throw unauthorized();
        }

        Role role;
        try {
            role = Role.valueOf(roleClaim);
        } catch (IllegalArgumentException ex) {
            throw unauthorized();
        }

        return new AuthenticatedUser(userId, role);
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Authentication required or token is invalid"
        );
    }
}
