package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.RiderOfferResponse;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.entity.DispatchJobStatus;
import com.tomato.tomato_live.entity.OfferStatus;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.RiderOfferRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class RiderOfferService {

    private final RiderOfferRepository riderOfferRepository;
    private final OrderRepository orderRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final RiderProfileService riderProfileService;
    private final RiderLocationService riderLocationService;
    private final OrderTrackingEventPublisher trackingEventPublisher;
    private final EtaEstimator etaEstimator;

    public RiderOfferService(
            RiderOfferRepository riderOfferRepository,
            OrderRepository orderRepository,
            DispatchJobRepository dispatchJobRepository,
            RiderProfileService riderProfileService,
            RiderLocationService riderLocationService,
            OrderTrackingEventPublisher trackingEventPublisher,
            EtaEstimator etaEstimator) {
        this.riderOfferRepository = riderOfferRepository;
        this.orderRepository = orderRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.riderProfileService = riderProfileService;
        this.riderLocationService = riderLocationService;
        this.trackingEventPublisher = trackingEventPublisher;
        this.etaEstimator = etaEstimator;
    }

    @Transactional(readOnly = true)
    public List<RiderOfferResponse> getPendingOffersForRider(UUID riderId, AuthenticatedUser actor) {
        requireRiderOwner(riderId, actor);

        Instant now = Instant.now();
        return riderOfferRepository.findActivePendingOffersForRider(riderId, now).stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional
    public RiderOfferResponse acceptOffer(UUID riderId, UUID offerId, AuthenticatedUser actor) {
        return acceptOffer(riderId, offerId, actor, Instant.now());
    }

    @Transactional
    public RiderOfferResponse acceptOffer(UUID riderId, UUID offerId, AuthenticatedUser actor, Instant now) {
        requireRiderOwner(riderId, actor);

        // Fetch only the scalar orderId first so the RiderOffer entity is NOT cached in the
        // persistence context before acquiring the orders row lock (prevents stale L1 version conflict).
        UUID orderId = riderOfferRepository.findOrderIdById(offerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found"));

        // Strict global lock order to prevent deadlocks:
        // orders -> rider_profiles -> rider_offers -> dispatch_jobs
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        RiderProfile profile = riderProfileService.getOrCreateForUpdate(actor.id());

        RiderOffer offer = riderOfferRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found"));

        if (!offer.getRiderId().equals(actor.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to access this offer");
        }

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Offer is no longer pending");
        }

        if (offer.isExpiredAt(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Offer has expired");
        }

        if (order.getStatus() != OrderStatus.READY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is no longer eligible for assignment");
        }

        if (order.getPaymentStatus() != OrderPaymentStatus.PAID) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order payment is not confirmed");
        }

        if (order.getRiderId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is already assigned to another rider");
        }

        if (!profile.isDispatchEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Rider is not eligible for dispatch");
        }

        if (profile.getActiveAssignments() >= profile.getMaxCapacity()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Rider has reached maximum delivery capacity");
        }

        // Reserve capacity and assign order atomically in PostgreSQL.
        profile.reserveCapacity();
        order.setRiderId(actor.id());
        order.setUpdatedAt(now);
        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setRespondedAt(now);

        orderRepository.saveAndFlush(order);
        riderOfferRepository.saveAndFlush(offer);

        // Cancel any other pending offers for this order (defense in depth alongside partial unique index).
        List<RiderOffer> otherPending = riderOfferRepository.findByOrderIdAndStatus(
                order.getId(),
                OfferStatus.PENDING
        );
        for (RiderOffer sibling : otherPending) {
            if (!sibling.getId().equals(offer.getId())) {
                sibling.setStatus(OfferStatus.CANCELLED);
                sibling.setRespondedAt(now);
                riderOfferRepository.saveAndFlush(sibling);
            }
        }

        dispatchJobRepository.findByOrderIdForUpdate(order.getId()).ifPresent(job -> {
            job.setStatus(DispatchJobStatus.ASSIGNED);
            job.setLastError(null);
            job.setUpdatedAt(now);
            dispatchJobRepository.saveAndFlush(job);
        });

        // Best-effort Redis availability sync & active-order hint AFTER DB commit so Redis failures never corrupt assignments.
        UUID assignedRiderId = actor.id();
        boolean riderNowFull = profile.getActiveAssignments() >= profile.getMaxCapacity();
        runAfterCommit(() -> {
            riderLocationService.markHasActiveOrderBestEffort(assignedRiderId);
            if (riderNowFull) {
                riderLocationService.syncAvailabilityBestEffort(assignedRiderId, false);
            }
        });

        // Publish RIDER_ASSIGNED tracking event strictly after PostgreSQL transaction commits.
        TrackingEvent assignedEvent = new TrackingEvent(
                UUID.randomUUID().toString(),
                "RIDER_ASSIGNED",
                order.getId(),
                order.getStatus(),
                actor.id(),
                null,
                null,
                null,
                etaEstimator.estimate(order, java.util.Optional.empty(), now),
                now
        );
        trackingEventPublisher.publishAfterCommit(order.getId(), assignedEvent);

        return mapToResponse(offer);
    }

    @Transactional
    public RiderOfferResponse rejectOffer(UUID riderId, UUID offerId, AuthenticatedUser actor) {
        return rejectOffer(riderId, offerId, actor, Instant.now());
    }

    @Transactional
    public RiderOfferResponse rejectOffer(UUID riderId, UUID offerId, AuthenticatedUser actor, Instant now) {
        requireRiderOwner(riderId, actor);

        // Fetch only the scalar orderId before locking orders to avoid stale L1 RiderOffer state.
        UUID orderId = riderOfferRepository.findOrderIdById(offerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found"));

        // Lock order: orders -> rider_offers -> dispatch_jobs
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);

        RiderOffer offer = riderOfferRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found"));

        if (!offer.getRiderId().equals(actor.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to access this offer");
        }

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Offer is no longer pending");
        }

        if (offer.isExpiredAt(now)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Offer has expired");
        }

        offer.setStatus(OfferStatus.REJECTED);
        offer.setRespondedAt(now);
        riderOfferRepository.saveAndFlush(offer);

        dispatchJobRepository.findByOrderIdForUpdate(offer.getOrderId()).ifPresent(job -> {
            if (order != null && order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                job.setStatus(DispatchJobStatus.PENDING);
                job.setNextRunAt(now);
                job.setUpdatedAt(now);
                dispatchJobRepository.saveAndFlush(job);
            }
        });

        return mapToResponse(offer);
    }

    private void requireRiderOwner(UUID riderId, AuthenticatedUser actor) {
        if (actor == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required or token is invalid"
            );
        }
        if (actor.role() != Role.RIDER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only riders can access rider offers"
            );
        }
        if (riderId == null || !actor.id().equals(riderId)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You do not have permission to access this rider's offers"
            );
        }
    }

    private void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private RiderOfferResponse mapToResponse(RiderOffer offer) {
        return new RiderOfferResponse(
                offer.getId(),
                offer.getOrderId(),
                offer.getRiderId(),
                offer.getStatus(),
                offer.getDistanceKm(),
                offer.getCreatedAt(),
                offer.getExpiresAt(),
                offer.getRespondedAt()
        );
    }
}
