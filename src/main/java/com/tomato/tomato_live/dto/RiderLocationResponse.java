package com.tomato.tomato_live.dto;

import java.time.Instant;
import java.util.UUID;

public class RiderLocationResponse {

    private final UUID riderId;
    private final double latitude;
    private final double longitude;
    private final boolean available;
    private final boolean online;
    private final Instant updatedAt;

    public RiderLocationResponse(
            UUID riderId,
            double latitude,
            double longitude,
            boolean available,
            boolean online,
            Instant updatedAt) {
        this.riderId = riderId;
        this.latitude = latitude;
        this.longitude = longitude;
        this.available = available;
        this.online = online;
        this.updatedAt = updatedAt;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }

    public boolean isAvailable() {
        return available;
    }

    public boolean isOnline() {
        return online;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
