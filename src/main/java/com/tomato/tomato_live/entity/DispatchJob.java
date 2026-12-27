package com.tomato.tomato_live.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "dispatch_jobs",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_dispatch_jobs_order_id", columnNames = "order_id")
        },
        indexes = {
                @Index(name = "idx_dispatch_jobs_status_next_run", columnList = "status, next_run_at")
        }
)
public class DispatchJob {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private DispatchJobStatus status;

    @Column(name = "pickup_latitude", nullable = false)
    private double pickupLatitude;

    @Column(name = "pickup_longitude", nullable = false)
    private double pickupLongitude;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false)
    private int maxAttempts;

    @Column(name = "current_radius_km", nullable = false)
    private double currentRadiusKm;

    @Column(name = "next_run_at", nullable = false)
    private Instant nextRunAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private Long version = 0L;

    protected DispatchJob() {
    }

    public DispatchJob(
            UUID orderId,
            double pickupLatitude,
            double pickupLongitude,
            int maxAttempts,
            double initialRadiusKm,
            Instant now) {
        this.orderId = orderId;
        this.status = DispatchJobStatus.PENDING;
        this.pickupLatitude = pickupLatitude;
        this.pickupLongitude = pickupLongitude;
        this.attempts = 0;
        this.maxAttempts = maxAttempts;
        this.currentRadiusKm = initialRadiusKm;
        this.nextRunAt = now;
        this.createdAt = now;
        this.updatedAt = now;
        this.version = 0L;
    }

    public UUID getId() {
        return id;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public DispatchJobStatus getStatus() {
        return status;
    }

    public void setStatus(DispatchJobStatus status) {
        this.status = status;
    }

    public double getPickupLatitude() {
        return pickupLatitude;
    }

    public double getPickupLongitude() {
        return pickupLongitude;
    }

    public int getAttempts() {
        return attempts;
    }

    public void incrementAttempts() {
        this.attempts += 1;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public double getCurrentRadiusKm() {
        return currentRadiusKm;
    }

    public void setCurrentRadiusKm(double currentRadiusKm) {
        this.currentRadiusKm = currentRadiusKm;
    }

    public Instant getNextRunAt() {
        return nextRunAt;
    }

    public void setNextRunAt(Instant nextRunAt) {
        this.nextRunAt = nextRunAt;
    }

    public String getLastError() {
        return lastError;
    }

    public void setLastError(String lastError) {
        if (lastError != null && lastError.length() > 500) {
            this.lastError = lastError.substring(0, 500);
        } else {
            this.lastError = lastError;
        }
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getVersion() {
        return version;
    }
}
