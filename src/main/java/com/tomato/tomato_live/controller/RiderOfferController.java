package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.RiderOfferResponse;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.RiderOfferService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/riders")
public class RiderOfferController {

    private final RiderOfferService riderOfferService;

    public RiderOfferController(RiderOfferService riderOfferService) {
        this.riderOfferService = riderOfferService;
    }

    @GetMapping("/{id}/offers")
    public List<RiderOfferResponse> getPendingOffers(
            @PathVariable UUID id,
            @AuthenticationPrincipal Jwt jwt) {

        return riderOfferService.getPendingOffersForRider(id, AuthenticatedUser.fromJwt(jwt));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    public RiderOfferResponse acceptOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal Jwt jwt) {

        return riderOfferService.acceptOffer(id, offerId, AuthenticatedUser.fromJwt(jwt));
    }

    @PostMapping("/{id}/offers/{offerId}/reject")
    public RiderOfferResponse rejectOffer(
            @PathVariable UUID id,
            @PathVariable UUID offerId,
            @AuthenticationPrincipal Jwt jwt) {

        return riderOfferService.rejectOffer(id, offerId, AuthenticatedUser.fromJwt(jwt));
    }
}
