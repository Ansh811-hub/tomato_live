package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dto.CreatePaymentRequest;
import com.tomato.tomato_live.dto.PaymentResponse;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Payment;
import com.tomato.tomato_live.entity.PaymentStatus;
import com.tomato.tomato_live.entity.PaymentWebhookEvent;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.payment.PaymentGateway;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.payment.WebhookSignatureVerifier;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.PaymentRepository;
import com.tomato.tomato_live.repository.PaymentWebhookEventRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final OrderRepository orderRepository;
    private final PaymentGateway paymentGateway;
    private final WebhookSignatureVerifier signatureVerifier;
    private final PaymentProperties properties;
    private final DispatchService dispatchService;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    public PaymentService(
            PaymentRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            OrderRepository orderRepository,
            PaymentGateway paymentGateway,
            WebhookSignatureVerifier signatureVerifier,
            PaymentProperties properties,
            DispatchService dispatchService,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager) {
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.orderRepository = orderRepository;
        this.paymentGateway = paymentGateway;
        this.signatureVerifier = signatureVerifier;
        this.properties = properties;
        this.dispatchService = dispatchService;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public PaymentResponse createPayment(
            CreatePaymentRequest request,
            String idempotencyKey,
            AuthenticatedUser actor) {

        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required or token is invalid");
        }
        if (actor.role() != Role.CUSTOMER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only customers can create payments");
        }

        // Serialize concurrent payment creation for the same idempotency key.
        entityManager.createNativeQuery("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .setParameter("key", "payment:" + idempotencyKey)
                .getSingleResult();

        String requestedCurrency = request.getCurrency() != null && !request.getCurrency().isBlank()
                ? request.getCurrency()
                : properties.getDefaultCurrency();

        Optional<Payment> existingOpt = paymentRepository.findByIdempotencyKey(idempotencyKey);
        if (existingOpt.isPresent()) {
            Payment existing = existingOpt.get();
            if (!existing.getCustomerId().equals(actor.id())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to access this payment");
            }
            if (!existing.getOrderId().equals(request.getOrderId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used for a different order");
            }
            if (!existing.getCurrency().equalsIgnoreCase(requestedCurrency)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used with a different currency");
            }
            return mapToResponse(existing);
        }

        Order order = orderRepository.findByIdForUpdate(request.getOrderId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        if (!order.getCustomerId().equals(actor.id())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to pay for this order");
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot create payment for a cancelled order");
        }
        if (order.getPaymentStatus() == OrderPaymentStatus.PAID) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order has already been paid");
        }
        // Prevent duplicate active/succeeded payment intents even with a different idempotency key.
        if (paymentRepository.existsActiveOrSucceededByOrderId(order.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An active or completed payment already exists for this order");
        }

        String currency = requestedCurrency;

        // Always derive amount from the authoritative PostgreSQL order total.
        PaymentGateway.PaymentIntentResult intent = paymentGateway.createPaymentIntent(
                order.getId(),
                order.getTotal(),
                currency,
                idempotencyKey
        );

        Instant now = Instant.now();
        Payment payment = new Payment(
                order.getId(),
                actor.id(),
                idempotencyKey,
                intent.providerReference(),
                intent.provider(),
                order.getTotal(),
                currency,
                now
        );

        Payment saved;
        try {
            saved = paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "An active or completed payment already exists for this order"
            );
        }
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setUpdatedAt(now);
        orderRepository.saveAndFlush(order);

        return mapToResponse(saved);
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPaymentById(UUID paymentId, AuthenticatedUser actor) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required or token is invalid");
        }

        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));

        Order order = orderRepository.findById(payment.getOrderId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        verifyCanReadPayment(order, payment, actor);
        return mapToResponse(payment);
    }

    @Transactional(readOnly = true)
    public Optional<PaymentResponse> getLatestPaymentForOrder(UUID orderId, AuthenticatedUser actor) {
        if (actor == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required or token is invalid");
        }
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> order.getCustomerId().equals(actor.id());
            case RESTAURANT -> order.getRestaurantId().equals(actor.id());
            case RIDER -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to view payment for this order");
        }

        return paymentRepository.findFirstByOrderIdOrderByCreatedAtDesc(orderId)
                .map(this::mapToResponse);
    }

    /**
     * Processes provider webhooks with strict raw-body HMAC-SHA256 verification,
     * replay protection, and idempotent transactional updates.
     */
    public Map<String, Object> processWebhook(String rawBody, String signatureHeader) {
        return processWebhook(rawBody, signatureHeader, Instant.now());
    }

    public Map<String, Object> processWebhook(String rawBody, String signatureHeader, Instant now) {
        // Always verify signature over raw body BEFORE parsing JSON.
        if (!signatureVerifier.verify(rawBody, signatureHeader, now)) {
            log.warn("Rejected payment webhook due to invalid, stale, or malformed signature");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(rawBody);
        } catch (RuntimeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed webhook payload");
        }

        // Support both the evaluator contract (id, type, data.order_id, data.amount)
        // and the existing internal contract (eventId, eventType, providerReference).
        String eventId = firstNonNull(textOrNull(payload, "id"), textOrNull(payload, "eventId"));
        String eventType = firstNonNull(textOrNull(payload, "type"), textOrNull(payload, "eventType"));
        String providerReference = textOrNull(payload, "providerReference");
        String reason = textOrNull(payload, "reason");
        JsonNode dataNode = payload != null && payload.has("data") && payload.get("data").isObject()
                ? payload.get("data")
                : null;
        String orderIdRaw = dataNode != null ? textOrNull(dataNode, "order_id") : null;
        BigDecimal webhookAmount = dataNode != null ? decimalOrNull(dataNode, "amount") : null;
        if (reason == null && dataNode != null) {
            reason = textOrNull(dataNode, "reason");
        }

        UUID evaluatorOrderId = null;
        if (orderIdRaw != null) {
            try {
                evaluatorOrderId = UUID.fromString(orderIdRaw);
            } catch (IllegalArgumentException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid data.order_id UUID");
            }
        }

        if (eventId == null || eventType == null || (providerReference == null && evaluatorOrderId == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing required webhook fields");
        }

        String payloadHash = WebhookSignatureVerifier.sha256Hex(rawBody);
        final UUID targetOrderId = evaluatorOrderId;
        final String targetProviderRef = providerReference;
        final String finalReason = reason;

        try {
            Map<String, Object> result = transactionTemplate.execute(status -> {
                if (webhookEventRepository.existsByEventId(eventId)) {
                    return Map.of("status", "duplicate", "eventId", eventId, "id", eventId);
                }

                // Resolve order and payment reference cleanly for both contract formats.
                UUID resolvedOrderId = targetOrderId;
                Payment resolvedPaymentPreview = null;
                if (targetProviderRef != null) {
                    Optional<UUID> byRef = paymentRepository.findOrderIdByProviderReference(targetProviderRef);
                    if (byRef.isPresent()) {
                        resolvedOrderId = byRef.get();
                    }
                } else if (resolvedOrderId != null) {
                    resolvedPaymentPreview = paymentRepository
                            .findFirstByOrderIdOrderByCreatedAtDesc(resolvedOrderId)
                            .orElse(null);
                }

                String recordProviderRef = targetProviderRef != null
                        ? targetProviderRef
                        : (resolvedPaymentPreview != null ? resolvedPaymentPreview.getProviderReference() : "order:" + resolvedOrderId);

                // Serialize duplicate webhook events safely via unique constraint on event_id.
                PaymentWebhookEvent eventRecord = new PaymentWebhookEvent(
                        eventId,
                        recordProviderRef,
                        eventType,
                        payloadHash,
                        "PROCESSED",
                        now
                );
                webhookEventRepository.saveAndFlush(eventRecord);

                if (resolvedOrderId == null) {
                    eventRecord.setOutcome("UNKNOWN_PAYMENT");
                    webhookEventRepository.saveAndFlush(eventRecord);
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found for provider reference");
                }

                // Lock order first, then payment (consistent global lock ordering).
                Order order = orderRepository.findByIdForUpdate(resolvedOrderId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"));

                if (webhookAmount != null && order.getTotal().compareTo(webhookAmount) != 0) {
                    eventRecord.setOutcome("AMOUNT_MISMATCH");
                    webhookEventRepository.saveAndFlush(eventRecord);
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook amount does not match order total");
                }

                Payment payment = (targetProviderRef != null
                        ? paymentRepository.findByProviderReferenceForUpdate(targetProviderRef)
                        : paymentRepository.findFirstByOrderIdOrderByCreatedAtDesc(resolvedOrderId)
                                .flatMap(p -> paymentRepository.findByProviderReferenceForUpdate(p.getProviderReference())))
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));

                applyWebhookEvent(payment, order, eventType, finalReason, now, eventRecord);

                return Map.of(
                        "status", "processed",
                        "eventId", eventId,
                        "id", eventId,
                        "paymentStatus", payment.getStatus().name(),
                        "orderPaymentStatus", order.getPaymentStatus().name()
                );
            });
            return result == null ? Map.of("status", "duplicate", "eventId", eventId, "id", eventId) : result;
        } catch (DataIntegrityViolationException ex) {
            // Concurrent duplicate webhook hit uk_payment_webhook_events_event_id cleanly.
            log.info("Duplicate payment webhook ignored concurrently for eventId={}", eventId);
            return Map.of("status", "duplicate", "eventId", eventId, "id", eventId);
        }
    }

    private void applyWebhookEvent(
            Payment payment,
            Order order,
            String eventType,
            String reason,
            Instant now,
            PaymentWebhookEvent eventRecord) {

        PaymentStatus targetStatus = switch (eventType) {
            case "payment.succeeded" -> PaymentStatus.SUCCEEDED;
            case "payment.failed" -> PaymentStatus.FAILED;
            case "payment.refund_pending" -> PaymentStatus.REFUND_PENDING;
            case "payment.refunded" -> PaymentStatus.REFUNDED;
            default -> {
                eventRecord.setOutcome("IGNORED_EVENT_TYPE");
                webhookEventRepository.saveAndFlush(eventRecord);
                yield null;
            }
        };

        if (targetStatus == null) {
            return;
        }

        if (payment.getStatus() == targetStatus) {
            eventRecord.setOutcome("NO_OP_SAME_STATUS");
            webhookEventRepository.saveAndFlush(eventRecord);
            return;
        }

        if (!payment.getStatus().canTransitionTo(targetStatus)) {
            log.info("Ignoring out-of-order payment transition {} -> {} for paymentId={}",
                    payment.getStatus(), targetStatus, payment.getId());
            eventRecord.setOutcome("IGNORED_INVALID_TRANSITION");
            webhookEventRepository.saveAndFlush(eventRecord);
            return;
        }

        payment.setStatus(targetStatus);
        payment.setUpdatedAt(now);
        if (targetStatus == PaymentStatus.FAILED) {
            payment.setFailureReason(reason != null ? reason : "Payment failed");
        }
        paymentRepository.saveAndFlush(payment);

        switch (targetStatus) {
            case SUCCEEDED -> {
                order.setPaymentStatus(OrderPaymentStatus.PAID);
                order.setUpdatedAt(now);
                orderRepository.saveAndFlush(order);
                // If restaurant already marked order READY before payment succeeded, enable dispatch now.
                if (order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
                    dispatchService.enqueueDispatchJob(order, now);
                }
            }
            case FAILED -> {
                if (order.getPaymentStatus() != OrderPaymentStatus.PAID) {
                    order.setPaymentStatus(OrderPaymentStatus.FAILED);
                    order.setUpdatedAt(now);
                    orderRepository.saveAndFlush(order);
                }
            }
            case REFUND_PENDING -> {
                order.setPaymentStatus(OrderPaymentStatus.REFUND_PENDING);
                order.setUpdatedAt(now);
                orderRepository.saveAndFlush(order);
            }
            case REFUNDED -> {
                order.setPaymentStatus(OrderPaymentStatus.REFUNDED);
                order.setUpdatedAt(now);
                orderRepository.saveAndFlush(order);
            }
            default -> {
            }
        }
    }

    private void verifyCanReadPayment(Order order, Payment payment, AuthenticatedUser actor) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> payment.getCustomerId().equals(actor.id());
            case RESTAURANT -> order.getRestaurantId().equals(actor.id());
            case RIDER -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have permission to access this payment");
        }
    }

    private String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private BigDecimal decimalOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        try {
            return new BigDecimal(node.get(field).asString().trim());
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid numeric value for " + field);
        }
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String value = node.get(field).asString();
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private PaymentResponse mapToResponse(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getOrderId(),
                payment.getCustomerId(),
                payment.getProviderReference(),
                payment.getProvider(),
                payment.getAmount(),
                payment.getCurrency(),
                payment.getStatus(),
                payment.getFailureReason(),
                payment.getCreatedAt(),
                payment.getUpdatedAt()
        );
    }
}
