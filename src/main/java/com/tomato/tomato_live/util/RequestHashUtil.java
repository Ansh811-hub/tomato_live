
package com.tomato.tomato_live.util;

import com.tomato.tomato_live.dto.CreateOrderRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

public class RequestHashUtil {

    public static String generateHash(CreateOrderRequest request) {
        return generateHash(request.getCustomerId(), request);
    }

    public static String generateHash(UUID customerId, CreateOrderRequest request) {

        String requestData =
                customerId + "|" +
                        request.getRestaurantId() + "|" +
                        request.getTotal().stripTrailingZeros().toPlainString() + "|" +
                        request.getDeliveryAddress();

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hashBytes = digest.digest(
                    requestData.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hashBytes);

        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}


// What this does:
//- Takes the four client-supplied order fields.
//- Converts them into a consistent string.
//- Generates a SHA-256 fingerprint.
//- Returns a 64-character hexadecimal hash.
//For example, changing the total from 699.00 to 999.00 produces a different fingerprint.