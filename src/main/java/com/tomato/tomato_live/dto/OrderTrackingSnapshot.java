package com.tomato.tomato_live.dto;

import com.tomato.tomato_live.entity.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record OrderTrackingSnapshot(
        UUID orderId,
        OrderStatus status,
        String paymentStatus,
        UUID assignedRiderId,
        Boolean riderOnline,
        Boolean riderAvailable,
        Double latitude,
        Double longitude,
        Instant lastLocationUpdateAt,
        EtaEstimate eta,
        Instant snapshotAt
) {
}
