package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.CreatePaymentRequest;
import com.tomato.tomato_live.dto.PaymentResponse;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.PaymentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Validated
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse createPayment(
            @RequestHeader("Idempotency-Key")
            @NotBlank(message = "Idempotency-Key header must not be blank")
            @Size(max = 255, message = "Idempotency-Key header must not exceed 255 characters")
            String idempotencyKey,
            @Valid @RequestBody CreatePaymentRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        return paymentService.createPayment(request, idempotencyKey, AuthenticatedUser.fromJwt(jwt));
    }

    @GetMapping("/by-order/{orderId}")
    public PaymentResponse getLatestPaymentByOrder(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal Jwt jwt) {

        return paymentService.getLatestPaymentForOrder(orderId, AuthenticatedUser.fromJwt(jwt))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No payment found for this order"));
    }

    @GetMapping("/{id}")
    public PaymentResponse getPaymentById(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {

        return paymentService.getPaymentById(id, AuthenticatedUser.fromJwt(jwt));
    }

    /**
     * Public webhook endpoint protected by constant-time HMAC-SHA256 verification
     * over the raw HTTP request body and timestamp tolerance check.
     */
    @PostMapping("/webhook")
    public Map<String, Object> handleWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            @RequestBody String rawBody) {

        return paymentService.processWebhook(rawBody, signature);
    }
}
