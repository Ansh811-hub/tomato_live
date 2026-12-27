package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.OrderTrackingSnapshot;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.OrderTrackingService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/orders")
public class OrderTrackingController {

    private final OrderTrackingService orderTrackingService;

    public OrderTrackingController(OrderTrackingService orderTrackingService) {
        this.orderTrackingService = orderTrackingService;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter trackOrder(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {
        return orderTrackingService.openTrackingStream(id, AuthenticatedUser.fromJwt(jwt));
    }

    @GetMapping(value = "/{id}/tracking", produces = MediaType.APPLICATION_JSON_VALUE)
    public OrderTrackingSnapshot getTrackingSnapshot(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {
        return orderTrackingService.getTrackingSnapshot(id, AuthenticatedUser.fromJwt(jwt));
    }
}
