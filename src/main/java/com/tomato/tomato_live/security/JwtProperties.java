package com.tomato.tomato_live.security;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Base64;

@ConfigurationProperties(prefix = "security.jwt")
@Validated
public class JwtProperties {

    private static final int MIN_SECRET_BYTES = 32;

    /**
     * Base64-encoded HMAC-SHA256 signing key (at least 32 decoded bytes / 256 bits).
     * Supplied via the JWT_SECRET environment variable; never hardcode in source.
     */
    @NotBlank(message = "security.jwt.secret must be configured")
    private String secret;

    @NotBlank(message = "security.jwt.issuer must be configured")
    private String issuer;

    @Positive(message = "security.jwt.expiration-seconds must be positive")
    private long expirationSeconds;

    @AssertTrue(message = "security.jwt.secret must be valid Base64 decoding to at least 32 bytes (256 bits)")
    public boolean isSecretLengthValid() {
        if (secret == null || secret.isBlank()) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(secret).length >= MIN_SECRET_BYTES;
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    public void setExpirationSeconds(long expirationSeconds) {
        this.expirationSeconds = expirationSeconds;
    }
}
