package com.tomato.tomato_live.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "rider_offers",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_rider_offers_order_rider", columnNames = {"order_id", "rider_id"})
        },
        indexes = {
                @Index(name = "idx_rider_offers_rider_pending", columnList = "rider_id, status, expires_at"),
                @Index(name = "idx_rider_offers_expiry", columnList = "status, expires_at"),
                @Index(name = "idx_rider_offers_order_status", columnList = "order_id, status")
        }
)
public class RiderOffer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "rider_id", nullable = false, updatable = false)
    private UUID riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OfferStatus status;

    @Column(name = "distance_km", nullable = false)
    private double distanceKm;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Version
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private Long version = 0L;

    protected RiderOffer() {
    }

    public RiderOffer(
            UUID orderId,
            UUID riderId,
            double distanceKm,
            Instant createdAt,
            Instant expiresAt) {
        this.orderId = orderId;
        this.riderId = riderId;
        this.status = OfferStatus.PENDING;
        this.distanceKm = distanceKm;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.version = 0L;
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

    public void setStatus(OfferStatus status) {
        this.status = status;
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

    public void setRespondedAt(Instant respondedAt) {
        this.respondedAt = respondedAt;
    }

    public Long getVersion() {
        return version;
    }

    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }
}
