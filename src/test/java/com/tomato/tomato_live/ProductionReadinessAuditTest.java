package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.OrderTrackingSnapshot;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.entity.DispatchJob;
import com.tomato.tomato_live.entity.DispatchJobStatus;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.payment.PaymentWebhookSecretValidator;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.DispatchService;
import com.tomato.tomato_live.service.DispatchWorkerService;
import com.tomato.tomato_live.service.RiderOfferService;
import com.tomato.tomato_live.tracking.TrackingProperties;
import com.tomato.tomato_live.tracking.TrackingStreamManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:audit:"
})
class ProductionReadinessAuditTest {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private DispatchJobRepository dispatchJobRepository;

    @Autowired
    private RiderOfferRepository riderOfferRepository;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private DispatchWorkerService dispatchWorkerService;

    @Autowired
    private RiderOfferService riderOfferService;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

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
            dispatchJobRepository.findByOrderId(orderId).ifPresent(dispatchJobRepository::delete);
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
        }
        createdRiderIds.clear();
    }

    @Test
    void webhookSecretValidatorRejectsDefaultAndWeakSecretsInProduction() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        prodEnv.setActiveProfiles("prod");
        MockEnvironment validateEnv = new MockEnvironment().withProperty("spring.jpa.hibernate.ddl-auto", "validate");

        assertThrows(IllegalStateException.class, () -> {
            PaymentProperties props = new PaymentProperties();
            props.setWebhookSecret("");
            new PaymentWebhookSecretValidator(props, prodEnv).afterPropertiesSet();
        });

        assertThrows(IllegalStateException.class, () -> {
            PaymentProperties props = new PaymentProperties();
            props.setWebhookSecret("whsec_aiopen_r2_test");
            new PaymentWebhookSecretValidator(props, prodEnv).afterPropertiesSet();
        });

        assertThrows(IllegalStateException.class, () -> {
            PaymentProperties props = new PaymentProperties();
            props.setWebhookSecret("whsec_aiopen_r2_test");
            new PaymentWebhookSecretValidator(props, validateEnv).afterPropertiesSet();
        });

        assertThrows(IllegalStateException.class, () -> {
            PaymentProperties props = new PaymentProperties();
            props.setWebhookSecret("too_short_secret");
            new PaymentWebhookSecretValidator(props, prodEnv).afterPropertiesSet();
        });

        assertDoesNotThrow(() -> {
            PaymentProperties props = new PaymentProperties();
            props.setWebhookSecret("whsec_prod_0123456789abcdef0123456789abcdef");
            new PaymentWebhookSecretValidator(props, prodEnv).afterPropertiesSet();
        });
    }

    @Test
    void dispatchSingleJobMustNeverDispatchUnpaidOrRefundedOrder() {
        Instant now = Instant.now();

        Order unpaidOrder = new Order(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("250.00"), "Addr");
        unpaidOrder.setStatus(OrderStatus.READY);
        unpaidOrder.setPaymentStatus(OrderPaymentStatus.UNPAID);
        unpaidOrder = orderRepository.saveAndFlush(unpaidOrder);
        createdOrderIds.add(unpaidOrder.getId());

        DispatchJob unpaidJob = dispatchJobRepository.saveAndFlush(
                new DispatchJob(unpaidOrder.getId(), 28.6279, 77.3649, 3, 2.0, now)
        );
        Optional<RiderOffer> unpaidResult = dispatchService.dispatchSingleJob(unpaidJob.getId(), now);
        assertTrue(unpaidResult.isEmpty());
        assertEquals(DispatchJobStatus.RETRY_WAIT,
                dispatchJobRepository.findById(unpaidJob.getId()).orElseThrow().getStatus());

        Order refundedOrder = new Order(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("250.00"), "Addr");
        refundedOrder.setStatus(OrderStatus.READY);
        refundedOrder.setPaymentStatus(OrderPaymentStatus.REFUNDED);
        refundedOrder = orderRepository.saveAndFlush(refundedOrder);
        createdOrderIds.add(refundedOrder.getId());

        DispatchJob refundedJob = dispatchJobRepository.saveAndFlush(
                new DispatchJob(refundedOrder.getId(), 28.6279, 77.3649, 3, 2.0, now)
        );
        Optional<RiderOffer> refundedResult = dispatchService.dispatchSingleJob(refundedJob.getId(), now);
        assertTrue(refundedResult.isEmpty());
        assertEquals(DispatchJobStatus.CANCELLED,
                dispatchJobRepository.findById(refundedJob.getId()).orElseThrow().getStatus());
    }

    @Test
    void acceptOfferRejectsUnpaidOrder() {
        Instant now = Instant.now();
        UUID riderId = UUID.randomUUID();
        createdRiderIds.add(riderId);

        Order unpaidOrder = new Order(UUID.randomUUID(), UUID.randomUUID(), new BigDecimal("300.00"), "Addr");
        unpaidOrder.setStatus(OrderStatus.READY);
        unpaidOrder.setPaymentStatus(OrderPaymentStatus.UNPAID);
        unpaidOrder = orderRepository.saveAndFlush(unpaidOrder);
        createdOrderIds.add(unpaidOrder.getId());

        RiderOffer offer = riderOfferRepository.saveAndFlush(
                new RiderOffer(unpaidOrder.getId(), riderId, 1.0, now, now.plusSeconds(30))
        );
        createdOfferIds.add(offer.getId());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                riderOfferService.acceptOffer(riderId, offer.getId(), new AuthenticatedUser(riderId, Role.RIDER), now)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void workerReconcilesFullRiderUnavailableWithoutModifyingCoordinatesOrFreshness() {
        UUID riderId = UUID.randomUUID();
        createdRiderIds.add(riderId);

        RiderLocationResponse initial = riderLocationStore.updateLocation(riderId, 28.6279, 77.3649, true);
        assertTrue(initial.isAvailable());

        RiderProfile profile = new RiderProfile(riderId, 1);
        profile.reserveCapacity();
        riderProfileRepository.saveAndFlush(profile);

        dispatchWorkerService.runOnce();

        RiderLocationResponse after = riderLocationStore.findLatestLocation(
                riderId,
                riderLocationStore.currentRedisTime()
        ).orElseThrow();
        assertFalse(after.isAvailable());
        assertEquals(initial.getLatitude(), after.getLatitude(), 1e-6);
        assertEquals(initial.getLongitude(), after.getLongitude(), 1e-6);
        assertEquals(initial.getUpdatedAt(), after.getUpdatedAt());
    }

    @Test
    void trackingStreamManagerCleansUpOnSnapshotFailureAndBuffersDuringRegister() {
        TrackingProperties props = new TrackingProperties();
        props.setMaxConnections(5);
        TrackingStreamManager manager = new TrackingStreamManager(objectMapper, props);
        try {
            UUID orderId = UUID.randomUUID();
            assertThrows(IllegalStateException.class, () ->
                    manager.register(orderId, () -> {
                        throw new IllegalStateException("snapshot failed");
                    })
            );
            assertEquals(0, manager.getActiveConnectionCount());

            OrderTrackingSnapshot snap = new OrderTrackingSnapshot(
                    orderId, OrderStatus.DELIVERED, "PAID", null, null, null, null, null, null, null, Instant.now()
            );
            manager.register(orderId, () -> {
                manager.broadcastLocal(orderId, new TrackingEvent(
                        UUID.randomUUID().toString(),
                        "LOCATION_UPDATE",
                        orderId,
                        OrderStatus.PICKED_UP,
                        null, true, 28.6, 77.3, null, Instant.now()
                ));
                return snap;
            });
            assertEquals(0, manager.getActiveConnectionCount());
        } finally {
            manager.destroy();
        }
    }
}
