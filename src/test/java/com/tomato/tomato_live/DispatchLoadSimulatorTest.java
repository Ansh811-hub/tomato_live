package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.OfferStatus;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.DispatchService;
import com.tomato.tomato_live.service.RiderOfferService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real concurrency dispatch simulator against PostgreSQL and Redis.
 * Run explicitly with: .\mvnw.cmd -Dsimulator.enabled=true -Dtest=DispatchLoadSimulatorTest test
 */
@SpringBootTest
@EnabledIfSystemProperty(named = "simulator.enabled", matches = "true")
@TestPropertySource(properties = {
        "spring.datasource.hikari.maximum-pool-size=16",
        "rider.location.key-prefix=sim:" + "${random.uuid}:"
})
class DispatchLoadSimulatorTest {

    private static final int RIDER_COUNT = 100;
    private static final int ORDER_COUNT = 300;
    private static final int RIDER_CAPACITY = 3;
    private static final double BASE_LAT = 28.6279;
    private static final double BASE_LNG = 77.3649;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private DispatchJobRepository dispatchJobRepository;

    @Autowired
    private RiderOfferRepository riderOfferRepository;

    @Autowired
    private DispatchService dispatchService;

    @Autowired
    private RiderOfferService riderOfferService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void simulate100MovingRidersAnd300OrdersWithStrictInvariants() throws Exception {
        List<UUID> riderIds = new ArrayList<>();
        List<UUID> orderIds = new ArrayList<>();
        UUID unpaidOrderId = null;

        long startMs = System.currentTimeMillis();
        try {
            // 1. Seed 100 riders with capacity=3 around Sector 62, Noida.
            for (int i = 0; i < RIDER_COUNT; i++) {
                UUID riderId = UUID.randomUUID();
                riderIds.add(riderId);
                riderProfileRepository.save(new RiderProfile(riderId, RIDER_CAPACITY));
                double angle = (2.0 * Math.PI * i) / RIDER_COUNT;
                double radius = 0.002 + (i % 5) * 0.0025;
                riderLocationStore.updateLocation(
                        riderId,
                        BASE_LAT + radius * Math.sin(angle),
                        BASE_LNG + radius * Math.cos(angle),
                        true
                );
            }
            riderProfileRepository.flush();

            // 2. Seed 300 PAID READY orders + 1 UNPAID READY order (payment-gating check).
            UUID customerId = UUID.randomUUID();
            UUID restaurantId = UUID.randomUUID();
            Instant now = Instant.now();

            for (int i = 0; i < ORDER_COUNT; i++) {
                Order order = new Order(customerId, restaurantId, new BigDecimal("299.00"), "Sim Address " + i);
                order.setStatus(OrderStatus.READY);
                order.setPaymentStatus(OrderPaymentStatus.PAID);
                order.setPickupLatitude(BASE_LAT + ((i % 7) - 3) * 0.001);
                order.setPickupLongitude(BASE_LNG + ((i % 5) - 2) * 0.001);
                order = orderRepository.save(order);
                orderIds.add(order.getId());
                dispatchService.enqueueDispatchJob(order, now);
            }

            Order unpaidOrder = new Order(customerId, restaurantId, new BigDecimal("199.00"), "Unpaid Sim Order");
            unpaidOrder.setStatus(OrderStatus.READY);
            unpaidOrder.setPaymentStatus(OrderPaymentStatus.UNPAID);
            unpaidOrder.setPickupLatitude(BASE_LAT);
            unpaidOrder.setPickupLongitude(BASE_LNG);
            unpaidOrder = orderRepository.saveAndFlush(unpaidOrder);
            unpaidOrderId = unpaidOrder.getId();
            dispatchService.enqueueDispatchJob(unpaidOrder, now);

            // 3. Concurrently move riders while worker threads dispatch & accept offers.
            ExecutorService pool = Executors.newFixedThreadPool(10);
            AtomicInteger acceptedCount = new AtomicInteger();
            AtomicInteger conflictCount = new AtomicInteger();
            AtomicInteger locationPings = new AtomicInteger();
            AtomicInteger dispatchErrors = new AtomicInteger();
            List<Long> acceptLatenciesMs = Collections.synchronizedList(new ArrayList<>());

            long deadline = System.currentTimeMillis() + 120_000L; // 2-minute scenario budget
            CountDownLatch ridersStarted = new CountDownLatch(1);
            Future<?> moverFuture = pool.submit(() -> {
                ridersStarted.countDown();
                int tick = 0;
                while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
                    int idx = tick % RIDER_COUNT;
                    UUID rid = riderIds.get(idx);
                    double jitter = ((tick % 11) - 5) * 0.0004;
                    try {
                        riderLocationStore.updateLocation(rid, BASE_LAT + jitter, BASE_LNG - jitter, null);
                        locationPings.incrementAndGet();
                    } catch (RuntimeException ex) {
                        // ignore during shutdown
                    }
                    tick++;
                    if (tick % 100 == 0 && acceptedCount.get() >= ORDER_COUNT) {
                        break;
                    }
                }
            });

            assertTrue(ridersStarted.await(5, TimeUnit.SECONDS));

            // Run concurrent dispatch + accept rounds until all orders are processed or 2m budget expires.
            int round = 0;
            while (acceptedCount.get() < ORDER_COUNT && System.currentTimeMillis() < deadline && round < 40) {
                round++;
                dispatchService.expirePendingOffers(Instant.now());

                // Run 4 concurrent worker threads claiming & dispatching batches.
                List<Future<Integer>> workers = new ArrayList<>();
                for (int w = 0; w < 4; w++) {
                    workers.add(pool.submit(() -> {
                        try {
                            return dispatchService.processPendingDispatchJobs(Instant.now());
                        } catch (RuntimeException ex) {
                            dispatchErrors.incrementAndGet();
                            return 0;
                        }
                    }));
                }
                for (Future<Integer> wf : workers) {
                    wf.get(30, TimeUnit.SECONDS);
                }

                // Accept pending offers concurrently across riders.
                List<RiderOffer> pending = riderOfferRepository.findAll().stream()
                        .filter(o -> o.getStatus() == OfferStatus.PENDING && orderIds.contains(o.getOrderId()))
                        .toList();
                if (pending.isEmpty()) {
                    continue;
                }
                List<Future<?>> acceptFutures = new ArrayList<>();
                for (RiderOffer offer : pending) {
                    acceptFutures.add(pool.submit(() -> {
                        long t0 = System.nanoTime();
                        try {
                            riderOfferService.acceptOffer(
                                    offer.getRiderId(),
                                    offer.getId(),
                                    new AuthenticatedUser(offer.getRiderId(), Role.RIDER)
                            );
                            acceptedCount.incrementAndGet();
                            acceptLatenciesMs.add((System.nanoTime() - t0) / 1_000_000L);
                        } catch (ResponseStatusException ex) {
                            if (ex.getStatusCode().value() == 409) {
                                conflictCount.incrementAndGet();
                            } else {
                                dispatchErrors.incrementAndGet();
                            }
                        } catch (RuntimeException ex) {
                            dispatchErrors.incrementAndGet();
                        }
                    }));
                }
                for (Future<?> af : acceptFutures) {
                    af.get(30, TimeUnit.SECONDS);
                }
            }

            moverFuture.cancel(true);
            pool.shutdownNow();
            pool.awaitTermination(10, TimeUnit.SECONDS);

            long elapsedMs = System.currentTimeMillis() - startMs;

            // 4. Verify expired offer cannot be accepted.
            UUID expiredOrderId = orderIds.get(0);
            UUID extraRiderId = riderIds.get(0);
            RiderOffer expiredOffer = new RiderOffer(
                    expiredOrderId,
                    extraRiderId,
                    0.5,
                    now.minusSeconds(60),
                    now.minusSeconds(1)
            );
            expiredOffer = riderOfferRepository.saveAndFlush(expiredOffer);
            final UUID expiredOfferId = expiredOffer.getId();
            assertThrows(ResponseStatusException.class, () ->
                    riderOfferService.acceptOffer(
                            extraRiderId,
                            expiredOfferId,
                            new AuthenticatedUser(extraRiderId, Role.RIDER)
                    ));
            riderOfferRepository.deleteById(expiredOfferId);

            // 5. Verify invariants from PostgreSQL.
            Integer doubleAssigned = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM (
                        SELECT order_id FROM rider_offers
                        WHERE status = 'ACCEPTED' AND order_id = ANY (?)
                        GROUP BY order_id HAVING COUNT(*) > 1
                    ) t
                    """,
                    Integer.class,
                    (Object) orderIds.toArray(new UUID[0])
            );
            Integer duplicateActiveOffers = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM (
                        SELECT order_id FROM rider_offers
                        WHERE status = 'PENDING' AND order_id = ANY (?)
                        GROUP BY order_id HAVING COUNT(*) > 1
                    ) t
                    """,
                    Integer.class,
                    (Object) orderIds.toArray(new UUID[0])
            );
            Integer capacityViolations = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*) FROM rider_profiles
                    WHERE rider_id = ANY (?) AND (active_assignments > max_capacity OR active_assignments < 0)
                    """,
                    Integer.class,
                    (Object) riderIds.toArray(new UUID[0])
            );
            Order reloadedUnpaid = orderRepository.findById(unpaidOrderId).orElseThrow();

            // Log exact final breakdown across all 300 orders (accepted vs waiting/pending/retrying/expired).
            var jobStatusCounts = new java.util.LinkedHashMap<String, Long>();
            jdbcTemplate.query(
                    "SELECT status, COUNT(*) FROM dispatch_jobs WHERE order_id = ANY (?) GROUP BY status ORDER BY status",
                    rs -> { jobStatusCounts.put(rs.getString(1), rs.getLong(2)); },
                    (Object) orderIds.toArray(new UUID[0])
            );
            var offerStatusCounts = new java.util.LinkedHashMap<String, Long>();
            jdbcTemplate.query(
                    "SELECT status, COUNT(*) FROM rider_offers WHERE order_id = ANY (?) GROUP BY status ORDER BY status",
                    rs -> { offerStatusCounts.put(rs.getString(1), rs.getLong(2)); },
                    (Object) orderIds.toArray(new UUID[0])
            );
            System.out.println("SIMULATOR_BREAKDOWN rounds=" + round + " dispatchJobs=" + jobStatusCounts + " riderOffers=" + offerStatusCounts);

            Collections.sort(acceptLatenciesMs);
            long p50 = acceptLatenciesMs.isEmpty() ? 0 : acceptLatenciesMs.get(acceptLatenciesMs.size() / 2);
            long p95 = acceptLatenciesMs.isEmpty() ? 0 : acceptLatenciesMs.get((int) (acceptLatenciesMs.size() * 0.95));
            double throughput = elapsedMs > 0 ? (acceptedCount.get() * 1000.0) / elapsedMs : 0.0;

            System.out.printf(
                    "SIMULATOR_RESULT riders=%d orders=%d accepted=%d conflicts=%d errors=%d locationPings=%d elapsedMs=%d throughputOrdersPerSec=%.2f acceptP50Ms=%d acceptP95Ms=%d doubleAssigned=%d duplicateActiveOffers=%d capacityViolations=%d unpaidRiderId=%s%n",
                    RIDER_COUNT, ORDER_COUNT, acceptedCount.get(), conflictCount.get(), dispatchErrors.get(),
                    locationPings.get(), elapsedMs, throughput, p50, p95,
                    doubleAssigned, duplicateActiveOffers, capacityViolations, reloadedUnpaid.getRiderId()
            );

            assertEquals(0, doubleAssigned, "Double assignment detected");
            assertEquals(0, duplicateActiveOffers, "Duplicate active PENDING offers detected");
            assertEquals(0, capacityViolations, "Rider capacity violation detected");
            assertEquals(null, reloadedUnpaid.getRiderId(), "Unpaid order must never be assigned");
            assertTrue(acceptedCount.get() > 0, "Expected simulator to assign orders");
        } finally {
            // Clean up ONLY simulator-created rows (never truncate or touch existing data).
            if (unpaidOrderId != null) {
                orderIds.add(unpaidOrderId);
            }
            if (!orderIds.isEmpty()) {
                UUID[] orderArr = orderIds.toArray(new UUID[0]);
                jdbcTemplate.update("DELETE FROM rider_offers WHERE order_id = ANY (?)", (Object) orderArr);
                jdbcTemplate.update("DELETE FROM dispatch_jobs WHERE order_id = ANY (?)", (Object) orderArr);
                jdbcTemplate.update("DELETE FROM orders WHERE id = ANY (?)", (Object) orderArr);
            }
            if (!riderIds.isEmpty()) {
                UUID[] riderArr = riderIds.toArray(new UUID[0]);
                jdbcTemplate.update("DELETE FROM rider_profiles WHERE rider_id = ANY (?)", (Object) riderArr);
            }
        }
    }
}
