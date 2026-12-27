package com.tomato.tomato_live.service;

import com.tomato.tomato_live.repository.RiderProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

@Service
public class DispatchWorkerService {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorkerService.class);
    private static final int AVAILABILITY_RECONCILE_BATCH_SIZE = 100;

    private final DispatchService dispatchService;
    private final RiderLocationService riderLocationService;
    private final RiderProfileRepository riderProfileRepository;

    public DispatchWorkerService(
            DispatchService dispatchService,
            RiderLocationService riderLocationService,
            RiderProfileRepository riderProfileRepository) {
        this.dispatchService = dispatchService;
        this.riderLocationService = riderLocationService;
        this.riderProfileRepository = riderProfileRepository;
    }

    /**
     * Executes one bounded worker cycle: expires overdue offers first (so orders
     * are immediately re-queued), claims and processes pending/retryable dispatch jobs,
     * reconciles unavailable riders into Redis (without modifying coordinates or freshness),
     * and evicts stale riders from Redis. Safe across multiple independent worker instances.
     */
    public DispatchCycleResult runOnce() {
        return runOnce(() -> true);
    }

    /**
     * Executes one bounded worker cycle, stopping between steps (never interrupting an
     * active database transaction) if shouldContinue returns false during graceful shutdown.
     */
    public DispatchCycleResult runOnce(BooleanSupplier shouldContinue) {
        int expiredOffers = 0;
        int processedJobs = 0;
        int reconciledUnavailable = 0;
        long evictedRiders = 0L;

        if (!shouldContinue.getAsBoolean()) {
            return new DispatchCycleResult(0, 0, 0L);
        }
        expiredOffers = dispatchService.expirePendingOffers();

        if (!shouldContinue.getAsBoolean()) {
            return new DispatchCycleResult(expiredOffers, 0, 0L);
        }
        processedJobs = dispatchService.processPendingDispatchJobs();

        if (!shouldContinue.getAsBoolean()) {
            return new DispatchCycleResult(expiredOffers, processedJobs, 0L);
        }
        reconciledUnavailable = reconcileUnavailableRiders();

        if (!shouldContinue.getAsBoolean()) {
            return new DispatchCycleResult(expiredOffers, processedJobs, 0L);
        }
        try {
            evictedRiders = riderLocationService.evictStaleRiders();
        } catch (RuntimeException ex) {
            log.warn("Stale rider cleanup skipped due to transient Redis error");
        }

        if (expiredOffers > 0 || processedJobs > 0 || reconciledUnavailable > 0 || evictedRiders > 0) {
            log.info("Dispatch worker cycle completed: expiredOffers={}, processedJobs={}, reconciledUnavailable={}, evictedRiders={}",
                    expiredOffers, processedJobs, reconciledUnavailable, evictedRiders);
        }

        return new DispatchCycleResult(expiredOffers, processedJobs, evictedRiders);
    }

    /**
     * Ensures riders who are at max capacity or dispatch-disabled in PostgreSQL are
     * marked unavailable in Redis without touching coordinates, updatedAt, or last_seen.
     * Never forces available=true so manual rider breaks are preserved.
     */
    private int reconcileUnavailableRiders() {
        try {
            List<UUID> unavailableRiderIds = riderProfileRepository.findUnavailableRiderIds(
                    PageRequest.of(0, AVAILABILITY_RECONCILE_BATCH_SIZE)
            );
            for (UUID riderId : unavailableRiderIds) {
                riderLocationService.syncAvailabilityBestEffort(riderId, false);
            }
            return unavailableRiderIds.size();
        } catch (RuntimeException ex) {
            log.warn("Rider availability reconciliation skipped due to transient error");
            return 0;
        }
    }

    public record DispatchCycleResult(int expiredOffers, int processedJobs, long evictedRiders) {
    }
}
