package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.EtaEstimate;
import com.tomato.tomato_live.dto.OrderTrackingSnapshot;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.location.RiderLocationUnavailableException;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.TrackingStreamManager;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OrderTrackingService {

    private final OrderRepository orderRepository;
    private final RiderLocationService riderLocationService;
    private final EtaEstimator etaEstimator;
    private final TrackingStreamManager streamManager;

    public OrderTrackingService(
            OrderRepository orderRepository,
            RiderLocationService riderLocationService,
            EtaEstimator etaEstimator,
            TrackingStreamManager streamManager) {
        this.orderRepository = orderRepository;
        this.riderLocationService = riderLocationService;
        this.etaEstimator = etaEstimator;
        this.streamManager = streamManager;
    }

    @Transactional(readOnly = true)
    public OrderTrackingSnapshot getTrackingSnapshot(UUID orderId, AuthenticatedUser actor) {
        requireActor(actor);

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found with id: " + orderId));

        verifyCanTrack(order, actor);

        return buildSnapshot(order, Instant.now());
    }

    public SseEmitter openTrackingStream(UUID orderId, AuthenticatedUser actor) {
        // Authorize before reserving an SSE connection slot so unauthorized callers cannot exhaust capacity.
        requireActor(actor);
        Order initialOrder = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found with id: " + orderId));
        verifyCanTrack(initialOrder, actor);

        // Register first, then re-read a fresh snapshot so concurrent Pub/Sub events are never missed.
        return streamManager.register(orderId, () -> {
            Order freshOrder = orderRepository.findById(orderId).orElse(initialOrder);
            return buildSnapshot(freshOrder, Instant.now());
        });
    }

    public OrderTrackingSnapshot buildSnapshot(Order order, Instant now) {
        Optional<RiderLocationResponse> locationOpt = Optional.empty();
        if (order.getRiderId() != null) {
            try {
                locationOpt = riderLocationService.getLatestLocation(order.getRiderId());
            } catch (RiderLocationUnavailableException ex) {
                locationOpt = Optional.empty();
            }
        }

        EtaEstimate eta = etaEstimator.estimate(order, locationOpt, now);

        Boolean riderOnline = null;
        Boolean riderAvailable = null;
        Double lat = null;
        Double lng = null;
        Instant lastUpdate = null;

        if (locationOpt.isPresent()) {
            RiderLocationResponse loc = locationOpt.get();
            riderOnline = loc.isOnline();
            riderAvailable = loc.isAvailable();
            if (loc.isOnline()) {
                lat = loc.getLatitude();
                lng = loc.getLongitude();
            }
            lastUpdate = loc.getUpdatedAt();
        } else if (order.getRiderId() != null) {
            riderOnline = false;
        }

        return new OrderTrackingSnapshot(
                order.getId(),
                order.getStatus(),
                order.getPaymentStatus().name(),
                order.getRiderId(),
                riderOnline,
                riderAvailable,
                lat,
                lng,
                lastUpdate,
                eta,
                now
        );
    }

    private void requireActor(AuthenticatedUser actor) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required or token is invalid");
        }
    }

    private void verifyCanTrack(Order order, AuthenticatedUser actor) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomerId().equals(actor.id());
            case RESTAURANT -> order.getRestaurantId().equals(actor.id());
            case RIDER -> order.getRiderId() != null && order.getRiderId().equals(actor.id());
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to track this order");
        }
    }
}
