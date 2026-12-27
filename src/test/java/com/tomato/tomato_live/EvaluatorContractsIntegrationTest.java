package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.Payment;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.payment.WebhookSignatureVerifier;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.PaymentRepository;
import com.tomato.tomato_live.repository.UserRepository;
import com.tomato.tomato_live.security.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "eval.actors.enabled=true")
class EvaluatorContractsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PaymentProperties paymentProperties;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void evalActorsCreatesUsableJwtActorsWithCapacityAndCoordinates() throws Exception {
        String body = """
                {
                  "riders": 2,
                  "restaurants": 1,
                  "customers": 1,
                  "rider_capacity": 3,
                  "near": { "lat": 28.6279, "lng": 77.3649 }
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.riders.length()").value(2))
                .andExpect(jsonPath("$.restaurants.length()").value(1))
                .andExpect(jsonPath("$.customers.length()").value(1))
                .andExpect(jsonPath("$.riders[0].capacity").value(3))
                .andReturn();

        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        String riderToken = json.get("riders").get(0).get("token").asString();
        String customerToken = json.get("customers").get(0).get("token").asString();
        UUID riderId = UUID.fromString(json.get("riders").get(0).get("id").asString());
        UUID customerId = UUID.fromString(json.get("customers").get(0).get("id").asString());
        UUID restaurantId = UUID.fromString(json.get("restaurants").get(0).get("id").asString());

        // Verify issued JWT works against authenticated endpoint.
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("RIDER"));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CUSTOMER"));

        // Clean up created eval rows only.
        for (JsonNode r : json.get("riders")) {
            UUID id = UUID.fromString(r.get("id").asString());
            jdbcTemplate.update("DELETE FROM rider_profiles WHERE rider_id = ?", id);
            userRepository.deleteById(id);
        }
        userRepository.deleteById(customerId);
        userRepository.deleteById(restaurantId);
        assertTrue(riderId != null);
    }

    @Test
    void supportAskReusesSupportServiceAndReturns503WhenLlmDisabled() throws Exception {
        User customer = new User(
                "ask-" + UUID.randomUUID() + "@tomato.test",
                "unused-hash",
                "Ask User",
                Role.CUSTOMER
        );
        customer = userRepository.saveAndFlush(customer);
        String token = jwtService.generateToken(customer);

        try {
            mockMvc.perform(post("/api/support/ask")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "question": "Where is my order?" }
                                    """))
                    .andExpect(status().isServiceUnavailable());
        } finally {
            userRepository.deleteById(customer.getId());
        }
    }

    @Test
    void evaluatorPaymentWebhookContractVerifiesSignatureAmountAndIdempotency() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = orderRepository.saveAndFlush(
                new Order(customerId, restaurantId, new BigDecimal("499.00"), "Webhook Test Street"));
        Payment payment = paymentRepository.saveAndFlush(new Payment(
                order.getId(),
                customerId,
                "idem-eval-wh-" + UUID.randomUUID(),
                "mock_eval_" + UUID.randomUUID(),
                "MOCK",
                order.getTotal(),
                "INR",
                Instant.now()
        ));

        String eventId = "evt_eval_" + UUID.randomUUID();
        String badAmountEventId = "evt_eval_bad_" + UUID.randomUUID();
        long ts = Instant.now().getEpochSecond();

        try {
            // 1. Mismatched amount rejected with 400.
            String badBody = """
                    {"id":"%s","type":"payment.succeeded","data":{"order_id":"%s","amount":123.00}}
                    """.formatted(badAmountEventId, order.getId()).trim();
            String badSig = WebhookSignatureVerifier.sign(paymentProperties.getWebhookSecret(), ts, badBody);

            mockMvc.perform(post("/api/payments/webhook")
                            .header("X-Signature", badSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(badBody))
                    .andExpect(status().isBadRequest());

            // 2. Valid evaluator payload processed cleanly.
            String okBody = """
                    {"id":"%s","type":"payment.succeeded","data":{"order_id":"%s","amount":499.00}}
                    """.formatted(eventId, order.getId()).trim();
            String okSig = WebhookSignatureVerifier.sign(paymentProperties.getWebhookSecret(), ts, okBody);

            mockMvc.perform(post("/api/payments/webhook")
                            .header("X-Signature", okSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(okBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("processed"))
                    .andExpect(jsonPath("$.id").value(eventId))
                    .andExpect(jsonPath("$.orderPaymentStatus").value("PAID"));

            Order updated = orderRepository.findById(order.getId()).orElseThrow();
            assertEquals(OrderPaymentStatus.PAID, updated.getPaymentStatus());

            // 3. Replay returns duplicate.
            mockMvc.perform(post("/api/payments/webhook")
                            .header("X-Signature", okSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(okBody))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("duplicate"));
        } finally {
            jdbcTemplate.update("DELETE FROM payment_webhook_events WHERE event_id IN (?, ?)", eventId, badAmountEventId);
            paymentRepository.deleteById(payment.getId());
            orderRepository.deleteById(order.getId());
        }
    }

    @Test
    void openApiAndDocsAndCatalogAndAdminMetricsAreAccessibleWithProperAuth() throws Exception {
        mockMvc.perform(get("/api/openapi.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").value("3.1.0"))
                .andExpect(jsonPath("$.paths['/api/orders/{id}']").exists());

        MvcResult docsRes = mockMvc.perform(get("/docs"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(docsRes.getResponse().getContentAsString().contains("Tomato Live API Documentation"));

        MvcResult restRes = mockMvc.perform(get("/api/restaurants"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode restaurants = objectMapper.readTree(restRes.getResponse().getContentAsString());
        assertFalse(restaurants.isEmpty(), "Expected seeded V5 restaurants");

        String firstId = restaurants.get(0).get("id").asString();
        mockMvc.perform(get("/api/restaurants/" + firstId + "/menu"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").isNumber());

        // Admin metrics require ADMIN role.
        User admin = userRepository.saveAndFlush(new User(
                "admin-m-" + UUID.randomUUID() + "@tomato.test", "hash", "Admin", Role.ADMIN));
        User customer = userRepository.saveAndFlush(new User(
                "cust-m-" + UUID.randomUUID() + "@tomato.test", "hash", "Cust", Role.CUSTOMER));
        try {
            mockMvc.perform(get("/api/admin/metrics")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.generateToken(customer)))
                    .andExpect(status().isForbidden());

            mockMvc.perform(get("/api/admin/metrics")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.generateToken(admin)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalRiders").isNumber());

            mockMvc.perform(get("/api/admin/dispatch/jobs")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtService.generateToken(admin)))
                    .andExpect(status().isOk());
        } finally {
            userRepository.deleteById(admin.getId());
            userRepository.deleteById(customer.getId());
        }
    }
}
