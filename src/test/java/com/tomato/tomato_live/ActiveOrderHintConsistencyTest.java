package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.UpdateRiderLocationRequest;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.OrderService;
import com.tomato.tomato_live.service.RiderLocationService;
import com.tomato.tomato_live.service.RiderOfferService;
import com.tomato.tomato_live.service.RiderProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:hint:"
})
class ActiveOrderHintConsistencyTest {

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private RiderLocationService riderLocationService;

    @Autowired
    private RiderOfferService riderOfferService;

    @Autowired
    private RiderProfileService riderProfileService;

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private RiderOfferRepository riderOfferRepository;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final List<UUID> createdOrderIds = new ArrayList<>();
    private final List<UUID> createdOfferIds = new ArrayList<>();
    private final List<UUID> createdRiderIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID offerId : createdOfferIds) {
            if (riderOfferRepository.existsById(offerId)) {
                riderOfferRepository.deleteById(offerId);
            }
        }
        createdOfferIds.clear();

        for (UUID orderId : createdOrderIds) {
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();

        for (UUID riderId : createdRiderIds) {
            if (riderProfileRepository.existsById(riderId)) {
                riderProfileRepository.deleteById(riderId);
            }
            String member = riderId.toString();
            redisTemplate.opsForZSet().remove(riderLocationStore.geoKey(), member);
            redisTemplate.opsForZSet().remove(riderLocationStore.lastSeenKey(), member);
            redisTemplate.opsForSet().remove(riderLocationStore.availableKey(), member);
            redisTemplate.delete(riderLocationStore.stateKey(riderId));
            redisTemplate.delete(riderLocationStore.activeOrderHintKey(riderId));
        }
        createdRiderIds.clear();
    }

    @Test
    void idleSetNxNeverOverwritesActiveHintFromConcurrentAssignment() {
        UUID riderId = trackRider();

        riderLocationStore.setActiveOrderHint(riderId, true);
        // Simulate a stale idle GPS ping finishing late with setActiveOrderHint(false).
        riderLocationStore.setActiveOrderHint(riderId, false);

        assertEquals(Optional.of(true), riderLocationStore.getActiveOrderHint(riderId));
    }

    @Test
    void corruptOrInvalidHintFallsBackToPostgresAndSelfHeals() {
        UUID riderId = trackRider();
        String hintKey = riderLocationStore.activeOrderHintKey(riderId);
        redisTemplate.opsForValue().set(hintKey, "corrupt_value", Duration.ofSeconds(60));

        assertTrue(riderLocationStore.getActiveOrderHint(riderId).isEmpty());

        UpdateRiderLocationRequest req = locationReq(28.6279, 77.3649, null);
        riderLocationService.updateLocation(riderId, req, new AuthenticatedUser(riderId, Role.RIDER));

        // Self-healed from PostgreSQL to "0" (idle) with bounded TTL.
        assertEquals(Optional.of(false), riderLocationStore.getActiveOrderHint(riderId));
        Long ttl = redisTemplate.getExpire(hintKey);
        assertTrue(ttl != null && ttl > 0 && ttl <= 60);
    }

    @Test
    void staleActiveHintIsInvalidatedInsteadOfBlindlyWrittenZero() {
        UUID riderId = trackRider();
        riderLocationStore.setActiveOrderHint(riderId, true);

        UpdateRiderLocationRequest req = locationReq(28.6279, 77.3649, null);
        riderLocationService.updateLocation(riderId, req, new AuthenticatedUser(riderId, Role.RIDER));

        assertTrue(riderLocationStore.getActiveOrderHint(riderId).isEmpty());
    }

    @Test
    void offerAcceptSetsActiveHintAfterCommitAndRollbackLeavesHintUnchanged() {
        UUID riderId = trackRider();
        riderLocationStore.setActiveOrderHint(riderId, false);

        // Rolled-back acceptance (unpaid order -> 409) must NOT flip hint to "1".
        Instant now = Instant.now();
        Order unpaidOrder = persistOrder(UUID.randomUUID(), UUID.randomUUID(), null, OrderStatus.READY, OrderPaymentStatus.UNPAID);
        RiderOffer badOffer = riderOfferRepository.saveAndFlush(
                new RiderOffer(unpaidOrder.getId(), riderId, 1.0, now, now.plusSeconds(30))
        );
        createdOfferIds.add(badOffer.getId());

        ResponseStatusException conflict = assertThrows(ResponseStatusException.class, () ->
                riderOfferService.acceptOffer(riderId, badOffer.getId(), new AuthenticatedUser(riderId, Role.RIDER), now)
        );
        assertEquals(HttpStatus.CONFLICT, conflict.getStatusCode());
        assertEquals(Optional.of(false), riderLocationStore.getActiveOrderHint(riderId));

        // Valid committed acceptance flips hint to "1" after commit.
        Order paidOrder = persistOrder(UUID.randomUUID(), UUID.randomUUID(), null, OrderStatus.READY, OrderPaymentStatus.PAID);
        RiderOffer goodOffer = riderOfferRepository.saveAndFlush(
                new RiderOffer(paidOrder.getId(), riderId, 1.0, now, now.plusSeconds(30))
        );
        createdOfferIds.add(goodOffer.getId());

        riderOfferService.acceptOffer(riderId, goodOffer.getId(), new AuthenticatedUser(riderId, Role.RIDER), now);
        assertEquals(Optional.of(true), riderLocationStore.getActiveOrderHint(riderId));
    }

    @Test
    void cancellationInvalidatesHintWithoutTouchingCoordinatesFreshnessOrManualPause() {
        UUID riderId = trackRider();
        UUID customerId = UUID.randomUUID();
        AuthenticatedUser riderActor = new AuthenticatedUser(riderId, Role.RIDER);

        RiderLocationResponse initial = riderLocationService.updateLocation(
                riderId, locationReq(28.6300, 77.3700, false), riderActor
        );
        assertFalse(initial.isAvailable());

        Order order = persistOrder(customerId, UUID.randomUUID(), riderId, OrderStatus.ACCEPTED, OrderPaymentStatus.PAID);
        RiderProfile profile = riderProfileService.getOrCreateForUpdate(riderId);
        profile.reserveCapacity();
        riderProfileRepository.saveAndFlush(profile);
        riderLocationStore.setActiveOrderHint(riderId, true);

        orderService.updateOrderStatus(order.getId(), OrderStatus.CANCELLED, new AuthenticatedUser(customerId, Role.CUSTOMER));

        assertTrue(riderLocationStore.getActiveOrderHint(riderId).isEmpty());
        RiderLocationResponse after = riderLocationStore.findLatestLocation(riderId, riderLocationStore.currentRedisTime()).orElseThrow();
        assertEquals(initial.getLatitude(), after.getLatitude(), 1e-6);
        assertEquals(initial.getLongitude(), after.getLongitude(), 1e-6);
        assertEquals(initial.getUpdatedAt(), after.getUpdatedAt());
        assertFalse(after.isAvailable());
        assertTrue(riderProfileRepository.findById(riderId).orElseThrow().isManuallyPaused());
    }

    private UUID trackRider() {
        UUID id = UUID.randomUUID();
        createdRiderIds.add(id);
        return id;
    }

    private UpdateRiderLocationRequest locationReq(double lat, double lng, Boolean available) {
        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest();
        req.setLatitude(lat);
        req.setLongitude(lng);
        req.setAvailable(available);
        return req;
    }

    private Order persistOrder(
            UUID customerId,
            UUID restaurantId,
            UUID riderId,
            OrderStatus status,
            OrderPaymentStatus paymentStatus) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("450.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        order.setPaymentStatus(paymentStatus);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }
}
