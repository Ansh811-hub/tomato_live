package com.tomato.tomato_live.dto;

import com.tomato.tomato_live.entity.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record TrackingEvent(
        String eventId,
        String type,
        UUID orderId,
        OrderStatus orderStatus,
        UUID riderId,
        Boolean riderOnline,
        Double latitude,
        Double longitude,
        EtaEstimate eta,
        Instant timestamp
) {
}
