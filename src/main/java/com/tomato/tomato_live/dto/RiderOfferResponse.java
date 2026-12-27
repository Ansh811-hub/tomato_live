package com.tomato.tomato_live.dto;

import com.tomato.tomato_live.entity.OfferStatus;

import java.time.Instant;
import java.util.UUID;

public class RiderOfferResponse {

    private final UUID id;
    private final UUID orderId;
    private final UUID riderId;
    private final OfferStatus status;
    private final double distanceKm;
    private final Instant createdAt;
    private final Instant expiresAt;
    private final Instant respondedAt;

    public RiderOfferResponse(
            UUID id,
            UUID orderId,
            UUID riderId,
            OfferStatus status,
            double distanceKm,
            Instant createdAt,
            Instant expiresAt,
            Instant respondedAt) {
        this.id = id;
        this.orderId = orderId;
        this.riderId = riderId;
        this.status = status;
        this.distanceKm = distanceKm;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.respondedAt = respondedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public OfferStatus getStatus() {
        return status;
    }

    public double getDistanceKm() {
        return distanceKm;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getRespondedAt() {
        return respondedAt;
    }
}
