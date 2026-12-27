package com.tomato.tomato_live.payment;

import java.math.BigDecimal;
import java.util.UUID;

public interface PaymentGateway {

    PaymentIntentResult createPaymentIntent(UUID orderId, BigDecimal amount, String currency, String idempotencyKey);

    record PaymentIntentResult(String provider, String providerReference) {
    }
}
