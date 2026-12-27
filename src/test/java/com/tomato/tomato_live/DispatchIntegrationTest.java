package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.entity.DispatchJob;
import com.tomato.tomato_live.entity.DispatchJobStatus;
import com.tomato.tomato_live.entity.OfferStatus;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.service.DispatchService;
import com.tomato.tomato_live.service.OrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:m4:",
        "dispatch.offer-ttl-seconds=30",
        "dispatch.initial-radius-km=2.0",
        "dispatch.radius-step-km=2.0",
        "dispatch.max-radius-km=6.0",
        "dispatch.max-attempts=3",
        "dispatch.retry-delay-seconds=5",
        "dispatch.default-rider-capacity=2"
})
class DispatchIntegrationTest {

    // Isolated coordinates far from any other test cluster so nearby searches see only this test's riders.
    private static final double BASE_LAT = 12.9716;
    private static final double BASE_LNG = 77.5946;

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
    private DispatchService dispatchService;

    @Autowired
    private DispatchJobRepository dispatchJobRepository;

    @Autowired
    private RiderOfferRepository riderOfferRepository;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final List<UUID> createdOrderIds = Collections.synchronizedList(new ArrayList<>());
    private final List<UUID> createdRiderIds = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void cleanUpOnlyTestRecords() {
        for (UUID orderId : createdOrderIds) {
            riderOfferRepository.deleteAll(riderOfferRepository.findAll().stream()
                    .filter(o -> o.getOrderId().equals(orderId))
                    .toList());
            dispatchJobRepository.findByOrderId(orderId).ifPresent(dispatchJobRepository::delete);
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
            if (riderProfileRepository.existsById(riderId)) {
                riderProfileRepository.deleteById(riderId);
            }
        }
        createdRiderIds.clear();
    }

    @Test
    void readyOrderShouldEnqueueDispatchJobAtomicallyAndIdempotently() {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, OrderStatus.ACCEPTED, BASE_LAT, BASE_LNG);

        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.READY,
                new AuthenticatedUser(restaurantId, Role.RESTAURANT)
        );

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        assertEquals(DispatchJobStatus.PENDING, job.getStatus());
        assertEquals(BASE_LAT, job.getPickupLatitude());
        assertEquals(BASE_LNG, job.getPickupLongitude());

        // Duplicate enqueue must be idempotent.
        dispatchService.enqueueDispatchJob(order, Instant.now());
        assertTrue(dispatchJobRepository.findByOrderId(order.getId()).isPresent());
    }

    @Test
    void dispatchShouldSelectNearestEligibleRiderAndSkipBusyOfflineAndFullCapacityRiders() {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistReadyOrderWithJob(customerId, restaurantId, BASE_LAT, BASE_LNG);

        UUID busyRider = trackRider();
        UUID offlineRider = trackRider();
        UUID fullRider = trackRider();
        UUID disabledRider = trackRider();
        UUID nearestEligible = trackRider();
        UUID fartherEligible = trackRider();

        // Closest busy rider (available = false)
        riderLocationStore.updateLocation(busyRider, BASE_LAT + 0.0001, BASE_LNG, false);

        // Closest offline rider (> 60s old)
        riderLocationStore.updateLocation(offlineRider, BASE_LAT + 0.0002, BASE_LNG, true);
        long staleMs = riderLocationStore.currentRedisTime().toEpochMilli() - 65_000L;
        redisTemplate.opsForZSet().add(riderLocationStore.lastSeenKey(), offlineRider.toString(), staleMs);
        redisTemplate.opsForHash().put(riderLocationStore.stateKey(offlineRider), "updatedAt", Long.toString(staleMs));

        // Capacity-full rider (max = 1, active = 1)
        riderLocationStore.updateLocation(fullRider, BASE_LAT + 0.0003, BASE_LNG, true);
        RiderProfile fullProfile = new RiderProfile(fullRider, 1);
        fullProfile.reserveCapacity();
        riderProfileRepository.saveAndFlush(fullProfile);

        // Dispatch-disabled rider
        riderLocationStore.updateLocation(disabledRider, BASE_LAT + 0.0004, BASE_LNG, true);
        RiderProfile disabledProfile = new RiderProfile(disabledRider, 2);
        disabledProfile.setDispatchEnabled(false);
        riderProfileRepository.saveAndFlush(disabledProfile);

        // Two eligible riders
        riderLocationStore.updateLocation(nearestEligible, BASE_LAT + 0.0020, BASE_LNG, true); // ~0.22 km
        riderLocationStore.updateLocation(fartherEligible, BASE_LAT + 0.0060, BASE_LNG, true); // ~0.67 km

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        Optional<RiderOffer> offerOpt = dispatchService.dispatchSingleJob(job.getId(), Instant.now());

        assertTrue(offerOpt.isPresent());
        RiderOffer offer = offerOpt.get();
        assertEquals(nearestEligible, offer.getRiderId());
        assertEquals(OfferStatus.PENDING, offer.getStatus());
        assertEquals(30L, offer.getExpiresAt().getEpochSecond() - offer.getCreatedAt().getEpochSecond());

        DispatchJob updatedJob = dispatchJobRepository.findById(job.getId()).orElseThrow();
        assertEquals(DispatchJobStatus.WAITING_OFFER, updatedJob.getStatus());
    }

    @Test
    void dispatchShouldExpandRadiusWithinBoundsAndFailAfterMaxAttemptsWhenNoRiderExists() {
        double isolatedLat = 22.5726;
        double isolatedLng = 88.3639;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), isolatedLat, isolatedLng);
        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();

        // Rider placed ~3.3 km away (outside 2 km initial radius, inside 4 km expanded radius).
        UUID riderAt3Km = trackRider();
        riderLocationStore.updateLocation(riderAt3Km, isolatedLat + 0.030, isolatedLng, true);

        Optional<RiderOffer> offerOpt = dispatchService.dispatchSingleJob(job.getId(), Instant.now());
        assertTrue(offerOpt.isPresent());
        assertEquals(riderAt3Km, offerOpt.get().getRiderId());

        DispatchJob afterExpand = dispatchJobRepository.findById(job.getId()).orElseThrow();
        assertTrue(afterExpand.getCurrentRadiusKm() >= 4.0);

        // Now test bounded retries -> FAILED when no eligible riders exist at all.
        Order emptyAreaOrder = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), 19.0760, 72.8777);
        DispatchJob emptyJob = dispatchJobRepository.findByOrderId(emptyAreaOrder.getId()).orElseThrow();

        Instant t = Instant.now();
        for (int i = 0; i < 3; i++) {
            assertTrue(dispatchService.dispatchSingleJob(emptyJob.getId(), t).isEmpty());
            t = t.plusSeconds(10);
        }

        DispatchJob failedJob = dispatchJobRepository.findById(emptyJob.getId()).orElseThrow();
        assertEquals(DispatchJobStatus.FAILED, failedJob.getStatus());
        assertEquals(3, failedJob.getAttempts());
    }

    @Test
    void riderOfferApiShouldEnforceAuthOwnershipExpiryAcceptAndCapacityRelease() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderA = trackRider();
        UUID riderB = trackRider();

        double lat = 13.0827;
        double lng = 80.2707;
        Order order = persistReadyOrderWithJob(customerId, restaurantId, lat, lng);
        riderLocationStore.updateLocation(riderA, lat + 0.001, lng, true);
        riderLocationStore.updateLocation(riderB, lat + 0.003, lng, true);

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        RiderOffer offer = dispatchService.dispatchSingleJob(job.getId(), Instant.now()).orElseThrow();
        assertEquals(riderA, offer.getRiderId());

        String tokenA = tokenFor(riderA, Role.RIDER);
        String tokenB = tokenFor(riderB, Role.RIDER);

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/riders/{id}/offers", riderA))
                .andExpect(status().isUnauthorized());

        // Rider A sees own pending offer
        mockMvc.perform(get("/api/riders/{id}/offers", riderA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(offer.getId().toString()))
                .andExpect(jsonPath("$[0].orderId").value(order.getId().toString()))
                .andExpect(jsonPath("$[0].status").value("PENDING"));

        // Rider B cannot read or accept Rider A's offers -> 403
        mockMvc.perform(get("/api/riders/{id}/offers", riderA)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenB)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderA, offer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenB)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderB, offer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenB)))
                .andExpect(status().isForbidden());

        // Rider A accepts offer -> 200, order assigned, capacity reserved
        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderA, offer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.respondedAt").isNotEmpty());

        Order assigned = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(riderA, assigned.getRiderId());
        assertEquals(1, riderProfileRepository.findById(riderA).orElseThrow().getActiveAssignments());
        assertEquals(DispatchJobStatus.ASSIGNED, dispatchJobRepository.findById(job.getId()).orElseThrow().getStatus());

        // Accepting again -> 409
        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", riderA, offer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenA)))
                .andExpect(status().isConflict());

        // Assigned rider moves order PICKED_UP -> DELIVERED -> capacity released back to 0
        orderService.updateOrderStatus(order.getId(), OrderStatus.PICKED_UP, new AuthenticatedUser(riderA, Role.RIDER));
        orderService.updateOrderStatus(order.getId(), OrderStatus.DELIVERED, new AuthenticatedUser(riderA, Role.RIDER));
        assertEquals(0, riderProfileRepository.findById(riderA).orElseThrow().getActiveAssignments());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void nonRiderRolesCannotAccessRiderOffers(Role role) throws Exception {
        UUID userId = UUID.randomUUID();
        String token = tokenFor(userId, role);

        mockMvc.perform(get("/api/riders/{id}/offers", userId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", userId, UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isForbidden());
    }

    @Test
    void expiredOfferCannotBeAcceptedAndMovesToNextEligibleRider() throws Exception {
        double lat = 17.3850;
        double lng = 78.4867;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);

        UUID rider1 = trackRider();
        UUID rider2 = trackRider();
        riderLocationStore.updateLocation(rider1, lat + 0.001, lng, true);
        riderLocationStore.updateLocation(rider2, lat + 0.003, lng, true);

        Instant t0 = Instant.now().minusSeconds(35); // offer created 35s ago -> already expired
        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        RiderOffer firstOffer = dispatchService.dispatchSingleJob(job.getId(), t0).orElseThrow();
        assertEquals(rider1, firstOffer.getRiderId());

        // Expired offer is hidden from pending offers API and cannot be accepted.
        String token1 = tokenFor(rider1, Role.RIDER);
        mockMvc.perform(get("/api/riders/{id}/offers", rider1)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/accept", rider1, firstOffer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(token1)))
                .andExpect(status().isConflict());

        // Worker expires overdue offer and re-queues job -> next eligible rider receives offer.
        Instant now = Instant.now();
        assertEquals(1, dispatchService.expirePendingOffers(now));
        assertEquals(OfferStatus.EXPIRED, riderOfferRepository.findById(firstOffer.getId()).orElseThrow().getStatus());

        RiderOffer secondOffer = dispatchService.dispatchSingleJob(job.getId(), now).orElseThrow();
        assertEquals(rider2, secondOffer.getRiderId());
        assertEquals(OfferStatus.PENDING, secondOffer.getStatus());
    }

    @Test
    void rejectedOfferMovesDispatchToNextEligibleRider() throws Exception {
        double lat = 18.5204;
        double lng = 73.8567;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);

        UUID rider1 = trackRider();
        UUID rider2 = trackRider();
        riderLocationStore.updateLocation(rider1, lat + 0.001, lng, true);
        riderLocationStore.updateLocation(rider2, lat + 0.003, lng, true);

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        RiderOffer firstOffer = dispatchService.dispatchSingleJob(job.getId(), Instant.now()).orElseThrow();
        assertEquals(rider1, firstOffer.getRiderId());

        mockMvc.perform(post("/api/riders/{id}/offers/{offerId}/reject", rider1, firstOffer.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(rider1, Role.RIDER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        RiderOffer secondOffer = dispatchService.dispatchSingleJob(job.getId(), Instant.now()).orElseThrow();
        assertEquals(rider2, secondOffer.getRiderId());
    }

    @Test
    void cancellingOrderWhileDispatchPendingCancelsOfferAndJob() {
        double lat = 26.9124;
        double lng = 75.7873;
        UUID customerId = UUID.randomUUID();
        Order order = persistOrder(customerId, UUID.randomUUID(), OrderStatus.ACCEPTED, lat, lng);

        UUID rider = trackRider();
        DispatchJob job = dispatchJobRepository.saveAndFlush(
                new DispatchJob(order.getId(), lat, lng, 3, 2.0, Instant.now())
        );
        RiderOffer offer = riderOfferRepository.saveAndFlush(
                new RiderOffer(order.getId(), rider, 0.5, Instant.now(), Instant.now().plusSeconds(30))
        );

        // Customer cancels ACCEPTED order (valid M2 state transition).
        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.CANCELLED,
                new AuthenticatedUser(customerId, Role.CUSTOMER)
        );

        assertEquals(OfferStatus.CANCELLED, riderOfferRepository.findById(offer.getId()).orElseThrow().getStatus());
        assertEquals(DispatchJobStatus.CANCELLED, dispatchJobRepository.findById(job.getId()).orElseThrow().getStatus());
        assertTrue(dispatchService.dispatchSingleJob(job.getId(), Instant.now()).isEmpty());
        assertNull(orderRepository.findById(order.getId()).orElseThrow().getRiderId());
    }

    private Order persistReadyOrderWithJob(UUID customerId, UUID restaurantId, double lat, double lng) {
        Order order = persistOrder(customerId, restaurantId, OrderStatus.ACCEPTED, lat, lng);
        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.READY,
                new AuthenticatedUser(restaurantId, Role.RESTAURANT)
        );
        return orderRepository.findById(order.getId()).orElseThrow();
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, OrderStatus status, double lat, double lng) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("499.00"), "Test Address");
        order.setStatus(status);
        order.setPaymentStatus(OrderPaymentStatus.PAID);
        order.setPickupLatitude(lat);
        order.setPickupLongitude(lng);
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
        User user = new User("m4-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
