package com.tomato.tomato_live.location;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest
class RiderLocationHardeningIntegrationTest {

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final List<CleanupTarget> cleanupTargets = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void cleanUpOnlyCreatedKeys() {
        for (CleanupTarget target : cleanupTargets) {
            for (UUID riderId : target.riderIds) {
                redisTemplate.delete(target.store.stateKey(riderId));
            }
            redisTemplate.delete(List.of(
                    target.store.geoKey(),
                    target.store.lastSeenKey(),
                    target.store.availableKey()
            ));
        }
        cleanupTargets.clear();
    }

    @Test
    void largePopulationSearchShouldStayBoundedOrderedAndExcludeBusyAndStaleRiders() {
        RiderLocationStore store = createStore("test:hard:large:" + UUID.randomUUID() + ":", 60, 120, 500, 200);
        CleanupTarget target = trackTarget(store);

        double originLat = 28.6279;
        double originLng = 77.3649;
        Instant now = store.currentRedisTime();
        long staleMs = now.toEpochMilli() - 75_000L;

        Set<UUID> busyIds = new HashSet<>();
        Set<UUID> staleIds = new HashSet<>();
        int totalRiders = 260;

        for (int i = 0; i < totalRiders; i++) {
            UUID riderId = UUID.randomUUID();
            target.riderIds.add(riderId);

            // Spread riders radially within ~3.5 km of Sector 62.
            double lat = originLat + (i * 0.00012);
            double lng = originLng + (i * 0.00005);
            boolean available = (i % 5 != 0); // 20% unavailable

            store.updateLocation(riderId, lat, lng, available);

            if (!available) {
                busyIds.add(riderId);
            } else if (i % 7 == 0) {
                // Mark ~14% of riders stale without running cleanup.
                redisTemplate.opsForZSet().add(store.lastSeenKey(), riderId.toString(), staleMs);
                redisTemplate.opsForHash().put(store.stateKey(riderId), "updatedAt", Long.toString(staleMs));
                staleIds.add(riderId);
            }
        }

        // Request more than maxSearchCandidates (200); result must remain strictly bounded.
        List<NearbyRider> capped = store.findNearbyAvailableRiders(originLat, originLng, 10.0, 250, now);
        assertFalse(capped.isEmpty());
        assertTrue(capped.size() <= 200);
        assertSortedAndValid(capped, busyIds, staleIds);

        // Request smaller limit (10); must return exact count sorted ascending.
        List<NearbyRider> topTen = store.findNearbyAvailableRiders(originLat, originLng, 10.0, 10, now);
        assertEquals(10, topTen.size());
        assertSortedAndValid(topTen, busyIds, staleIds);
    }

    @Test
    void cleanupShouldRespectConfiguredBatchLimitAndDrainIncrementally() {
        int batchSize = 5;
        RiderLocationStore store = createStore("test:hard:batch:" + UUID.randomUUID() + ":", 60, 120, batchSize, 200);
        CleanupTarget target = trackTarget(store);

        Instant now = store.currentRedisTime();
        long staleMs = now.toEpochMilli() - 65_000L;

        int staleCount = 13;
        for (int i = 0; i < staleCount; i++) {
            UUID riderId = UUID.randomUUID();
            target.riderIds.add(riderId);
            store.updateLocation(riderId, 28.6279 + i * 0.0001, 77.3649, true);
            redisTemplate.opsForZSet().add(store.lastSeenKey(), riderId.toString(), staleMs - i);
        }

        UUID freshRider = UUID.randomUUID();
        target.riderIds.add(freshRider);
        store.updateLocation(freshRider, 28.6279, 77.3649, true);

        assertEquals(5L, store.evictStaleRiders(now));
        assertEquals(9L, redisTemplate.opsForZSet().zCard(store.lastSeenKey())); // 8 stale + 1 fresh

        assertEquals(5L, store.evictStaleRiders(now));
        assertEquals(4L, redisTemplate.opsForZSet().zCard(store.lastSeenKey())); // 3 stale + 1 fresh

        assertEquals(3L, store.evictStaleRiders(now));
        assertEquals(1L, redisTemplate.opsForZSet().zCard(store.lastSeenKey())); // only fresh remains

        assertEquals(0L, store.evictStaleRiders(now));
        assertNotNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), freshRider.toString()));
        assertTrue(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), freshRider.toString())));
    }

    @Test
    void concurrentCleanupAndLocationUpdatesShouldNeverEvictRefreshedRidersOrCorruptState() throws Exception {
        RiderLocationStore store = createStore("test:hard:race:" + UUID.randomUUID() + ":", 60, 120, 500, 200);
        CleanupTarget target = trackTarget(store);

        Instant baseTime = store.currentRedisTime();
        long staleMs = baseTime.toEpochMilli() - 70_000L;

        List<UUID> refreshedRiders = new ArrayList<>();
        List<UUID> abandonedStaleRiders = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            UUID riderId = UUID.randomUUID();
            target.riderIds.add(riderId);
            store.updateLocation(riderId, 28.6200, 77.3600, true);
            redisTemplate.opsForZSet().add(store.lastSeenKey(), riderId.toString(), staleMs);
            redisTemplate.opsForHash().put(store.stateKey(riderId), "updatedAt", Long.toString(staleMs));
            refreshedRiders.add(riderId);
        }

        for (int i = 0; i < 6; i++) {
            UUID riderId = UUID.randomUUID();
            target.riderIds.add(riderId);
            store.updateLocation(riderId, 28.6210, 77.3610, true);
            redisTemplate.opsForZSet().add(store.lastSeenKey(), riderId.toString(), staleMs);
            redisTemplate.opsForHash().put(store.stateKey(riderId), "updatedAt", Long.toString(staleMs));
            abandonedStaleRiders.add(riderId);
        }

        int totalThreads = refreshedRiders.size() + 3; // 6 updaters + 3 concurrent cleanup callers
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(totalThreads);

        try {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < refreshedRiders.size(); i++) {
                UUID riderId = refreshedRiders.get(i);
                double lat = 28.6300 + (i * 0.0005);
                double lng = 77.3700 + (i * 0.0005);
                boolean nextAvailable = (i % 2 == 0);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    store.updateLocation(riderId, lat, lng, nextAvailable);
                    return null;
                }));
            }

            for (int i = 0; i < 3; i++) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    store.evictStaleRiders(store.currentRedisTime());
                    return null;
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        // Run one deterministic final sweep so abandoned stale riders are definitely cleaned up.
        Instant after = store.currentRedisTime();
        store.evictStaleRiders(after);

        for (UUID riderId : refreshedRiders) {
            Optional<RiderLocationResponse> latestOpt = store.findLatestLocation(riderId, after);
            assertTrue(latestOpt.isPresent(), "Refreshed rider state missing: " + riderId);
            RiderLocationResponse latest = latestOpt.get();
            assertTrue(latest.isOnline(), "Refreshed rider must remain online: " + riderId);

            Double score = redisTemplate.opsForZSet().score(store.lastSeenKey(), riderId.toString());
            assertNotNull(score, "Refreshed rider must not be evicted from last_seen: " + riderId);
            assertEquals(latest.getUpdatedAt().toEpochMilli(), score.longValue());

            List<org.springframework.data.geo.Point> positions =
                    redisTemplate.opsForGeo().position(store.geoKey(), riderId.toString());
            assertNotNull(positions);
            assertNotNull(positions.get(0), "Refreshed rider must remain in geo set: " + riderId);

            boolean inAvailable = Boolean.TRUE.equals(
                    redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())
            );
            assertEquals(latest.isAvailable(), inAvailable, "Availability set mismatch for: " + riderId);
        }

        for (UUID staleId : abandonedStaleRiders) {
            assertNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), staleId.toString()));
            assertFalse(Boolean.TRUE.equals(
                    redisTemplate.opsForSet().isMember(store.availableKey(), staleId.toString())
            ));
            assertNull(redisTemplate.opsForGeo().position(store.geoKey(), staleId.toString()).get(0));
        }
    }

    @Test
    void twoStoreInstancesSharingSamePrefixShouldShareStateConsistently() {
        String sharedPrefix = "test:hard:shared:" + UUID.randomUUID() + ":";
        RiderLocationStore instanceA = createStore(sharedPrefix, 60, 120, 500, 200);
        RiderLocationStore instanceB = createStore(sharedPrefix, 60, 120, 500, 200);
        CleanupTarget target = trackTarget(instanceA);

        UUID riderId = UUID.randomUUID();
        target.riderIds.add(riderId);

        instanceA.updateLocation(riderId, 28.6279, 77.3649, true);
        Instant now = instanceB.currentRedisTime();

        // Instance B immediately reads update written by Instance A.
        Optional<RiderLocationResponse> seenByB = instanceB.findLatestLocation(riderId, now);
        assertTrue(seenByB.isPresent());
        assertTrue(seenByB.get().isAvailable());
        assertTrue(seenByB.get().isOnline());

        // Instance B toggles availability off; Instance A sees it removed from nearby search.
        instanceB.updateLocation(riderId, 28.6280, 77.3650, false);
        assertTrue(instanceA.findNearbyAvailableRiders(28.6279, 77.3649, 5.0, 10, now).isEmpty());
        assertFalse(instanceA.findLatestLocation(riderId, now).orElseThrow().isAvailable());

        // Instance A evicts stale rider written by Instance B.
        long staleMs = now.toEpochMilli() - 65_000L;
        redisTemplate.opsForZSet().add(instanceB.lastSeenKey(), riderId.toString(), staleMs);
        assertEquals(1L, instanceA.evictStaleRiders(now));
        assertNull(redisTemplate.opsForZSet().score(instanceB.lastSeenKey(), riderId.toString()));
    }

    @Test
    void differentKeyPrefixesShouldBeCompletelyIsolated() {
        RiderLocationStore storeA = createStore("test:hard:isoA:" + UUID.randomUUID() + ":", 60, 120, 500, 200);
        RiderLocationStore storeB = createStore("test:hard:isoB:" + UUID.randomUUID() + ":", 60, 120, 500, 200);
        CleanupTarget targetA = trackTarget(storeA);
        CleanupTarget targetB = trackTarget(storeB);

        UUID riderA = UUID.randomUUID();
        UUID riderB = UUID.randomUUID();
        targetA.riderIds.add(riderA);
        targetB.riderIds.add(riderB);

        storeA.updateLocation(riderA, 28.6279, 77.3649, true);
        storeB.updateLocation(riderB, 28.6279, 77.3649, true);

        Instant now = storeA.currentRedisTime();
        assertTrue(storeB.findLatestLocation(riderA, now).isEmpty());
        assertTrue(storeA.findLatestLocation(riderB, now).isEmpty());

        List<NearbyRider> fromA = storeA.findNearbyAvailableRiders(28.6279, 77.3649, 5.0, 10, now);
        assertEquals(1, fromA.size());
        assertEquals(riderA, fromA.get(0).riderId());

        List<NearbyRider> fromB = storeB.findNearbyAvailableRiders(28.6279, 77.3649, 5.0, 10, now);
        assertEquals(1, fromB.size());
        assertEquals(riderB, fromB.get(0).riderId());

        // Evicting stale rider in A must not touch B.
        redisTemplate.opsForZSet().add(storeA.lastSeenKey(), riderA.toString(), now.toEpochMilli() - 70_000L);
        assertEquals(1L, storeA.evictStaleRiders(now));
        assertNotNull(redisTemplate.opsForZSet().score(storeB.lastSeenKey(), riderB.toString()));
    }

    @Test
    void invalidSearchInputsShouldReturnEmptyWithoutCallingRedis() {
        StringRedisTemplate mockTemplate = mock(StringRedisTemplate.class);
        RiderLocationProperties props = new RiderLocationProperties();
        RiderLocationStore store = new RiderLocationStore(mockTemplate, props);
        Instant now = Instant.now();

        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, 5.0, 0, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, 5.0, -5, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, 0.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, -1.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, Double.NaN, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 77.3, Double.POSITIVE_INFINITY, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(91.0, 77.3, 5.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(-91.0, 77.3, 5.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(Double.NaN, 77.3, 5.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, 181.0, 5.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, -181.0, 5.0, 10, now).isEmpty());
        assertTrue(store.findNearbyAvailableRiders(28.6, Double.NEGATIVE_INFINITY, 5.0, 10, now).isEmpty());

        verifyNoInteractions(mockTemplate);
    }

    private void assertSortedAndValid(List<NearbyRider> riders, Set<UUID> busyIds, Set<UUID> staleIds) {
        double prevDistance = -1.0;
        for (NearbyRider rider : riders) {
            assertFalse(busyIds.contains(rider.riderId()), "Busy rider returned: " + rider.riderId());
            assertFalse(staleIds.contains(rider.riderId()), "Stale rider returned: " + rider.riderId());
            assertTrue(rider.distanceKm() >= prevDistance, "Results not sorted ascending by distance");
            prevDistance = rider.distanceKm();
        }
    }

    private RiderLocationStore createStore(
            String prefix,
            long offlineSeconds,
            long stateTtlSeconds,
            int cleanupBatchSize,
            int maxSearchCandidates) {
        RiderLocationProperties props = new RiderLocationProperties();
        props.setKeyPrefix(prefix);
        props.setOfflineThresholdSeconds(offlineSeconds);
        props.setStateTtlSeconds(stateTtlSeconds);
        props.setCleanupBatchSize(cleanupBatchSize);
        props.setMaxSearchCandidates(maxSearchCandidates);
        return new RiderLocationStore(redisTemplate, props);
    }

    private CleanupTarget trackTarget(RiderLocationStore store) {
        CleanupTarget target = new CleanupTarget(store);
        cleanupTargets.add(target);
        return target;
    }

    private static final class CleanupTarget {
        private final RiderLocationStore store;
        private final List<UUID> riderIds = Collections.synchronizedList(new ArrayList<>());

        private CleanupTarget(RiderLocationStore store) {
            this.store = store;
        }
    }
}
