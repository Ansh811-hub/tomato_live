package com.tomato.tomato_live.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "rider_profiles",
        indexes = {
                @Index(name = "idx_rider_profiles_dispatch_enabled", columnList = "dispatch_enabled")
        }
)
public class RiderProfile {

    @Id
    @Column(name = "rider_id", nullable = false)
    private UUID riderId;

    @Column(name = "max_capacity", nullable = false)
    private int maxCapacity;

    @Column(name = "active_assignments", nullable = false)
    private int activeAssignments;

    @Column(name = "dispatch_enabled", nullable = false)
    private boolean dispatchEnabled;

    @Column(name = "manually_paused", nullable = false, columnDefinition = "boolean default false")
    private boolean manuallyPaused;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false, columnDefinition = "bigint default 0")
    private Long version = 0L;

    protected RiderProfile() {
    }

    public RiderProfile(UUID riderId, int maxCapacity) {
        this.riderId = riderId;
        this.maxCapacity = maxCapacity;
        this.activeAssignments = 0;
        this.dispatchEnabled = true;
        this.manuallyPaused = false;
        this.updatedAt = Instant.now();
        this.version = 0L;
    }

    @PrePersist
    @PreUpdate
    protected void touch() {
        this.updatedAt = Instant.now();
    }

    public UUID getRiderId() {
        return riderId;
    }

    public int getMaxCapacity() {
        return maxCapacity;
    }

    public void setMaxCapacity(int maxCapacity) {
        this.maxCapacity = maxCapacity;
        this.updatedAt = Instant.now();
    }

    public int getActiveAssignments() {
        return activeAssignments;
    }

    public boolean hasAvailableCapacity() {
        return dispatchEnabled && !manuallyPaused && activeAssignments < maxCapacity;
    }

    public void reserveCapacity() {
        if (!dispatchEnabled) {
            throw new IllegalStateException("Rider is not eligible for dispatch");
        }
        if (activeAssignments >= maxCapacity) {
            throw new IllegalStateException("Rider is already at maximum delivery capacity");
        }
        this.activeAssignments += 1;
        this.updatedAt = Instant.now();
    }

    public void releaseCapacity() {
        if (this.activeAssignments > 0) {
            this.activeAssignments -= 1;
        }
        this.updatedAt = Instant.now();
    }

    public boolean isDispatchEnabled() {
        return dispatchEnabled;
    }

    public void setDispatchEnabled(boolean dispatchEnabled) {
        this.dispatchEnabled = dispatchEnabled;
        this.updatedAt = Instant.now();
    }

    public boolean isManuallyPaused() {
        return manuallyPaused;
    }

    public void setManuallyPaused(boolean manuallyPaused) {
        this.manuallyPaused = manuallyPaused;
        this.updatedAt = Instant.now();
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }
}
