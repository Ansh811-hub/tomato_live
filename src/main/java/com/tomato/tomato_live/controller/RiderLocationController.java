package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.UpdateRiderLocationRequest;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.RiderLocationService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/riders")
public class RiderLocationController {

    private final RiderLocationService riderLocationService;

    public RiderLocationController(RiderLocationService riderLocationService) {
        this.riderLocationService = riderLocationService;
    }

    @PostMapping("/{id}/location")
    public RiderLocationResponse updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateRiderLocationRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        return riderLocationService.updateLocation(id, request, AuthenticatedUser.fromJwt(jwt));
    }
}
