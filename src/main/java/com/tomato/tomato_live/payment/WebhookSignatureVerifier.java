package com.tomato.tomato_live.payment;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Verifies webhook signatures of format:
 *   X-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256>
 * Signed message: "<t>.<raw request body>"
 */
@Component
public class WebhookSignatureVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private final PaymentProperties properties;

    public WebhookSignatureVerifier(PaymentProperties properties) {
        this.properties = properties;
    }

    public boolean verify(String rawBody, String signatureHeader, Instant now) {
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()) {
            return false;
        }

        String timestampPart = null;
        String v1Part = null;

        String[] components = signatureHeader.split(",");
        for (String component : components) {
            String trimmed = component.trim();
            if (trimmed.startsWith("t=")) {
                timestampPart = trimmed.substring(2);
            } else if (trimmed.startsWith("v1=")) {
                v1Part = trimmed.substring(3);
            }
        }

        if (timestampPart == null || v1Part == null || timestampPart.isEmpty() || v1Part.isEmpty()) {
            return false;
        }

        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampPart);
        } catch (NumberFormatException ex) {
            return false;
        }

        long ageSeconds = Math.abs(now.getEpochSecond() - timestampSeconds);
        if (ageSeconds > properties.getWebhookToleranceSeconds()) {
            return false;
        }

        byte[] providedSignature;
        try {
            providedSignature = HexFormat.of().parseHex(v1Part.toLowerCase());
        } catch (IllegalArgumentException ex) {
            return false;
        }

        byte[] expectedSignature = computeHmac(properties.getWebhookSecret(), timestampPart + "." + rawBody);
        return MessageDigest.isEqual(expectedSignature, providedSignature);
    }

    public static String sign(String secret, long unixSeconds, String rawBody) {
        byte[] sig = computeHmac(secret, unixSeconds + "." + rawBody);
        return "t=" + unixSeconds + ",v1=" + HexFormat.of().formatHex(sig);
    }

    public static String sha256Hex(String rawBody) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(rawBody.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private static byte[] computeHmac(String secret, String message) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", ex);
        }
    }
}
