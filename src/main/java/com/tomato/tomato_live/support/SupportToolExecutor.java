package com.tomato.tomato_live.support;

import com.tomato.tomato_live.dto.OrderResponse;
import com.tomato.tomato_live.dto.OrderTrackingSnapshot;
import com.tomato.tomato_live.dto.PaymentResponse;
import com.tomato.tomato_live.entity.DispatchJob;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.repository.DispatchJobRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.OrderService;
import com.tomato.tomato_live.service.OrderTrackingService;
import com.tomato.tomato_live.service.PaymentService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Controlled tool execution layer for AI support.
 * Only explicitly allow-listed backend tools may run, and every call enforces
 * existing service-layer authorization using the verified JWT AuthenticatedUser.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SupportToolExecutor {

    public static final Set<String> APPROVED_TOOLS = Set.of(
            "get_order_status",
            "get_order_tracking",
            "get_payment_status",
            "get_delivery_eta",
            "get_dispatch_status"
    );

    private final OrderService orderService;
    private final OrderTrackingService orderTrackingService;
    private final PaymentService paymentService;
    private final OrderRepository orderRepository;
    private final DispatchJobRepository dispatchJobRepository;
    private final ObjectMapper objectMapper;

    public SupportToolExecutor(
            OrderService orderService,
            OrderTrackingService orderTrackingService,
            PaymentService paymentService,
            OrderRepository orderRepository,
            DispatchJobRepository dispatchJobRepository,
            ObjectMapper objectMapper) {
        this.orderService = orderService;
        this.orderTrackingService = orderTrackingService;
        this.paymentService = paymentService;
        this.orderRepository = orderRepository;
        this.dispatchJobRepository = dispatchJobRepository;
        this.objectMapper = objectMapper;
    }

    public List<Map<String, Object>> toolDefinitions() {
        return List.of(
                toolSpec("get_order_status", "Returns status and basic details for an authorized order."),
                toolSpec("get_order_tracking", "Returns tracking snapshot including rider assignment, online status, and ETA."),
                toolSpec("get_payment_status", "Returns verified payment status for an authorized order."),
                toolSpec("get_delivery_eta", "Returns estimated arrival time and distance method if available."),
                toolSpec("get_dispatch_status", "Returns dispatch status and grounded delay reason classification.")
        );
    }

    public Map<String, Object> executeTool(String toolName, String argumentsJson, AuthenticatedUser actor) {
        if (!APPROVED_TOOLS.contains(toolName)) {
            return Map.of("error", "UNAPPROVED_TOOL", "message", "Requested tool is not permitted.");
        }

        UUID orderId = parseOrderId(argumentsJson);
        if (orderId == null) {
            return Map.of("error", "INVALID_ARGUMENTS", "message", "A valid orderId UUID is required.");
        }

        try {
            return switch (toolName) {
                case "get_order_status" -> executeOrderStatus(orderId, actor);
                case "get_order_tracking" -> executeOrderTracking(orderId, actor);
                case "get_payment_status" -> executePaymentStatus(orderId, actor);
                case "get_delivery_eta" -> executeDeliveryEta(orderId, actor);
                case "get_dispatch_status" -> executeDispatchStatus(orderId, actor);
                default -> Map.of("error", "UNAPPROVED_TOOL");
            };
        } catch (ResponseStatusException ex) {
            int code = ex.getStatusCode().value();
            if (code == 403) {
                return Map.of("error", "FORBIDDEN", "message", "You do not have permission to access this order.");
            }
            if (code == 404) {
                return Map.of("error", "NOT_FOUND", "message", "Order was not found.");
            }
            return Map.of("error", "UNAVAILABLE", "message", "Information is currently unavailable.");
        }
    }

    private Map<String, Object> executeOrderStatus(UUID orderId, AuthenticatedUser actor) {
        OrderResponse order = orderService.getOrderById(orderId, actor);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", order.getId().toString());
        data.put("status", order.getStatus().name());
        data.put("riderAssigned", order.getRiderId() != null);
        data.put("total", order.getTotal().toPlainString());
        data.put("createdAt", order.getCreatedAt().toString());
        data.put("updatedAt", order.getUpdatedAt().toString());
        return data;
    }

    private Map<String, Object> executeOrderTracking(UUID orderId, AuthenticatedUser actor) {
        OrderTrackingSnapshot snap = orderTrackingService.getTrackingSnapshot(orderId, actor);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", snap.orderId().toString());
        data.put("status", snap.status().name());
        data.put("paymentStatus", snap.paymentStatus());
        data.put("riderAssigned", snap.assignedRiderId() != null);
        data.put("riderOnline", snap.riderOnline());
        data.put("latitude", snap.latitude());
        data.put("longitude", snap.longitude());
        data.put("lastLocationUpdateAt", snap.lastLocationUpdateAt() != null ? snap.lastLocationUpdateAt().toString() : null);
        data.put("eta", snap.eta());
        return data;
    }

    private Map<String, Object> executePaymentStatus(UUID orderId, AuthenticatedUser actor) {
        // Authorize via order first so unauthorized users never learn payment existence.
        orderService.getOrderById(orderId, actor);
        OrderPaymentStatus orderPaymentStatus = orderRepository.findById(orderId)
                .map(o -> o.getPaymentStatus())
                .orElse(OrderPaymentStatus.UNPAID);

        Optional<PaymentResponse> latest = paymentService.getLatestPaymentForOrder(orderId, actor);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId.toString());
        data.put("orderPaymentStatus", orderPaymentStatus.name());
        if (latest.isPresent()) {
            PaymentResponse p = latest.get();
            data.put("paymentStatus", p.status().name());
            data.put("amount", p.amount().toPlainString());
            data.put("currency", p.currency());
            data.put("failureReason", p.failureReason());
        } else {
            data.put("paymentStatus", "NONE");
        }
        return data;
    }

    private Map<String, Object> executeDeliveryEta(UUID orderId, AuthenticatedUser actor) {
        OrderTrackingSnapshot snap = orderTrackingService.getTrackingSnapshot(orderId, actor);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", snap.orderId().toString());
        data.put("status", snap.status().name());
        data.put("eta", snap.eta());
        return data;
    }

    private Map<String, Object> executeDispatchStatus(UUID orderId, AuthenticatedUser actor) {
        OrderTrackingSnapshot snap = orderTrackingService.getTrackingSnapshot(orderId, actor);
        Optional<DispatchJob> jobOpt = dispatchJobRepository.findByOrderId(orderId);

        String delayReason = classifyDelayReason(snap, jobOpt);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", orderId.toString());
        data.put("orderStatus", snap.status().name());
        data.put("paymentStatus", snap.paymentStatus());
        data.put("riderAssigned", snap.assignedRiderId() != null);
        data.put("dispatchJobStatus", jobOpt.map(j -> j.getStatus().name()).orElse("NONE"));
        data.put("dispatchAttempts", jobOpt.map(DispatchJob::getAttempts).orElse(0));
        data.put("delayReason", delayReason);
        return data;
    }

    private String classifyDelayReason(OrderTrackingSnapshot snap, Optional<DispatchJob> jobOpt) {
        if ("UNPAID".equals(snap.paymentStatus())
                || "PENDING".equals(snap.paymentStatus())
                || "FAILED".equals(snap.paymentStatus())) {
            return "PAYMENT_PENDING_OR_FAILED";
        }
        if (snap.status() == OrderStatus.PLACED || snap.status() == OrderStatus.ACCEPTED) {
            return "RESTAURANT_PREPARATION_PENDING";
        }
        if (snap.status() == OrderStatus.READY && snap.assignedRiderId() == null) {
            if (jobOpt.isPresent()) {
                return "DISPATCH_PENDING";
            }
            return "RIDER_NOT_ASSIGNED";
        }
        if (snap.assignedRiderId() != null && Boolean.FALSE.equals(snap.riderOnline())) {
            return "RIDER_LOCATION_STALE";
        }
        if (snap.status() == OrderStatus.PICKED_UP) {
            return "DELIVERY_IN_PROGRESS";
        }
        return "UNKNOWN";
    }

    private UUID parseOrderId(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(argumentsJson);
            String id = node.path("orderId").asString(null);
            return id == null || id.isBlank() ? null : UUID.fromString(id.trim());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private Map<String, Object> toolSpec(String name, String description) {
        return Map.of(
                "type", "function",
                "function", Map.of(
                        "name", name,
                        "description", description,
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "orderId", Map.of(
                                                "type", "string",
                                                "description", "UUID of the order"
                                        )
                                ),
                                "required", List.of("orderId"),
                                "additionalProperties", false
                        )
                )
        );
    }
}
