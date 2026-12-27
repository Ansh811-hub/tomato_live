package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.PaymentResponse;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.payment.WebhookSignatureVerifier;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.PaymentService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Development/demo-only helper that signs and delivers a legitimate HMAC webhook
 * server-side so the browser never handles the private PAYMENT_WEBHOOK_SECRET.
 * Disabled by default unless PAYMENT_MOCK_COMPLETE_ENABLED=true.
 */
@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = "payment.mock-complete.enabled", havingValue = "true")
@RequestMapping("/api/payments")
public class MockPaymentConfirmController {

    private final PaymentService paymentService;
    private final PaymentProperties paymentProperties;

    public MockPaymentConfirmController(
            PaymentService paymentService,
            PaymentProperties paymentProperties) {
        this.paymentService = paymentService;
        this.paymentProperties = paymentProperties;
    }

    @PostMapping("/{id}/mock-complete")
    public Map<String, Object> mockCompletePayment(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {
        AuthenticatedUser actor = AuthenticatedUser.fromJwt(jwt);
        if (actor.role() != Role.CUSTOMER && actor.role() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the owning customer or admin can complete a mock payment");
        }

        // Ownership enforced by PaymentService.getPaymentById().
        PaymentResponse payment = paymentService.getPaymentById(id, actor);

        String eventId = "evt_mock_" + UUID.randomUUID();
        String rawBody = """
                {"id":"%s","type":"payment.succeeded","data":{"order_id":"%s","amount":%s}}
                """.formatted(eventId, payment.orderId(), payment.amount().toPlainString()).trim();
        long ts = Instant.now().getEpochSecond();
        String signature = WebhookSignatureVerifier.sign(paymentProperties.getWebhookSecret(), ts, rawBody);

        return paymentService.processWebhook(rawBody, signature);
    }
}
