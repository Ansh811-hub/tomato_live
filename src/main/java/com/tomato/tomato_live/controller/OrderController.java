

package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.CreateOrderRequest;
import com.tomato.tomato_live.dto.OrderResponse;
import com.tomato.tomato_live.dto.UpdateOrderStatusRequest;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.OrderService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;


//@RestController   Defines a REST controller
//@RequestMapping   Defines the base URL
//@PostMapping  Handles HTTP POST requests
//@RequestBody  Converts incoming JSON into a Java object


@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Validated
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

// Spring automatically injects the OrderService object through the constructor.

    @PostMapping
    public OrderResponse createOrder(
            @RequestHeader("Idempotency-Key")
            @NotBlank(message = "Idempotency-Key header must not be blank")
            @Size(max = 255, message = "Idempotency-Key header must not exceed 255 characters")
            String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        return orderService.createOrder(request, idempotencyKey, AuthenticatedUser.fromJwt(jwt));
    }

    // Why @Valid?
    //The annotations in CreateOrderRequest define the rules,
    // but Spring needs @Valid to trigger those rules when receiving the request.
    //Without it, invalid values may reach your service layer.

    @GetMapping
    public List<OrderResponse> listOrders(
            @RequestParam(name = "limit", defaultValue = "20") int limit,
            @AuthenticationPrincipal Jwt jwt) {

        return orderService.listOrders(limit, AuthenticatedUser.fromJwt(jwt));
    }

    @GetMapping("/{id}")
    public OrderResponse getOrderById(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {

        return orderService.getOrderById(id, AuthenticatedUser.fromJwt(jwt));
    }

    @PostMapping("/{id}/status")
    public OrderResponse updateOrderStatus(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateOrderStatusRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        return orderService.updateOrderStatus(id, request.getStatus(), AuthenticatedUser.fromJwt(jwt));
    }
}

