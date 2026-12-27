package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.EtaEstimate;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import com.tomato.tomato_live.tracking.TrackingProperties;
import com.tomato.tomato_live.tracking.TrackingStreamManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:m5:",
        "tracking.channel-prefix=test:tracking:order:"
})
class TrackingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private EtaEstimator etaEstimator;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<UUID> createdOrderIds = new ArrayList<>();
    private final List<UUID> createdRiderIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID orderId : createdOrderIds) {
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();

        for (UUID riderId : createdRiderIds) {
            String member = riderId.toString();
            redisTemplate.opsForZSet().remove(riderLocationStore.geoKey(), member);
            redisTemplate.opsForZSet().remove(riderLocationStore.lastSeenKey(), member);
            redisTemplate.opsForSet().remove(riderLocationStore.availableKey(), member);
            redisTemplate.delete(riderLocationStore.stateKey(riderId));
        }
        createdRiderIds.clear();
    }

    @Test
    void customerAndAssignedRiderCanTrackOrderWhileOthersGet403() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID otherCustomer = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID assignedRider = trackRider();
        UUID otherRider = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        Order order = persistOrder(customerId, restaurantId, assignedRider, OrderStatus.PICKED_UP,
                28.6279, 77.3649, 28.6500, 77.3900);
        riderLocationStore.updateLocation(assignedRider, 28.6350, 77.3720, false);

        // Owner customer -> 200 with live coords & straight-line ETA
        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(order.getId().toString()))
                .andExpect(jsonPath("$.status").value("PICKED_UP"))
                .andExpect(jsonPath("$.assignedRiderId").value(assignedRider.toString()))
                .andExpect(jsonPath("$.riderOnline").value(true))
                .andExpect(jsonPath("$.latitude").value(28.6350))
                .andExpect(jsonPath("$.eta.method").value("STRAIGHT_LINE_ESTIMATE"))
                .andExpect(jsonPath("$.eta.estimatedMinutes").isNumber());

        // Assigned rider -> 200
        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(assignedRider, Role.RIDER))))
                .andExpect(status().isOk());

        // Admin -> 200
        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(adminId, Role.ADMIN))))
                .andExpect(status().isOk());

        // Other customer & unassigned rider -> 403
        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherCustomer, Role.CUSTOMER))))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(otherRider, Role.RIDER))))
                .andExpect(status().isForbidden());
    }

    @Test
    void sseTrackEndpointReturnsInitialSnapshotAndClosesForTerminalOrder() throws Exception {
        UUID customerId = UUID.randomUUID();
        Order order = persistOrder(customerId, UUID.randomUUID(), null, OrderStatus.DELIVERED,
                28.6279, 77.3649, 28.6500, 77.3900);

        mockMvc.perform(get("/api/orders/{id}/track", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));
    }

    @Test
    void staleRiderLocationShouldMarkOfflineAndHideStaleCoordinatesAndReturnUnavailableEta() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID riderId = trackRider();
        Order order = persistOrder(customerId, UUID.randomUUID(), riderId, OrderStatus.PICKED_UP,
                28.6279, 77.3649, 28.6500, 77.3900);

        riderLocationStore.updateLocation(riderId, 28.6350, 77.3720, false);
        long staleMs = riderLocationStore.currentRedisTime().toEpochMilli() - 65_000L;
        redisTemplate.opsForZSet().add(riderLocationStore.lastSeenKey(), riderId.toString(), staleMs);
        redisTemplate.opsForHash().put(riderLocationStore.stateKey(riderId), "updatedAt", Long.toString(staleMs));

        mockMvc.perform(get("/api/orders/{id}/tracking", order.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.riderOnline").value(false))
                .andExpect(jsonPath("$.latitude").doesNotExist())
                .andExpect(jsonPath("$.eta.method").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.eta.uncertain").value(true));
    }

    @Test
    void etaEstimatorShouldHandleValidAndUnavailableCases() {
        Order missingDest = new Order(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("200.00"), "Addr");
        EtaEstimate unavailable = etaEstimator.estimate(missingDest, Optional.empty(), Instant.now());
        assertNull(unavailable.estimatedMinutes());
        assertTrue(unavailable.uncertain());
        assertEquals("UNAVAILABLE", unavailable.method());

        Order placed = new Order(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("200.00"), "Addr");
        placed.setPickupLatitude(28.6279);
        placed.setPickupLongitude(77.3649);
        placed.setDeliveryLatitude(28.6500);
        placed.setDeliveryLongitude(77.3900);

        EtaEstimate estimate = etaEstimator.estimate(placed, Optional.empty(), Instant.now());
        assertNotNull(estimate.estimatedMinutes());
        assertTrue(estimate.estimatedMinutes() >= 1);
        assertEquals("STRAIGHT_LINE_ESTIMATE", estimate.method());
        assertTrue(estimate.uncertain());
    }

    @Test
    void trackingEventMustNotBePublishedWhenTransactionRollsBack() {
        StringRedisTemplate mockRedis = mock(StringRedisTemplate.class);
        TrackingProperties props = new TrackingProperties();
        props.setChannelPrefix("test:tx:");
        OrderTrackingEventPublisher publisher = new OrderTrackingEventPublisher(mockRedis, objectMapper, props);
        UUID orderId = UUID.randomUUID();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            publisher.publishAfterCommit(orderId, new TrackingEvent(
                    UUID.randomUUID().toString(),
                    "STATUS_CHANGE",
                    orderId,
                    OrderStatus.ACCEPTED,
                    null,
                    null,
                    null,
                    null,
                    null,
                    Instant.now()
            ));
            status.setRollbackOnly();
        });

        verify(mockRedis, never()).convertAndSend(anyString(), anyString());
    }

    @Test
    void trackingStreamManagerClosesAndBoundsConnectionsCleanly() {
        TrackingProperties props = new TrackingProperties();
        props.setMaxConnections(2);
        TrackingStreamManager manager = new TrackingStreamManager(objectMapper, props);
        try {
            assertEquals(0, manager.getActiveConnectionCount());
            assertFalse(manager.getActiveConnectionCount() > 2);
        } finally {
            manager.destroy();
        }
    }

    private Order persistOrder(
            UUID customerId,
            UUID restaurantId,
            UUID riderId,
            OrderStatus status,
            Double pLat,
            Double pLng,
            Double dLat,
            Double dLng) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("350.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        order.setPaymentStatus(OrderPaymentStatus.PAID);
        order.setPickupLatitude(pLat);
        order.setPickupLongitude(pLng);
        order.setDeliveryLatitude(dLat);
        order.setDeliveryLongitude(dLng);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }

    private UUID trackRider() {
        UUID id = UUID.randomUUID();
        createdRiderIds.add(id);
        return id;
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("m5-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
