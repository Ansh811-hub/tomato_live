package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dispatch.DispatchProperties;
import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.entity.DispatchJob;
import com.tomato.tomato_live.entity.DispatchJobStatus;
import com.tomato.tomato_live.entity.OfferStatus;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.location.RiderLocationUnavailableException;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);

    private final DispatchJobRepository dispatchJobRepository;
    private final RiderOfferRepository riderOfferRepository;
    private final RiderProfileRepository riderProfileRepository;
    private final OrderRepository orderRepository;
    private final RiderProfileService riderProfileService;
    private final RiderLocationService riderLocationService;
    private final DispatchProperties properties;
    private final TransactionTemplate transactionTemplate;

    public DispatchService(
            DispatchJobRepository dispatchJobRepository,
            RiderOfferRepository riderOfferRepository,
            RiderProfileRepository riderProfileRepository,
            OrderRepository orderRepository,
            RiderProfileService riderProfileService,
            RiderLocationService riderLocationService,
            DispatchProperties properties,
            PlatformTransactionManager transactionManager) {
        this.dispatchJobRepository = dispatchJobRepository;
        this.riderOfferRepository = riderOfferRepository;
        this.riderProfileRepository = riderProfileRepository;
        this.orderRepository = orderRepository;
        this.riderProfileService = riderProfileService;
        this.riderLocationService = riderLocationService;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Atomically records a dispatch job in the caller's transaction when an order becomes READY.
     * Safe against duplicate READY events due to uk_dispatch_jobs_order_id.
     */
    @Transactional
    public void enqueueDispatchJob(Order order, Instant now) {
        if (dispatchJobRepository.existsByOrderId(order.getId())) {
            return;
        }

        double pickupLat = order.getPickupLatitude() != null
                ? order.getPickupLatitude()
                : properties.getDefaultPickupLatitude();
        double pickupLng = order.getPickupLongitude() != null
                ? order.getPickupLongitude()
                : properties.getDefaultPickupLongitude();

        DispatchJob job = new DispatchJob(
                order.getId(),
                pickupLat,
                pickupLng,
                properties.getMaxAttempts(),
                properties.getInitialRadiusKm(),
                now
        );

        try {
            dispatchJobRepository.saveAndFlush(job);
            log.info("Enqueued dispatch job for orderId={}, radiusKm={}", order.getId(), job.getCurrentRadiusKm());
        } catch (DataIntegrityViolationException ex) {
            log.debug("Dispatch job already exists for orderId={}", order.getId());
        }
    }

    /**
     * Cancels pending offers and marks any non-terminal dispatch job as CANCELLED
     * inside the order cancellation transaction.
     */
    @Transactional
    public void handleOrderCancelled(Order order, Instant now) {
        List<RiderOffer> pendingOffers = riderOfferRepository.findByOrderIdAndStatus(
                order.getId(),
                OfferStatus.PENDING
        );
        for (RiderOffer offer : pendingOffers) {
            offer.setStatus(OfferStatus.CANCELLED);
            offer.setRespondedAt(now);
            riderOfferRepository.saveAndFlush(offer);
        }

        dispatchJobRepository.findByOrderIdForUpdate(order.getId()).ifPresent(job -> {
            if (job.getStatus() != DispatchJobStatus.ASSIGNED
                    && job.getStatus() != DispatchJobStatus.CANCELLED) {
                job.setStatus(DispatchJobStatus.CANCELLED);
                job.setUpdatedAt(now);
                dispatchJobRepository.saveAndFlush(job);
            }
        });
    }

    /**
     * Expires a bounded batch of overdue PENDING offers and re-queues their orders'
     * dispatch jobs so the next eligible rider can be offered promptly.
     */
    public int expirePendingOffers() {
        return expirePendingOffers(Instant.now());
    }

    public int expirePendingOffers(Instant now) {
        List<UUID> offerIds = transactionTemplate.execute(status ->
                riderOfferRepository.findExpiredPendingOfferIds(now, properties.getOfferExpiryBatchSize())
        );

        if (offerIds == null || offerIds.isEmpty()) {
            return 0;
        }

        int expiredCount = 0;
        for (UUID offerId : offerIds) {
            try {
                Boolean expired = transactionTemplate.execute(status -> expireSingleOffer(offerId, now));
                if (Boolean.TRUE.equals(expired)) {
                    expiredCount++;
                }
            } catch (RuntimeException ex) {
                log.error("Unexpected error while expiring offerId={}", offerId, ex);
            }
        }
        return expiredCount;
    }

    /**
     * Claims a bounded batch of pending/retryable dispatch jobs with SKIP LOCKED
     * leases and dispatches each in its own short transaction.
     */
    public int processPendingDispatchJobs() {
        return processPendingDispatchJobs(Instant.now());
    }

    public int processPendingDispatchJobs(Instant now) {
        List<UUID> claimedJobIds = claimPendingJobIds(now);
        if (claimedJobIds.isEmpty()) {
            return 0;
        }

        int processed = 0;
        for (UUID jobId : claimedJobIds) {
            try {
                dispatchSingleJob(jobId, now);
                processed++;
            } catch (RuntimeException ex) {
                log.error("Unexpected error while processing dispatch jobId={}", jobId, ex);
            }
        }
        return processed;
    }

    /**
     * Dispatches a single job idempotently under strict lock order:
     * orders -> rider_profiles -> rider_offers -> dispatch_jobs.
     */
    public Optional<RiderOffer> dispatchSingleJob(UUID jobId) {
        return dispatchSingleJob(jobId, Instant.now());
    }

    public Optional<RiderOffer> dispatchSingleJob(UUID jobId, Instant now) {
        Optional<UUID> orderIdOpt = dispatchJobRepository.findById(jobId).map(DispatchJob::getOrderId);
        if (orderIdOpt.isEmpty()) {
            return Optional.empty();
        }
        UUID orderId = orderIdOpt.get();

        return transactionTemplate.execute(status -> {
            // Lock order step 1: orders
            Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
            // Lock order step 4 (no profile/offer locked yet): dispatch_jobs
            DispatchJob job = dispatchJobRepository.findByIdForUpdate(jobId).orElse(null);
            if (job == null) {
                return Optional.empty();
            }

            if (job.getStatus() != DispatchJobStatus.PENDING
                    && job.getStatus() != DispatchJobStatus.RETRY_WAIT) {
                return Optional.empty();
            }

            if (order == null || order.getStatus() != OrderStatus.READY) {
                job.setStatus(DispatchJobStatus.CANCELLED);
                job.setLastError("Order is no longer READY for dispatch");
                job.setUpdatedAt(now);
                dispatchJobRepository.saveAndFlush(job);
                return Optional.empty();
            }

            // Defense in depth: never dispatch an unpaid or refunded order through any path.
            if (order.getPaymentStatus() != OrderPaymentStatus.PAID) {
                if (order.getPaymentStatus() == OrderPaymentStatus.REFUNDED
                        || order.getPaymentStatus() == OrderPaymentStatus.REFUND_PENDING) {
                    job.setStatus(DispatchJobStatus.CANCELLED);
                    job.setLastError("Order payment is refunded or pending refund");
                    job.setUpdatedAt(now);
                    dispatchJobRepository.saveAndFlush(job);
                } else {
                    scheduleRetryOrFail(job, now, "Order payment is not PAID");
                }
                return Optional.empty();
            }

            if (order.getRiderId() != null) {
                job.setStatus(DispatchJobStatus.ASSIGNED);
                job.setLastError(null);
                job.setUpdatedAt(now);
                dispatchJobRepository.saveAndFlush(job);
                return Optional.empty();
            }

            // Expire any stale pending offers or wait on an active unexpired offer.
            List<RiderOffer> pendingOffers = riderOfferRepository.findByOrderIdAndStatus(orderId, OfferStatus.PENDING);
            for (RiderOffer pending : pendingOffers) {
                if (pending.isExpiredAt(now)) {
                    pending.setStatus(OfferStatus.EXPIRED);
                    pending.setRespondedAt(now);
                    riderOfferRepository.saveAndFlush(pending);
                } else {
                    job.setStatus(DispatchJobStatus.WAITING_OFFER);
                    job.setNextRunAt(pending.getExpiresAt());
                    job.setUpdatedAt(now);
                    dispatchJobRepository.saveAndFlush(job);
                    return Optional.of(pending);
                }
            }

            Set<UUID> alreadyOfferedIds = riderOfferRepository.findOfferedRiderIdsByOrderId(orderId);

            SelectionResult selection;
            try {
                selection = selectBestEligibleRider(job, alreadyOfferedIds);
            } catch (RiderLocationUnavailableException ex) {
                scheduleRetryOrFail(job, now, "Location service temporarily unavailable");
                return Optional.empty();
            }

            if (selection == null) {
                scheduleRetryOrFail(job, now, "No eligible riders found within max radius");
                return Optional.empty();
            }

            // Revalidate eligibility under pessimistic lock immediately before creating offer.
            RiderProfile profile = riderProfileService.getOrCreateForUpdate(selection.rider.riderId());
            if (!profile.hasAvailableCapacity()) {
                scheduleRetryOrFail(job, now, "Selected rider became ineligible before offer creation");
                return Optional.empty();
            }

            Instant expiresAt = now.plusSeconds(properties.getOfferTtlSeconds());
            RiderOffer offer = new RiderOffer(
                    orderId,
                    selection.rider.riderId(),
                    selection.rider.distanceKm(),
                    now,
                    expiresAt
            );

            try {
                RiderOffer savedOffer = riderOfferRepository.saveAndFlush(offer);
                job.setStatus(DispatchJobStatus.WAITING_OFFER);
                job.setCurrentRadiusKm(selection.radiusUsedKm);
                job.setNextRunAt(expiresAt);
                job.setLastError(null);
                job.setUpdatedAt(now);
                dispatchJobRepository.saveAndFlush(job);

                log.info("Created rider offer offerId={}, orderId={}, riderId={}, distanceKm={}, radiusKm={}, expiresAt={}",
                        savedOffer.getId(), orderId, savedOffer.getRiderId(),
                        savedOffer.getDistanceKm(), selection.radiusUsedKm, expiresAt);

                return Optional.of(savedOffer);
            } catch (DataIntegrityViolationException ex) {
                status.setRollbackOnly();
                log.warn("Duplicate offer prevented by database constraint for orderId={}, riderId={}",
                        orderId, selection.rider.riderId());
                return Optional.empty();
            }
        });
    }

    private List<UUID> claimPendingJobIds(Instant now) {
        Instant leaseUntil = now.plusSeconds(properties.getClaimLeaseSeconds());
        List<UUID> ids = transactionTemplate.execute(status -> {
            List<UUID> claimable = dispatchJobRepository.findClaimableJobIds(now, properties.getJobBatchSize());
            if (claimable.isEmpty()) {
                return List.of();
            }
            List<DispatchJob> jobs = dispatchJobRepository.findAllById(claimable);
            for (DispatchJob job : jobs) {
                job.setNextRunAt(leaseUntil);
                job.setUpdatedAt(now);
            }
            dispatchJobRepository.saveAllAndFlush(jobs);
            return claimable;
        });
        return ids == null ? List.of() : ids;
    }

    private boolean expireSingleOffer(UUID offerId, Instant now) {
        // Use scalar projection before locking orders to prevent stale L1 RiderOffer version conflicts.
        Optional<UUID> orderIdOpt = riderOfferRepository.findOrderIdById(offerId);
        if (orderIdOpt.isEmpty()) {
            return false;
        }
        UUID orderId = orderIdOpt.get();

        // Lock order: orders -> rider_offers -> dispatch_jobs
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        RiderOffer offer = riderOfferRepository.findByIdForUpdate(offerId).orElse(null);
        if (offer == null || offer.getStatus() != OfferStatus.PENDING || !offer.isExpiredAt(now)) {
            return false;
        }

        offer.setStatus(OfferStatus.EXPIRED);
        offer.setRespondedAt(now);
        riderOfferRepository.saveAndFlush(offer);

        dispatchJobRepository.findByOrderIdForUpdate(orderId).ifPresent(job -> {
            if (order != null && order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                job.setStatus(DispatchJobStatus.PENDING);
                job.setNextRunAt(now);
                job.setUpdatedAt(now);
            } else if (order != null && order.getRiderId() != null) {
                job.setStatus(DispatchJobStatus.ASSIGNED);
                job.setUpdatedAt(now);
            } else {
                job.setStatus(DispatchJobStatus.CANCELLED);
                job.setUpdatedAt(now);
            }
            dispatchJobRepository.saveAndFlush(job);
        });

        log.info("Expired rider offer offerId={}, orderId={}, riderId={}",
                offer.getId(), offer.getOrderId(), offer.getRiderId());
        return true;
    }

    private SelectionResult selectBestEligibleRider(DispatchJob job, Set<UUID> alreadyOfferedIds) {
        double radius = Math.max(job.getCurrentRadiusKm(), properties.getInitialRadiusKm());
        double maxRadius = properties.getMaxRadiusKm();
        double step = properties.getRadiusStepKm();

        while (radius <= maxRadius + 1e-9) {
            double effectiveRadius = Math.min(radius, maxRadius);
            List<NearbyRider> candidates = riderLocationService.findNearbyAvailableRiders(
                    job.getPickupLatitude(),
                    job.getPickupLongitude(),
                    effectiveRadius,
                    properties.getCandidateSearchLimit()
            );

            List<NearbyRider> freshCandidates = new ArrayList<>();
            List<UUID> candidateIds = new ArrayList<>();
            for (NearbyRider candidate : candidates) {
                if (!alreadyOfferedIds.contains(candidate.riderId())) {
                    freshCandidates.add(candidate);
                    candidateIds.add(candidate.riderId());
                }
            }

            if (!candidateIds.isEmpty()) {
                // Batch-load rider profiles in a single query to avoid N+1 database round trips.
                Map<UUID, RiderProfile> profilesById = new HashMap<>();
                for (RiderProfile profile : riderProfileRepository.findByRiderIdIn(candidateIds)) {
                    profilesById.put(profile.getRiderId(), profile);
                }

                // Deterministic selection: closest distance first, tie-break by rider UUID.
                freshCandidates.sort(Comparator
                        .comparingDouble(NearbyRider::distanceKm)
                        .thenComparing(NearbyRider::riderId));

                for (NearbyRider candidate : freshCandidates) {
                    RiderProfile profile = profilesById.get(candidate.riderId());
                    boolean eligible = profile == null || profile.hasAvailableCapacity();
                    if (eligible) {
                        return new SelectionResult(candidate, effectiveRadius);
                    }
                }
            }

            if (effectiveRadius >= maxRadius - 1e-9) {
                break;
            }
            radius = Math.min(radius + step, maxRadius);
        }

        return null;
    }

    private void scheduleRetryOrFail(DispatchJob job, Instant now, String reason) {
        job.incrementAttempts();
        job.setLastError(reason);
        job.setUpdatedAt(now);

        if (job.getAttempts() >= job.getMaxAttempts()) {
            job.setStatus(DispatchJobStatus.FAILED);
            log.warn("Dispatch job exhausted retries jobId={}, orderId={}, attempts={}, reason={}",
                    job.getId(), job.getOrderId(), job.getAttempts(), reason);
        } else {
            job.setStatus(DispatchJobStatus.RETRY_WAIT);
            job.setCurrentRadiusKm(properties.getInitialRadiusKm());
            job.setNextRunAt(now.plusSeconds(properties.getRetryDelaySeconds()));
            log.info("Dispatch job scheduled for retry jobId={}, orderId={}, attempts={}, nextRunAt={}, reason={}",
                    job.getId(), job.getOrderId(), job.getAttempts(), job.getNextRunAt(), reason);
        }

        dispatchJobRepository.saveAndFlush(job);
    }

    private record SelectionResult(NearbyRider rider, double radiusUsedKm) {
    }
}
