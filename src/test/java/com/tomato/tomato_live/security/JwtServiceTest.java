package com.tomato.tomato_live.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.tomato.tomato_live.entity.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class JwtServiceTest {

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtProperties jwtProperties;

    @Test
    void generatedTokenShouldDecodeWithExpectedClaims() {
        UUID userId = UUID.randomUUID();
        String email = "customer@tomato.local";
        Role role = Role.CUSTOMER;

        CustomUserDetails userDetails = userDetails(userId, email, role, true);

        String token = jwtService.generateToken(userDetails);
        Jwt decoded = jwtDecoder.decode(token);

        assertEquals(userId.toString(), decoded.getSubject());
        assertEquals(jwtProperties.getIssuer(), decoded.getClaimAsString("iss"));
        assertEquals(email, decoded.getClaimAsString("email"));
        assertEquals(role.name(), decoded.getClaimAsString("role"));
        assertNotNull(decoded.getIssuedAt());
        assertNotNull(decoded.getExpiresAt());
        assertEquals(
                jwtProperties.getExpirationSeconds(),
                decoded.getExpiresAt().getEpochSecond() - decoded.getIssuedAt().getEpochSecond()
        );
    }

    @Test
    void expiredTokenShouldBeRejected() {
        Instant issuedAt = Instant.now().minusSeconds(600);
        Instant expiresAt = Instant.now().minusSeconds(180);

        String token = encodeToken(jwtEncoder, jwtProperties.getIssuer(), issuedAt, expiresAt);

        assertThrows(JwtValidationException.class, () -> jwtDecoder.decode(token));
    }

    @Test
    void tokenSignedWithDifferentKeyShouldBeRejected() {
        byte[] wrongKeyBytes = "different-secret-key-for-negative-test-32bytes"
                .getBytes(StandardCharsets.UTF_8);
        SecretKey wrongKey = new SecretKeySpec(wrongKeyBytes, "HmacSHA256");
        JwtEncoder wrongEncoder = new NimbusJwtEncoder(new ImmutableSecret<>(wrongKey));

        Instant now = Instant.now();
        String token = encodeToken(wrongEncoder, jwtProperties.getIssuer(), now, now.plusSeconds(300));

        assertThrows(JwtException.class, () -> jwtDecoder.decode(token));
    }

    @Test
    void tokenWithWrongIssuerShouldBeRejected() {
        Instant now = Instant.now();
        String token = encodeToken(jwtEncoder, "untrusted-issuer", now, now.plusSeconds(300));

        JwtValidationException ex = assertThrows(
                JwtValidationException.class,
                () -> jwtDecoder.decode(token)
        );
        assertTrue(ex.getMessage().toLowerCase().contains("iss"));
    }

    @Test
    void malformedTokenShouldBeRejected() {
        assertThrows(JwtException.class, () -> jwtDecoder.decode("not.a.valid.jwt"));
        assertThrows(JwtException.class, () -> jwtDecoder.decode("totally-malformed"));
    }

    private String encodeToken(
            JwtEncoder encoder,
            String issuer,
            Instant issuedAt,
            Instant expiresAt) {

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(UUID.randomUUID().toString())
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("email", "test@tomato.local")
                .claim("role", Role.CUSTOMER.name())
                .build();

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private CustomUserDetails userDetails(UUID id, String email, Role role, boolean enabled) {
        var user = new com.tomato.tomato_live.entity.User(email, "$2a$10$hashplaceholder", "Test User", role);
        user.setEnabled(enabled);
        try {
            var idField = com.tomato.tomato_live.entity.User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(user, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to assign test user ID", ex);
        }
        // Confirm test secret is valid Base64 with sufficient entropy for HS256.
        assertTrue(Base64.getDecoder().decode(jwtProperties.getSecret()).length >= 32);
        return new CustomUserDetails(user);
    }
}
