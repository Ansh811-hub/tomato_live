package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Payment;
import com.tomato.tomato_live.entity.PaymentStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.payment.WebhookSignatureVerifier;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.PaymentRepository;
import com.tomato.tomato_live.repository.PaymentWebhookEventRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderService orderService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private PaymentWebhookEventRepository webhookEventRepository;

    @Autowired
    private DispatchJobRepository dispatchJobRepository;

    @Autowired
    private PaymentProperties paymentProperties;

    private final List<UUID> createdOrderIds = new ArrayList<>();
    private final List<UUID> createdPaymentIds = new ArrayList<>();
    private final List<String> createdEventIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (String eventId : createdEventIds) {
            webhookEventRepository.findByEventId(eventId).ifPresent(webhookEventRepository::delete);
        }
        createdEventIds.clear();

        for (UUID paymentId : createdPaymentIds) {
            if (paymentRepository.existsById(paymentId)) {
                paymentRepository.deleteById(paymentId);
            }
        }
        createdPaymentIds.clear();

        for (UUID orderId : createdOrderIds) {
            dispatchJobRepository.findByOrderId(orderId).ifPresent(dispatchJobRepository::delete);
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();
    }

    @Test
    void paymentCreationEnforcesOwnershipUsesOrderAmountAndIsIdempotent() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomer = UUID.randomUUID();
        Order order = persistOrder(customerId, UUID.randomUUID(), OrderStatus.PLACED, new BigDecimal("749.50"));

        String key = "pay-" + UUID.randomUUID();
        String payload = objectMapper.writeValueAsString(Map.of("orderId", order.getId()));

        // Another customer cannot pay for this order -> 403
        mockMvc.perform(post("/api/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomer, Role.CUSTOMER)))
                        .header("Idempotency-Key", "other-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        // Owner creates payment -> 201, amount matches order total, status PENDING
        MvcResult first = mockMvc.perform(post("/api/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderId").value(order.getId().toString()))
                .andExpect(jsonPath("$.amount").value(749.50))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        JsonNode json = objectMapper.readTree(first.getResponse().getContentAsString());
        UUID paymentId = UUID.fromString(json.get("id").asString());
        createdPaymentIds.add(paymentId);

        // Idempotent replay returns same payment ID
        mockMvc.perform(post("/api/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(paymentId.toString()));

        // Another customer cannot GET payment -> 403
        mockMvc.perform(get("/api/payments/{id}", paymentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomer, Role.CUSTOMER))))
                .andExpect(status().isForbidden());

        // Owner can GET payment -> 200
        mockMvc.perform(get("/api/payments/{id}", paymentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(paymentId.toString()));
    }

    @Test
    void webhookRejectsInvalidTamperedStaleAndMalformedSignatures() throws Exception {
        String rawBody = "{\"eventId\":\"evt_bad\",\"eventType\":\"payment.succeeded\",\"providerReference\":\"mock_pi_x\"}";
        long now = Instant.now().getEpochSecond();

        // Missing header
        mockMvc.perform(post("/api/payments/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isUnauthorized());

        // Wrong secret
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", WebhookSignatureVerifier.sign("wrong_secret", now, rawBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isUnauthorized());

        // Tampered raw body
        String validSig = WebhookSignatureVerifier.sign(paymentProperties.getWebhookSecret(), now, rawBody);
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody + " "))
                .andExpect(status().isUnauthorized());

        // Stale timestamp (> 300s)
        long staleTs = now - 600;
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", WebhookSignatureVerifier.sign(paymentProperties.getWebhookSecret(), staleTs, rawBody))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isUnauthorized());

        // Malformed header
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "not-a-valid-header")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unpaidReadyOrderCannotDispatchUntilVerifiedPaymentWebhookSucceedsExactlyOnce() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, OrderStatus.ACCEPTED, new BigDecimal("599.00"));

        // Create payment (PENDING)
        Payment payment = createPaymentViaApi(customerId, order.getId());

        // Restaurant marks order READY while still unpaid -> NO dispatch job created!
        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.READY,
                new AuthenticatedUser(restaurantId, Role.RESTAURANT)
        );
        assertFalse(dispatchJobRepository.existsByOrderId(order.getId()));

        // Send valid payment.succeeded webhook concurrently (2 threads, same eventId)
        String eventId = "evt_succ_" + UUID.randomUUID();
        createdEventIds.add(eventId);
        String rawBody = objectMapper.writeValueAsString(Map.of(
                "eventId", eventId,
                "eventType", "payment.succeeded",
                "providerReference", payment.getProviderReference()
        ));
        String signature = WebhookSignatureVerifier.sign(
                paymentProperties.getWebhookSecret(),
                Instant.now().getEpochSecond(),
                rawBody
        );

        List<Integer> statuses = runConcurrently(List.<Callable<Integer>>of(
                () -> postWebhook(rawBody, signature),
                () -> postWebhook(rawBody, signature)
        ));
        assertEquals(List.of(200, 200), statuses);

        // Payment SUCCEEDED, order PAID, and EXACTLY ONE dispatch job created!
        assertEquals(PaymentStatus.SUCCEEDED, paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(OrderPaymentStatus.PAID, orderRepository.findById(order.getId()).orElseThrow().getPaymentStatus());
        assertTrue(dispatchJobRepository.existsByOrderId(order.getId()));

        // A second distinct eventId for payment.succeeded must remain a safe no-op.
        String secondEventId = "evt_succ2_" + UUID.randomUUID();
        createdEventIds.add(secondEventId);
        String secondBody = objectMapper.writeValueAsString(Map.of(
                "eventId", secondEventId,
                "eventType", "payment.succeeded",
                "providerReference", payment.getProviderReference()
        ));
        String secondSig = WebhookSignatureVerifier.sign(
                paymentProperties.getWebhookSecret(),
                Instant.now().getEpochSecond(),
                secondBody
        );
        assertEquals(200, postWebhook(secondBody, secondSig));
        assertEquals(PaymentStatus.SUCCEEDED, paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
    }

    @Test
    void failedPaymentMustNotTriggerDispatch() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, OrderStatus.ACCEPTED, new BigDecimal("299.00"));
        Payment payment = createPaymentViaApi(customerId, order.getId());

        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.READY,
                new AuthenticatedUser(restaurantId, Role.RESTAURANT)
        );

        String eventId = "evt_fail_" + UUID.randomUUID();
        createdEventIds.add(eventId);
        String rawBody = objectMapper.writeValueAsString(Map.of(
                "eventId", eventId,
                "eventType", "payment.failed",
                "providerReference", payment.getProviderReference(),
                "reason", "Insufficient funds"
        ));
        String sig = WebhookSignatureVerifier.sign(
                paymentProperties.getWebhookSecret(),
                Instant.now().getEpochSecond(),
                rawBody
        );

        assertEquals(200, postWebhook(rawBody, sig));
        assertEquals(PaymentStatus.FAILED, paymentRepository.findById(payment.getId()).orElseThrow().getStatus());
        assertEquals(OrderPaymentStatus.FAILED, orderRepository.findById(order.getId()).orElseThrow().getPaymentStatus());
        assertFalse(dispatchJobRepository.existsByOrderId(order.getId()));
    }

    private int postWebhook(String rawBody, String signature) throws Exception {
        return mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private Payment createPaymentViaApi(UUID customerId, UUID orderId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/payments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .header("Idempotency-Key", "pay-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("orderId", orderId))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID id = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString());
        createdPaymentIds.add(id);
        return paymentRepository.findById(id).orElseThrow();
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, OrderStatus status, BigDecimal total) {
        Order order = new Order(customerId, restaurantId, total, "Sector 62, Noida");
        order.setStatus(status);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }

    private <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return task.call();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> f : futures) {
                results.add(f.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("m6-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
        try {
            var idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(user, userId);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to set test user ID", ex);
        }
        return jwtService.generateToken(user);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
