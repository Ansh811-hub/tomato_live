package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.dto.UpdateRiderLocationRequest;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.location.RiderLocationUnavailableException;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import io.lettuce.core.RedisCommandTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class RiderLocationService {

    private static final Logger log = LoggerFactory.getLogger(RiderLocationService.class);
    private static final String UNAVAILABLE_MESSAGE = "Location service is temporarily unavailable";

    private final RiderLocationStore riderLocationStore;
    private final OrderRepository orderRepository;
    private final OrderTrackingEventPublisher trackingEventPublisher;
    private final EtaEstimator etaEstimator;
    private final RiderProfileService riderProfileService;

    public RiderLocationService(
            RiderLocationStore riderLocationStore,
            OrderRepository orderRepository,
            OrderTrackingEventPublisher trackingEventPublisher,
            EtaEstimator etaEstimator,
            RiderProfileService riderProfileService) {
        this.riderLocationStore = riderLocationStore;
        this.orderRepository = orderRepository;
        this.trackingEventPublisher = trackingEventPublisher;
        this.etaEstimator = etaEstimator;
        this.riderProfileService = riderProfileService;
    }

    public RiderLocationResponse updateLocation(
            UUID riderId,
            UpdateRiderLocationRequest request,
            AuthenticatedUser actor) {

        if (actor == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required or token is invalid"
            );
        }

        if (actor.role() != Role.RIDER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only riders can update rider location"
            );
        }

        if (riderId == null || !actor.id().equals(riderId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You do not have permission to update this rider's location"
            );
        }

        // Persist explicit manual pause/resume in PostgreSQL; never let an at-capacity rider enter riders:available.
        final Boolean effectiveAvailable = request.getAvailable() != null
                ? riderProfileService.updateManualPause(riderId, !request.getAvailable())
                : null;

        RiderLocationResponse response = executeRedisOperation(() -> riderLocationStore.updateLocation(
                riderId,
                request.getLatitude(),
                request.getLongitude(),
                effectiveAvailable
        ));

        publishLocationUpdateBestEffort(riderId, response);
        return response;
    }

    private void publishLocationUpdateBestEffort(UUID riderId, RiderLocationResponse location) {
        try {
            // Skip PostgreSQL lookup for riders known to have no active orders.
            Optional<Boolean> hint = Optional.empty();
            try {
                hint = riderLocationStore.getActiveOrderHint(riderId);
            } catch (RuntimeException ex) {
                log.debug("Active-order hint lookup failed for riderId={}; falling back to PostgreSQL", riderId);
            }
            if (hint.isPresent() && !hint.get()) {
                return;
            }

            List<Order> activeOrders = orderRepository.findActiveOrdersByRiderId(riderId);
            try {
                if (!activeOrders.isEmpty()) {
                    riderLocationStore.setActiveOrderHint(riderId, true);
                } else if (hint.isPresent() && hint.get()) {
                    // Clear stale "1" hint without risking writing a stale "0" over a concurrent assignment.
                    riderLocationStore.invalidateActiveOrderHint(riderId);
                } else {
                    riderLocationStore.setActiveOrderHint(riderId, false);
                }
            } catch (RuntimeException ex) {
                log.debug("Failed to update active-order hint for riderId={}", riderId);
            }
            for (Order order : activeOrders) {
                TrackingEvent event = new TrackingEvent(
                        UUID.randomUUID().toString(),
                        "LOCATION_UPDATE",
                        order.getId(),
                        order.getStatus(),
                        riderId,
                        location.isOnline(),
                        location.getLatitude(),
                        location.getLongitude(),
                        etaEstimator.estimate(order, Optional.of(location), location.getUpdatedAt()),
                        location.getUpdatedAt()
                );
                trackingEventPublisher.publishNow(order.getId(), event);
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to publish location tracking events for riderId={}", riderId, ex);
        }
    }

    public void markHasActiveOrderBestEffort(UUID riderId) {
        try {
            riderLocationStore.setActiveOrderHint(riderId, true);
        } catch (RuntimeException ex) {
            log.debug("Failed to mark active-order hint for riderId={}", riderId);
        }
    }

    public void invalidateActiveOrderHintBestEffort(UUID riderId) {
        try {
            riderLocationStore.invalidateActiveOrderHint(riderId);
        } catch (RuntimeException ex) {
            log.debug("Failed to invalidate active-order hint for riderId={}", riderId);
        }
    }

    /**
     * Internal read for latest rider state, enforcing the 60-second offline cutoff
     * using Redis TIME rather than relying on Hash TTL expiration.
     */
    public Optional<RiderLocationResponse> getLatestLocation(UUID riderId) {
        return executeRedisOperation(() -> {
            Instant referenceTime = riderLocationStore.currentRedisTime();
            return riderLocationStore.findLatestLocation(riderId, referenceTime);
        });
    }

    public Optional<RiderLocationResponse> getLatestLocation(UUID riderId, Instant referenceTime) {
        return executeRedisOperation(() -> riderLocationStore.findLatestLocation(riderId, referenceTime));
    }

    /**
     * Internal nearby-rider query for future M4 dispatch.
     * Independently filters out riders older than the 60-second offline threshold.
     */
    public List<NearbyRider> findNearbyAvailableRiders(
            double latitude,
            double longitude,
            double radiusKm,
            int limit) {
        return executeRedisOperation(() -> {
            Instant referenceTime = riderLocationStore.currentRedisTime();
            return riderLocationStore.findNearbyAvailableRiders(
                    latitude,
                    longitude,
                    radiusKm,
                    limit,
                    referenceTime
            );
        });
    }

    public List<NearbyRider> findNearbyAvailableRiders(
            double latitude,
            double longitude,
            double radiusKm,
            int limit,
            Instant referenceTime) {
        return executeRedisOperation(() -> riderLocationStore.findNearbyAvailableRiders(
                latitude,
                longitude,
                radiusKm,
                limit,
                referenceTime
        ));
    }

    /**
     * Explicit, idempotent stale-rider eviction intended for an independent worker
     * or external cron job rather than @Scheduled inside API instances.
     */
    public long evictStaleRiders() {
        return executeRedisOperation(() -> {
            Instant referenceTime = riderLocationStore.currentRedisTime();
            return riderLocationStore.evictStaleRiders(referenceTime);
        });
    }

    public long evictStaleRiders(Instant referenceTime) {
        return executeRedisOperation(() -> riderLocationStore.evictStaleRiders(referenceTime));
    }

    /**
     * Best-effort availability synchronization after a PostgreSQL assignment/release commits.
     * Never throws so a transient Redis outage cannot corrupt committed database state.
     */
    public void syncAvailabilityBestEffort(UUID riderId, boolean available) {
        try {
            riderLocationStore.updateAvailabilityIfPresent(riderId, available);
        } catch (RuntimeException ex) {
            log.warn("Failed to sync rider availability to Redis for riderId={}, available={}",
                    riderId, available, ex);
        }
    }

    private <T> T executeRedisOperation(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RedisConnectionFailureException
                 | QueryTimeoutException
                 | RedisCommandTimeoutException ex) {
            throw new RiderLocationUnavailableException(UNAVAILABLE_MESSAGE, ex);
        } catch (RedisSystemException ex) {
            if (isTimeoutOrConnectionCause(ex)) {
                throw new RiderLocationUnavailableException(UNAVAILABLE_MESSAGE, ex);
            }
            throw ex;
        }
    }

    private boolean isTimeoutOrConnectionCause(Throwable throwable) {
        Throwable current = throwable.getCause();
        while (current != null) {
            if (current instanceof RedisCommandTimeoutException
                    || current instanceof RedisConnectionFailureException
                    || current instanceof QueryTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
