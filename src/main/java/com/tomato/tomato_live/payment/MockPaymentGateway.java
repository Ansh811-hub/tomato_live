package com.tomato.tomato_live.payment;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Mock payment gateway for local development and automated testing.
 * No real monetary charges are executed.
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    private static final String PROVIDER_NAME = "MOCK_GATEWAY";

    @Override
    public PaymentIntentResult createPaymentIntent(
            UUID orderId,
            BigDecimal amount,
            String currency,
            String idempotencyKey) {
        return new PaymentIntentResult(PROVIDER_NAME, "mock_pi_" + UUID.randomUUID());
    }
}
