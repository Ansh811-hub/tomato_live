package com.tomato.tomato_live.security;

import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

@Service
public class JwtService {

    private final JwtEncoder jwtEncoder;
    private final JwtProperties jwtProperties;

    public JwtService(JwtEncoder jwtEncoder, JwtProperties jwtProperties) {
        this.jwtEncoder = jwtEncoder;
        this.jwtProperties = jwtProperties;
    }

    public String generateToken(User user) {
        return buildToken(user.getId(), user.getEmail(), user.getRole());
    }

    public String generateToken(CustomUserDetails userDetails) {
        return buildToken(userDetails.getId(), userDetails.getEmail(), userDetails.getRole());
    }

    public long getExpirationSeconds() {
        return jwtProperties.getExpirationSeconds();
    }

    private String buildToken(UUID userId, String email, Role role) {
        if (userId == null) {
            throw new IllegalArgumentException("User ID is required to generate a JWT");
        }

        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(jwtProperties.getExpirationSeconds());

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(jwtProperties.getIssuer())
                .subject(userId.toString())
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim("email", email)
                .claim("role", role.name())
                .build();

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();

        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
