package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrderAuthorizationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private JwtService jwtService;

    @Test
    void unauthenticatedRequestsToOrderEndpointsShouldReturn401() throws Exception {
        UUID orderId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", "unauth-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(UUID.randomUUID(), UUID.randomUUID())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(get("/api/orders/{id}", orderId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mockMvc.perform(post("/api/orders/{id}/status", orderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.ACCEPTED)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void customerShouldCreateOrderWithMatchingCustomerId() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String token = tokenFor(customerId, Role.CUSTOMER);
        String key = "authz-" + UUID.randomUUID();

        String body = createOrderJson(customerId, restaurantId);

        MvcResult first = mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerId.toString()))
                .andExpect(jsonPath("$.restaurantId").value(restaurantId.toString()))
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andReturn();

        String createdId = objectMapper.readTree(first.getResponse().getContentAsString())
                .get("id").asString();

        // Same customer replaying the same idempotency key gets the same order.
        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(createdId));
    }

    @Test
    void customerSpoofingAnotherCustomerIdShouldReturn403() throws Exception {
        UUID authenticatedCustomer = UUID.randomUUID();
        UUID victimCustomer = UUID.randomUUID();
        String token = tokenFor(authenticatedCustomer, Role.CUSTOMER);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .header("Idempotency-Key", "spoof-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(victimCustomer, UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"RESTAURANT", "RIDER", "ADMIN"})
    void nonCustomerRolesCannotCreateOrders(Role role) throws Exception {
        UUID actorId = UUID.randomUUID();
        String token = tokenFor(actorId, role);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .header("Idempotency-Key", "role-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(actorId, UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"));
    }

    @Test
    void crossCustomerIdempotencyReplayShouldReturn403WithoutLeakingOrder() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String sharedKey = "shared-" + UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerA, Role.CUSTOMER)))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(customerA, restaurantId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customerA.toString()));

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerB, Role.CUSTOMER)))
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(customerB, restaurantId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.customerId").doesNotExist());
    }

    @Test
    void readOrderOwnershipShouldBeEnforcedForAllRoles() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID otherRestaurantId = UUID.randomUUID();
        UUID assignedRiderId = UUID.randomUUID();
        UUID otherRiderId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        Order unassignedOrder = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);
        Order assignedOrder = persistOrder(customerId, restaurantId, assignedRiderId, OrderStatus.READY);

        // CUSTOMER
        mockMvc.perform(get("/api/orders/{id}", unassignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(unassignedOrder.getId().toString()));

        mockMvc.perform(get("/api/orders/{id}", unassignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomerId, Role.CUSTOMER))))
                .andExpect(status().isForbidden());

        // RESTAURANT
        mockMvc.perform(get("/api/orders/{id}", unassignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/orders/{id}", unassignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherRestaurantId, Role.RESTAURANT))))
                .andExpect(status().isForbidden());

        // RIDER (unassigned vs assigned vs other rider)
        mockMvc.perform(get("/api/orders/{id}", unassignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(assignedRiderId, Role.RIDER))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/{id}", assignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(assignedRiderId, Role.RIDER))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/orders/{id}", assignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherRiderId, Role.RIDER))))
                .andExpect(status().isForbidden());

        // ADMIN
        mockMvc.perform(get("/api/orders/{id}", assignedOrder.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(adminId, Role.ADMIN))))
                .andExpect(status().isOk());

        // Non-existent order
        mockMvc.perform(get("/api/orders/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(adminId, Role.ADMIN))))
                .andExpect(status().isNotFound());
    }

    @Test
    void customerStatusTransitionRulesShouldBeEnforced() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();

        Order placed = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);
        Order ready = persistOrder(customerId, restaurantId, null, OrderStatus.READY);

        // Other customer cannot cancel
        mockMvc.perform(post("/api/orders/{id}/status", placed.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.CANCELLED)))
                .andExpect(status().isForbidden());

        // Other customer requesting invalid transition gets 403, not 409 (no state leak)
        mockMvc.perform(post("/api/orders/{id}/status", placed.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.DELIVERED)))
                .andExpect(status().isForbidden());

        // Owner cannot move to ACCEPTED
        mockMvc.perform(post("/api/orders/{id}/status", placed.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.ACCEPTED)))
                .andExpect(status().isForbidden());

        // Owner can cancel PLACED order
        mockMvc.perform(post("/api/orders/{id}/status", placed.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.CANCELLED)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Owner cancelling READY order is rejected by state machine (409)
        mockMvc.perform(post("/api/orders/{id}/status", ready.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.CANCELLED)))
                .andExpect(status().isConflict());
    }

    @Test
    void restaurantStatusTransitionRulesShouldBeEnforced() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID otherRestaurantId = UUID.randomUUID();

        Order order = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);
        Order cancellable = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);

        // Other restaurant cannot update (403 even for invalid transition)
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherRestaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.DELIVERED)))
                .andExpect(status().isForbidden());

        // Invalid transition for owning restaurant returns 409
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.READY)))
                .andExpect(status().isConflict());

        // Valid PLACED -> ACCEPTED -> READY
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.ACCEPTED)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.READY)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"));

        // Restaurant cannot move to PICKED_UP (403)
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.PICKED_UP)))
                .andExpect(status().isForbidden());

        // Restaurant can cancel own PLACED order
        mockMvc.perform(post("/api/orders/{id}/status", cancellable.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantId, Role.RESTAURANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.CANCELLED)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void riderStatusTransitionRulesShouldBeEnforced() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID otherRiderId = UUID.randomUUID();

        Order unassigned = persistOrder(customerId, restaurantId, null, OrderStatus.READY);
        Order assignedReady = persistOrder(customerId, restaurantId, riderId, OrderStatus.READY);
        Order assignedPlaced = persistOrder(customerId, restaurantId, riderId, OrderStatus.PLACED);

        // Unassigned rider cannot pick up
        mockMvc.perform(post("/api/orders/{id}/status", unassigned.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.PICKED_UP)))
                .andExpect(status().isForbidden());

        // Differently assigned rider cannot update
        mockMvc.perform(post("/api/orders/{id}/status", assignedReady.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherRiderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.PICKED_UP)))
                .andExpect(status().isForbidden());

        // Assigned rider cannot accept or cancel
        mockMvc.perform(post("/api/orders/{id}/status", assignedPlaced.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.ACCEPTED)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/orders/{id}/status", assignedPlaced.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.CANCELLED)))
                .andExpect(status().isForbidden());

        // Assigned rider requesting invalid transition PLACED -> PICKED_UP gets 409
        mockMvc.perform(post("/api/orders/{id}/status", assignedPlaced.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.PICKED_UP)))
                .andExpect(status().isConflict());

        // Assigned rider valid READY -> PICKED_UP -> DELIVERED
        mockMvc.perform(post("/api/orders/{id}/status", assignedReady.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.PICKED_UP)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PICKED_UP"));

        mockMvc.perform(post("/api/orders/{id}/status", assignedReady.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.DELIVERED)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"));
    }

    @Test
    void adminTransitionsAndMissingStatusValidationShouldWork() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        String adminToken = tokenFor(adminId, Role.ADMIN);

        Order order = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);

        // Missing/null status returns 400 Bad Request
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.messages.status").exists());

        // Admin cannot skip PLACED -> DELIVERED (409)
        mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusJson(OrderStatus.DELIVERED)))
                .andExpect(status().isConflict());

        // Admin can walk full valid lifecycle
        for (OrderStatus next : new OrderStatus[]{
                OrderStatus.ACCEPTED,
                OrderStatus.READY,
                OrderStatus.PICKED_UP,
                OrderStatus.DELIVERED
        }) {
            mockMvc.perform(post("/api/orders/{id}/status", order.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(statusJson(next)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(next.name()));
        }
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, UUID riderId, OrderStatus status) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("499.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        return orderRepository.saveAndFlush(order);
    }

    private String createOrderJson(UUID customerId, UUID restaurantId) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "restaurantId", restaurantId,
                "total", "499.00",
                "deliveryAddress", "Sector 62, Noida"
        ));
    }

    private String statusJson(OrderStatus status) throws Exception {
        return objectMapper.writeValueAsString(Map.of("status", status.name()));
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("u-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
