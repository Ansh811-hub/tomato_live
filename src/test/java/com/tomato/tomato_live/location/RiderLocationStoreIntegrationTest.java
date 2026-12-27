package com.tomato.tomato_live.location;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

@SpringBootTest
class RiderLocationStoreIntegrationTest {

    @Autowired
    private StringRedisTemplate redisTemplate;

    private RiderLocationProperties properties;
    private RiderLocationStore store;
    private final List<UUID> createdRiderIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        properties = new RiderLocationProperties();
        properties.setOfflineThresholdSeconds(60);
        properties.setStateTtlSeconds(120);
        properties.setCleanupBatchSize(500);
        properties.setMaxSearchCandidates(200);
        properties.setKeyPrefix("test:loc:" + UUID.randomUUID() + ":");
        store = new RiderLocationStore(redisTemplate, properties);
    }

    @AfterEach
    void cleanUpIsolatedKeys() {
        for (UUID riderId : createdRiderIds) {
            redisTemplate.delete(store.stateKey(riderId));
        }
        createdRiderIds.clear();
        redisTemplate.delete(List.of(store.geoKey(), store.lastSeenKey(), store.availableKey()));
    }

    @Test
    void firstUpdateWithOmittedAvailabilityShouldDefaultToAvailableAndSetTtl() {
        UUID riderId = trackRider();

        RiderLocationResponse response = store.updateLocation(riderId, 28.6279, 77.3649, null);

        assertEquals(riderId, response.getRiderId());
        assertEquals(28.6279, response.getLatitude());
        assertEquals(77.3649, response.getLongitude());
        assertTrue(response.isAvailable());
        assertTrue(response.isOnline());
        assertNotNull(response.getUpdatedAt());

        assertTrue(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())));
        assertNotNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), riderId.toString()));
        Long ttl = redisTemplate.getExpire(store.stateKey(riderId));
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= 120);
    }

    @Test
    void omittedAvailabilityShouldPreservePreviousAvailability() {
        UUID riderId = trackRider();

        store.updateLocation(riderId, 28.6279, 77.3649, false);
        assertFalse(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())));

        // Omitted available must preserve false while updating location and keeping rider online.
        RiderLocationResponse updated = store.updateLocation(riderId, 28.6300, 77.3700, null);
        assertFalse(updated.isAvailable());
        assertTrue(updated.isOnline());
        assertEquals(28.6300, updated.getLatitude());
        assertEquals(77.3700, updated.getLongitude());
        assertFalse(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())));
        assertNotNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), riderId.toString()));

        // Explicit true re-adds rider to riders:available.
        RiderLocationResponse reEnabled = store.updateLocation(riderId, 28.6310, 77.3710, true);
        assertTrue(reEnabled.isAvailable());
        assertTrue(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())));
    }

    @Test
    void nearbySearchShouldFilterOfflineUnavailableAndOutOfRangeRidersSortedByDistance() {
        UUID nearRider = trackRider();
        UUID midRider = trackRider();
        UUID busyRider = trackRider();
        UUID staleRider = trackRider();
        UUID farRider = trackRider();

        // Origin: Sector 62, Noida
        double originLat = 28.6279;
        double originLng = 77.3649;

        store.updateLocation(nearRider, 28.6285, 77.3655, true);  // ~0.1 km
        store.updateLocation(midRider, 28.6380, 77.3700, true);   // ~1.2 km
        store.updateLocation(busyRider, 28.6280, 77.3650, false); // ~0.02 km, unavailable
        store.updateLocation(staleRider, 28.6281, 77.3651, true); // ~0.03 km, will be marked >60s old
        store.updateLocation(farRider, 28.7500, 77.5000, true);   // ~18.9 km, outside radius

        Instant redisNow = store.currentRedisTime();
        long staleScore = redisNow.toEpochMilli() - 61_000L;
        redisTemplate.opsForZSet().add(store.lastSeenKey(), staleRider.toString(), staleScore);
        redisTemplate.opsForHash().put(store.stateKey(staleRider), "updatedAt", Long.toString(staleScore));

        List<NearbyRider> nearby = store.findNearbyAvailableRiders(originLat, originLng, 5.0, 10, redisNow);

        assertEquals(2, nearby.size());
        assertEquals(nearRider, nearby.get(0).riderId());
        assertEquals(midRider, nearby.get(1).riderId());
        assertTrue(nearby.get(0).distanceKm() < nearby.get(1).distanceKm());

        // Offline rider is detected independently without running cleanup.
        Optional<RiderLocationResponse> staleState = store.findLatestLocation(staleRider, redisNow);
        assertTrue(staleState.isPresent());
        assertFalse(staleState.get().isOnline());
    }

    @Test
    void evictStaleRidersShouldRemoveOnlyExpiredRidersAndPreserveRecentUpdates() {
        UUID freshRider = trackRider();
        UUID boundaryOnlineRider = trackRider();
        UUID expiredRider = trackRider();

        store.updateLocation(freshRider, 28.6279, 77.3649, true);
        store.updateLocation(boundaryOnlineRider, 28.6280, 77.3650, true);
        store.updateLocation(expiredRider, 28.6281, 77.3651, true);

        Instant now = store.currentRedisTime();
        // Exactly 60s old is still online; 60.001s old is expired.
        redisTemplate.opsForZSet().add(store.lastSeenKey(), boundaryOnlineRider.toString(), now.toEpochMilli() - 60_000L);
        redisTemplate.opsForZSet().add(store.lastSeenKey(), expiredRider.toString(), now.toEpochMilli() - 60_001L);

        long removed = store.evictStaleRiders(now);
        assertEquals(1L, removed);

        assertNotNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), freshRider.toString()));
        assertNotNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), boundaryOnlineRider.toString()));
        assertNull(redisTemplate.opsForZSet().score(store.lastSeenKey(), expiredRider.toString()));
        assertFalse(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(store.availableKey(), expiredRider.toString())));
        assertNull(redisTemplate.opsForGeo().position(store.geoKey(), expiredRider.toString()).get(0));
    }

    @Test
    void olderClockTimestampMustNotOverwriteNewerStoredLocation() {
        UUID riderId = trackRider();

        // Seed a state timestamp 30 seconds in the future (simulating Redis clock stepping back).
        Instant future = store.currentRedisTime().plusSeconds(30);
        redisTemplate.opsForHash().putAll(store.stateKey(riderId), java.util.Map.of(
                "lat", "28.6500",
                "lng", "77.4000",
                "available", "false",
                "updatedAt", Long.toString(future.toEpochMilli())
        ));

        RiderLocationResponse result = store.updateLocation(riderId, 28.6000, 77.3000, true);

        assertEquals(future.toEpochMilli(), result.getUpdatedAt().toEpochMilli());
        assertEquals(28.6500, result.getLatitude());
        assertEquals(77.4000, result.getLongitude());
        assertFalse(result.isAvailable());
    }

    @Test
    void concurrentUpdatesFromSameRiderShouldRemainConsistent() throws Exception {
        UUID riderId = trackRider();
        int threadCount = 8;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        try {
            List<Future<RiderLocationResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return store.updateLocation(
                            riderId,
                            28.6200 + (idx * 0.001),
                            77.3600 + (idx * 0.001),
                            idx % 2 == 0
                    );
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            for (Future<RiderLocationResponse> future : futures) {
                assertNotNull(future.get(10, TimeUnit.SECONDS).getUpdatedAt());
            }
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        Instant now = store.currentRedisTime();
        RiderLocationResponse latest = store.findLatestLocation(riderId, now).orElseThrow();
        boolean inAvailable = Boolean.TRUE.equals(
                redisTemplate.opsForSet().isMember(store.availableKey(), riderId.toString())
        );
        Double score = redisTemplate.opsForZSet().score(store.lastSeenKey(), riderId.toString());
        assertNotNull(score);

        // No torn state between Hash, ZSET last_seen, and SET availability.
        assertEquals(latest.isAvailable(), inAvailable);
        assertEquals(latest.getUpdatedAt().toEpochMilli(), score.longValue());
    }

    private UUID trackRider() {
        UUID id = UUID.randomUUID();
        createdRiderIds.add(id);
        return id;
    }
}
