
package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.CreateOrderRequest;
import com.tomato.tomato_live.dto.OrderResponse;
import com.tomato.tomato_live.entity.IdempotencyRecord;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.IdempotencyRecordRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import com.tomato.tomato_live.util.RequestHashUtil;

import jakarta.persistence.EntityManager;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.UUID;
import java.time.Instant;


@Service     //Tells Spring that this class is a service component.
// Spring creates and manages its object.

public class OrderService {

    private final OrderRepository orderRepository;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final EntityManager entityManager;
    private final DispatchService dispatchService;
    private final RiderProfileService riderProfileService;
    private final RiderLocationService riderLocationService;
    private final OrderTrackingEventPublisher trackingEventPublisher;
    private final EtaEstimator etaEstimator;

    public OrderService(
            OrderRepository orderRepository,
            IdempotencyRecordRepository idempotencyRecordRepository,
            EntityManager entityManager,
            DispatchService dispatchService,
            RiderProfileService riderProfileService,
            RiderLocationService riderLocationService,
            OrderTrackingEventPublisher trackingEventPublisher,
            EtaEstimator etaEstimator) {

        this.orderRepository = orderRepository;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.entityManager = entityManager;
        this.dispatchService = dispatchService;
        this.riderProfileService = riderProfileService;
        this.riderLocationService = riderLocationService;
        this.trackingEventPublisher = trackingEventPublisher;
        this.etaEstimator = etaEstimator;
    }

// Spring automatically provides the repository object when creating the service.
//This is called dependency injection.


    @Transactional
    public OrderResponse createOrder(
            CreateOrderRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {

        requireAuthenticatedActor(actor);

        if (actor.role() != Role.CUSTOMER) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only customers can create orders"
            );
        }

        if (request.getCustomerId() == null || !actor.id().equals(request.getCustomerId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Customer ID does not match the authenticated user"
            );
        }

        // Acquire a PostgreSQL transaction-level lock for this idempotency key.
        // Another request with the same key must wait until this transaction finishes.
        entityManager.createNativeQuery(
                        "SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))"
                )
                .setParameter("key", idempotencyKey)
                .getSingleResult();

        // Generate a fingerprint of the incoming request using the authenticated customer ID.
        String requestHash = RequestHashUtil.generateHash(actor.id(), request);

        // Check whether this request was already processed.
        var existingRecord = idempotencyRecordRepository
                .findByIdempotencyKey(idempotencyKey);

        if (existingRecord.isPresent()) {

            IdempotencyRecord record = existingRecord.get();

            UUID existingOrderId = record.getOrderId();

            Order existingOrder = findOrderEntityById(existingOrderId);

            // Enforce ownership before checking request hash to avoid leaking another customer's order.
            if (!existingOrder.getCustomerId().equals(actor.id())) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN,
                        "You do not have permission to access this order"
                );
            }

            // Check whether the new request has the same payload as the original request.
            if (record.getRequestHash() == null ||
                    !record.getRequestHash().equals(requestHash)) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency key already used with a different request"
                );
            }

            return mapToResponse(existingOrder);
        }

        // If the key does not exist, create a new order.
        Order order = new Order(
                actor.id(),
                request.getRestaurantId(),
                request.getTotal(),
                request.getDeliveryAddress()
        );
        order.setPickupLatitude(request.getPickupLatitude());
        order.setPickupLongitude(request.getPickupLongitude());
        order.setDeliveryLatitude(request.getDeliveryLatitude());
        order.setDeliveryLongitude(request.getDeliveryLongitude());

        Order savedOrder = orderRepository.saveAndFlush(order);

        // Store the idempotency key with the newly created order.
        IdempotencyRecord record = new IdempotencyRecord(
                idempotencyKey,
                savedOrder.getId(),
                requestHash
        );

        idempotencyRecordRepository.saveAndFlush(record);

        return mapToResponse(savedOrder);
    }


    //Why create mapToResponse()?
    //
    //Instead of writing the same conversion code repeatedly, we create one reusable method.
    //This is called a mapping operation.

    @Transactional(readOnly = true)
    public List<OrderResponse> listOrders(int limit, AuthenticatedUser actor) {
        requireAuthenticatedActor(actor);

        int safeLimit = Math.max(1, Math.min(limit, 50));
        PageRequest pageable = PageRequest.of(0, safeLimit);

        List<Order> orders = switch (actor.role()) {
            case ADMIN -> orderRepository.findAllByOrderByCreatedAtDesc(pageable);
            case CUSTOMER -> orderRepository.findByCustomerIdOrderByCreatedAtDesc(actor.id(), pageable);
            case RESTAURANT -> orderRepository.findByRestaurantIdOrderByCreatedAtDesc(actor.id(), pageable);
            case RIDER -> orderRepository.findByRiderIdOrderByCreatedAtDesc(actor.id(), pageable);
        };

        return orders.stream()
                .map(this::mapToResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrderById(UUID id, AuthenticatedUser actor) {

        requireAuthenticatedActor(actor);

        Order order = findOrderEntityById(id);

        verifyCanRead(order, actor);

        return mapToResponse(order);
    }

    @Transactional
    public OrderResponse updateOrderStatus(UUID id, OrderStatus newStatus, AuthenticatedUser actor) {

        requireAuthenticatedActor(actor);

        Order order = findOrderEntityById(id);

        // Verify ownership and role permission before validating transition state
        // so unauthorized callers cannot infer current order status from 409 responses.
        verifyCanUpdateStatus(order, newStatus, actor);

        if (!order.getStatus().canTransitionTo(newStatus)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Invalid order status transition: "
                            + order.getStatus() + " -> " + newStatus
            );
        }

        Instant now = Instant.now();
        order.setStatus(newStatus);
        order.setUpdatedAt(now);

        Order updatedOrder = orderRepository.saveAndFlush(order);

        if (newStatus == OrderStatus.READY) {
            // Only PAID orders may enter the dispatch queue (M6 unpaid-order gate).
            if (updatedOrder.getPaymentStatus() == OrderPaymentStatus.PAID) {
                dispatchService.enqueueDispatchJob(updatedOrder, now);
            }
        } else if (newStatus == OrderStatus.CANCELLED) {
            dispatchService.handleOrderCancelled(updatedOrder, now);
            releaseRiderCapacityIfAssigned(updatedOrder);
        } else if (newStatus == OrderStatus.DELIVERED) {
            releaseRiderCapacityIfAssigned(updatedOrder);
        }

        // Publish real-time tracking event strictly after PostgreSQL transaction commits.
        String eventType = (newStatus == OrderStatus.DELIVERED || newStatus == OrderStatus.CANCELLED)
                ? "ORDER_TERMINAL"
                : "STATUS_CHANGE";
        TrackingEvent event = new TrackingEvent(
                UUID.randomUUID().toString(),
                eventType,
                updatedOrder.getId(),
                updatedOrder.getStatus(),
                updatedOrder.getRiderId(),
                null,
                null,
                null,
                etaEstimator.estimate(updatedOrder, java.util.Optional.empty(), now),
                now
        );
        trackingEventPublisher.publishAfterCommit(updatedOrder.getId(), event);

        return mapToResponse(updatedOrder);
    }

    private void releaseRiderCapacityIfAssigned(Order order) {
        UUID assignedRiderId = order.getRiderId();
        if (assignedRiderId == null) {
            return;
        }
        var profile = riderProfileService.getOrCreateForUpdate(assignedRiderId);
        profile.releaseCapacity();
        boolean shouldSyncAvailable = profile.hasAvailableCapacity();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    riderLocationService.invalidateActiveOrderHintBestEffort(assignedRiderId);
                    if (shouldSyncAvailable) {
                        riderLocationService.syncAvailabilityBestEffort(assignedRiderId, true);
                    }
                }
            });
        } else {
            riderLocationService.invalidateActiveOrderHintBestEffort(assignedRiderId);
            if (shouldSyncAvailable) {
                riderLocationService.syncAvailabilityBestEffort(assignedRiderId, true);
            }
        }
    }

    private void requireAuthenticatedActor(AuthenticatedUser actor) {
        if (actor == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authentication required or token is invalid"
            );
        }
    }

    private void verifyCanRead(Order order, AuthenticatedUser actor) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomerId().equals(actor.id());
            case RESTAURANT -> order.getRestaurantId().equals(actor.id());
            case RIDER -> order.getRiderId() != null && order.getRiderId().equals(actor.id());
        };

        if (!allowed) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You do not have permission to access this order"
            );
        }
    }

    private void verifyCanUpdateStatus(Order order, OrderStatus newStatus, AuthenticatedUser actor) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomerId().equals(actor.id())
                    && newStatus == OrderStatus.CANCELLED;
            case RESTAURANT -> order.getRestaurantId().equals(actor.id())
                    && (newStatus == OrderStatus.ACCEPTED
                    || newStatus == OrderStatus.READY
                    || newStatus == OrderStatus.CANCELLED);
            case RIDER -> order.getRiderId() != null
                    && order.getRiderId().equals(actor.id())
                    && (newStatus == OrderStatus.PICKED_UP
                    || newStatus == OrderStatus.DELIVERED);
        };

        if (!allowed) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You do not have permission to update this order"
            );
        }
    }


// Understand what happens:
//1. Client sends CreateOrderRequest.
//2. Service converts the DTO into an Order entity.
//3. Repository saves the entity in PostgreSQL.
//4. Service converts the saved entity into OrderResponse.
//5. Controller returns the response as JSON.

    private Order findOrderEntityById(UUID id) {

        return orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Order not found with id: " + id
                ));
    }

    private OrderResponse mapToResponse(Order order) {

        return new OrderResponse(
                order.getId(),
                order.getCustomerId(),
                order.getRestaurantId(),
                order.getRiderId(),
                order.getTotal(),
                order.getStatus(),
                order.getDeliveryAddress(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}
// What was wrong?
//Three important corrections:
//1. Duplicate imports: Removed repeated UUID, HttpStatus, and ResponseStatusException imports.
//2. Entity vs DTO: Status updates must modify the Order entity, not OrderResponse.
//3. Incorrect setter: order.getStatus(newStatus) was invalid. The correct method is order.setStatus(newStatus).
//We also introduced findOrderEntityById() so both GET and status-update operations can retrieve the entity without duplicating repository logic.
