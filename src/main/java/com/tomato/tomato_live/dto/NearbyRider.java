package com.tomato.tomato_live.dto;

import java.time.Instant;
import java.util.UUID;

public record NearbyRider(
        UUID riderId,
        double latitude,
        double longitude,
        double distanceKm,
        Instant updatedAt
) {
}
