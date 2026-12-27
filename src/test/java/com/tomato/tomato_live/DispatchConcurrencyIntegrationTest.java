package com.tomato.tomato_live;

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
import com.tomato.tomato_live.service.RiderOfferService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:m4conc:",
        "dispatch.offer-ttl-seconds=30",
        "dispatch.initial-radius-km=2.0",
        "dispatch.radius-step-km=2.0",
        "dispatch.max-radius-km=6.0",
        "dispatch.max-attempts=3",
        "dispatch.retry-delay-seconds=5",
        "dispatch.default-rider-capacity=2"
})
class DispatchConcurrencyIntegrationTest {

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
    private RiderOfferService riderOfferService;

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
    void twoWorkersDispatchingSameJobShouldCreateOnlyOnePendingOffer() throws Exception {
        double lat = 23.0225;
        double lng = 72.5714;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);
        UUID rider1 = trackRider();
        UUID rider2 = trackRider();
        riderLocationStore.updateLocation(rider1, lat + 0.001, lng, true);
        riderLocationStore.updateLocation(rider2, lat + 0.002, lng, true);

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        Instant now = Instant.now();

        List<Optional<RiderOffer>> results = runConcurrently(List.of(
                () -> dispatchService.dispatchSingleJob(job.getId(), now),
                () -> dispatchService.dispatchSingleJob(job.getId(), now)
        ));

        assertEquals(2, results.size());
        long createdCount = results.stream().filter(Optional::isPresent).count();
        assertEquals(1, createdCount);

        List<RiderOffer> pending = riderOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
        assertEquals(1, pending.size());
        assertEquals(results.stream().filter(Optional::isPresent).findFirst().orElseThrow().get().getId(),
                pending.get(0).getId());
    }

    @Test
    void partialUniqueIndexShouldBlockDuplicatePendingOffersAndDoubleAcceptShouldAssignOnce() throws Exception {
        double lat = 21.1702;
        double lng = 72.8311;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);
        UUID riderA = trackRider();
        UUID riderB = trackRider();

        Instant now = Instant.now();
        RiderOffer offerA = riderOfferRepository.saveAndFlush(
                new RiderOffer(order.getId(), riderA, 0.5, now, now.plusSeconds(30))
        );

        // Partial unique index uk_rider_offers_one_pending_per_order prevents a second PENDING offer.
        assertThrows(
                DataIntegrityViolationException.class,
                () -> riderOfferRepository.saveAndFlush(
                        new RiderOffer(order.getId(), riderB, 0.8, now, now.plusSeconds(30))
                )
        );

        // Concurrent double-accept on offerA: exactly one succeeds (200), one conflicts (409).
        List<Integer> statuses = runConcurrently(List.<Callable<Integer>>of(
                () -> invokeAccept(riderA, offerA.getId(), now),
                () -> invokeAccept(riderA, offerA.getId(), now)
        )).stream().sorted().toList();

        assertEquals(List.of(200, 409), statuses);

        Order persisted = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(riderA, persisted.getRiderId());
        assertEquals(1, riderOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.ACCEPTED).size());
        assertEquals(0, riderOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING).size());
        assertEquals(1, riderProfileRepository.findById(riderA).orElseThrow().getActiveAssignments());
    }

    @Test
    void twoWorkersConcurrentlyProcessingPendingBatchShouldPartitionWithoutDuplicates() throws Exception {
        double lat = 27.1767;
        double lng = 78.0081;
        Order order1 = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);
        Order order2 = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat + 0.001, lng + 0.001);
        UUID rider = trackRider();
        riderLocationStore.updateLocation(rider, lat + 0.0005, lng, true);

        Instant now = Instant.now();
        List<Integer> processedCounts = runConcurrently(List.<Callable<Integer>>of(
                () -> dispatchService.processPendingDispatchJobs(now),
                () -> dispatchService.processPendingDispatchJobs(now)
        ));

        int totalProcessed = processedCounts.stream().mapToInt(Integer::intValue).sum();
        assertTrue(totalProcessed >= 2);
        assertEquals(1, riderOfferRepository.findByOrderIdAndStatus(order1.getId(), OfferStatus.PENDING).size());
        assertEquals(1, riderOfferRepository.findByOrderIdAndStatus(order2.getId(), OfferStatus.PENDING).size());
    }

    @Test
    void riderWithOneSlotConcurrentlyAcceptingTwoOffersShouldNeverExceedCapacity() throws Exception {
        UUID rider = trackRider();
        RiderProfile profile = new RiderProfile(rider, 1);
        riderProfileRepository.saveAndFlush(profile);

        Order order1 = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), 28.5, 77.2);
        Order order2 = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), 28.51, 77.21);

        Instant now = Instant.now();
        RiderOffer offer1 = riderOfferRepository.saveAndFlush(
                new RiderOffer(order1.getId(), rider, 0.5, now, now.plusSeconds(30))
        );
        RiderOffer offer2 = riderOfferRepository.saveAndFlush(
                new RiderOffer(order2.getId(), rider, 0.6, now, now.plusSeconds(30))
        );

        List<Integer> statuses = runConcurrently(List.<Callable<Integer>>of(
                () -> invokeAccept(rider, offer1.getId(), now),
                () -> invokeAccept(rider, offer2.getId(), now)
        )).stream().sorted().toList();

        // Check invariants: two concurrent workers accepting offers for the same order -> 1 wins (200), 1 loses (409).
        assertEquals(List.of(200, 409), statuses);

        RiderProfile updated = riderProfileRepository.findById(rider).orElseThrow();
        assertEquals(1, updated.getActiveAssignments());

        int assignedCount = (orderRepository.findById(order1.getId()).orElseThrow().getRiderId() != null ? 1 : 0)
                + (orderRepository.findById(order2.getId()).orElseThrow().getRiderId() != null ? 1 : 0);
        assertEquals(1, assignedCount);
    }

    @Test
    void concurrentExpiryAndAcceptanceRaceShouldResolveSafely() throws Exception {
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), 28.7, 77.1);
        UUID rider = trackRider();

        Instant created = Instant.now().minusSeconds(31);
        Instant expiredNow = Instant.now();
        RiderOffer offer = riderOfferRepository.saveAndFlush(
                new RiderOffer(order.getId(), rider, 0.5, created, created.plusSeconds(30))
        );

        List<Object> outcomes = runConcurrently(List.of(
                () -> dispatchService.expirePendingOffers(expiredNow),
                () -> invokeAccept(rider, offer.getId(), expiredNow)
        ));

        // Because the offer is already expired at expiredNow, acceptance MUST fail with 409.
        assertEquals(409, outcomes.get(1));
        Order persisted = orderRepository.findById(order.getId()).orElseThrow();
        assertNull(persisted.getRiderId());
        assertEquals(OfferStatus.EXPIRED, riderOfferRepository.findById(offer.getId()).orElseThrow().getStatus());
    }

    @Test
    void riderBecomingIneligibleAfterOfferCreatedCannotAccept() {
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), 28.6, 77.3);
        UUID rider = trackRider();

        Instant now = Instant.now();
        RiderOffer offer = riderOfferRepository.saveAndFlush(
                new RiderOffer(order.getId(), rider, 0.5, now, now.plusSeconds(30))
        );

        RiderProfile profile = new RiderProfile(rider, 2);
        profile.setDispatchEnabled(false);
        riderProfileRepository.saveAndFlush(profile);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> riderOfferService.acceptOffer(rider, offer.getId(), new AuthenticatedUser(rider, Role.RIDER), now)
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertNull(orderRepository.findById(order.getId()).orElseThrow().getRiderId());
        assertEquals(0, riderProfileRepository.findById(rider).orElseThrow().getActiveAssignments());
    }

    @Test
    void duplicateEnqueueAndWorkerRetryDoNotCreateDuplicateAssignments() {
        double lat = 26.8467;
        double lng = 80.9462;
        Order order = persistReadyOrderWithJob(UUID.randomUUID(), UUID.randomUUID(), lat, lng);
        UUID rider = trackRider();
        riderLocationStore.updateLocation(rider, lat + 0.001, lng, true);

        Instant now = Instant.now();
        // Duplicate enqueue call
        dispatchService.enqueueDispatchJob(order, now);

        DispatchJob job = dispatchJobRepository.findByOrderId(order.getId()).orElseThrow();
        RiderOffer first = dispatchService.dispatchSingleJob(job.getId(), now).orElseThrow();
        // Worker retry on same job is a no-op and never creates a duplicate offer.
        Optional<RiderOffer> retry = dispatchService.dispatchSingleJob(job.getId(), now);

        assertTrue(retry.isEmpty());
        List<RiderOffer> pending = riderOfferRepository.findByOrderIdAndStatus(order.getId(), OfferStatus.PENDING);
        assertEquals(1, pending.size());
        assertEquals(first.getId(), pending.get(0).getId());
    }

    @Test
    void orderCancelledBeforeDispatchPreventsAnyAssignment() {
        double lat = 25.5941;
        double lng = 85.1376;
        Order order = persistOrder(UUID.randomUUID(), UUID.randomUUID(), OrderStatus.ACCEPTED, lat, lng);
        // Simulate a pre-existing pending dispatch job for an order that gets cancelled in ACCEPTED state.
        DispatchJob job = dispatchJobRepository.saveAndFlush(
                new DispatchJob(order.getId(), lat, lng, 3, 2.0, Instant.now())
        );
        UUID rider = trackRider();
        riderLocationStore.updateLocation(rider, lat + 0.001, lng, true);

        orderService.updateOrderStatus(
                order.getId(),
                OrderStatus.CANCELLED,
                new AuthenticatedUser(order.getCustomerId(), Role.CUSTOMER)
        );

        assertEquals(DispatchJobStatus.CANCELLED, dispatchJobRepository.findById(job.getId()).orElseThrow().getStatus());
        assertTrue(dispatchService.dispatchSingleJob(job.getId(), Instant.now()).isEmpty());
        assertNull(orderRepository.findById(order.getId()).orElseThrow().getRiderId());
    }

    private int invokeAccept(UUID riderId, UUID offerId, Instant now) {
        try {
            riderOfferService.acceptOffer(riderId, offerId, new AuthenticatedUser(riderId, Role.RIDER), now);
            return 200;
        } catch (ResponseStatusException ex) {
            return ex.getStatusCode().value();
        }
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

    private <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        int count = tasks.size();
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(count);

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
            for (Future<T> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
