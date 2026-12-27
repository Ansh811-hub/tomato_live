package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.repository.UserRepository;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.service.DispatchService;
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

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end verification of user journeys A through G against real PostgreSQL and Redis.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "payment.mock-complete.enabled=true",
        "rider.location.key-prefix=e2e:${random.uuid}:"
})
class EndToEndJourneysIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void completeOrderPaymentDispatchDeliveryTrackingAndSupportJourneys() throws Exception {
        String email = "e2e-cust-" + UUID.randomUUID() + "@tomato.test";
        User restaurant = userRepository.saveAndFlush(new User(
                "e2e-rest-" + UUID.randomUUID() + "@tomato.test", "unused", "E2E Rest", Role.RESTAURANT));
        User rider = userRepository.saveAndFlush(new User(
                "e2e-rider-" + UUID.randomUUID() + "@tomato.test", "unused", "E2E Rider", Role.RIDER));
        riderProfileRepository.saveAndFlush(new RiderProfile(rider.getId(), 2));
        riderLocationStore.updateLocation(rider.getId(), 28.6285, 77.3652, true);

        String restToken = jwtService.generateToken(restaurant);
        String riderToken = jwtService.generateToken(rider);
        UUID customerId = null;
        UUID orderId = null;
        UUID paymentId = null;
        String eventId = null;

        try {
            // A. Customer registers, browses restaurants & menu, creates order with Idempotency-Key.
            MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"email":"%s","password":"StrongPassword123!","fullName":"E2E Customer"}
                                    """.formatted(email)))
                    .andExpect(status().isCreated())
                    .andReturn();
            JsonNode regJson = objectMapper.readTree(regRes.getResponse().getContentAsString());
            String customerToken = regJson.get("accessToken").asString();
            customerId = UUID.fromString(regJson.get("userId").asString());

            MvcResult catalogRes = mockMvc.perform(get("/api/restaurants"))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode restaurants = objectMapper.readTree(catalogRes.getResponse().getContentAsString());
            assertFalse(restaurants.isEmpty());
            String catalogRestId = restaurants.get(0).get("id").asString();
            mockMvc.perform(get("/api/restaurants/" + catalogRestId + "/menu"))
                    .andExpect(status().isOk());

            MvcResult orderRes = mockMvc.perform(post("/api/orders")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                            .header("Idempotency-Key", "e2e-order-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "customerId": "%s",
                                      "restaurantId": "%s",
                                      "total": 399.00,
                                      "deliveryAddress": "Sector 62, Noida",
                                      "pickupLatitude": 28.6279,
                                      "pickupLongitude": 77.3649
                                    }
                                    """.formatted(customerId, restaurant.getId())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PLACED"))
                    .andReturn();
            orderId = UUID.fromString(objectMapper.readTree(orderRes.getResponse().getContentAsString()).get("id").asString());

            // B. Payment intent + legitimate server-side mock webhook completion.
            MvcResult payRes = mockMvc.perform(post("/api/payments")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                            .header("Idempotency-Key", "e2e-pay-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"orderId":"%s","currency":"INR"}
                                    """.formatted(orderId)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.status").value("PENDING"))
                    .andReturn();
            paymentId = UUID.fromString(objectMapper.readTree(payRes.getResponse().getContentAsString()).get("id").asString());

            MvcResult confirmRes = mockMvc.perform(post("/api/payments/" + paymentId + "/mock-complete")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.orderPaymentStatus").value("PAID"))
                    .andReturn();
            eventId = objectMapper.readTree(confirmRes.getResponse().getContentAsString()).get("id").asString();

            // C. Restaurant sees order, accepts it, marks READY.
            mockMvc.perform(post("/api/orders/" + orderId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + restToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status":"ACCEPTED"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ACCEPTED"));

            mockMvc.perform(post("/api/orders/" + orderId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + restToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status":"READY"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("READY"));

            // D. Dispatch worker offers order to nearby eligible rider.
            int processed = dispatchService.processPendingDispatchJobs(Instant.now());
            assertNotNull(processed);

            MvcResult offersRes = mockMvc.perform(get("/api/riders/" + rider.getId() + "/offers")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode offers = objectMapper.readTree(offersRes.getResponse().getContentAsString());
            assertFalse(offers.isEmpty(), "Expected dispatch worker to create a rider offer");
            String offerId = offers.get(0).get("id").asString();

            // E. Rider accepts, picks up, delivers.
            mockMvc.perform(post("/api/riders/" + rider.getId() + "/offers/" + offerId + "/accept")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ACCEPTED"));

            // F. Customer sees live status, rider ID, and location snapshot before delivery completes.
            mockMvc.perform(get("/api/orders/" + orderId + "/tracking")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                    .andExpect(jsonPath("$.assignedRiderId").value(rider.getId().toString()))
                    .andExpect(jsonPath("$.riderOnline").value(true));

            mockMvc.perform(post("/api/orders/" + orderId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status":"PICKED_UP"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PICKED_UP"));

            mockMvc.perform(post("/api/orders/" + orderId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + riderToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status":"DELIVERED"}
                                    """))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("DELIVERED"));

            // G. Customer calls AI support endpoint referencing the actual order (503 while LLM_ENABLED=false).
            mockMvc.perform(post("/api/support/ask")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + customerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"question":"What is the status of my order?","orderId":"%s"}
                                    """.formatted(orderId)))
                    .andExpect(status().isServiceUnavailable());
        } finally {
            if (eventId != null) {
                jdbcTemplate.update("DELETE FROM payment_webhook_events WHERE event_id = ?", eventId);
            }
            if (orderId != null) {
                jdbcTemplate.update("DELETE FROM rider_offers WHERE order_id = ?", orderId);
                jdbcTemplate.update("DELETE FROM dispatch_jobs WHERE order_id = ?", orderId);
                jdbcTemplate.update("DELETE FROM payments WHERE order_id = ?", orderId);
                jdbcTemplate.update("DELETE FROM idempotency_records WHERE order_id = ?", orderId);
                jdbcTemplate.update("DELETE FROM orders WHERE id = ?", orderId);
            }
            jdbcTemplate.update("DELETE FROM rider_profiles WHERE rider_id = ?", rider.getId());
            if (customerId != null) {
                userRepository.deleteById(customerId);
            }
            userRepository.deleteById(restaurant.getId());
            userRepository.deleteById(rider.getId());
        }
    }
}
