package com.tomato.tomato_live.dto;

import java.time.Instant;

public record EtaEstimate(
        Integer estimatedMinutes,
        Instant estimatedArrivalAt,
        Double distanceKm,
        String method,
        boolean uncertain,
        String note
) {
    public static EtaEstimate unavailable(String note) {
        return new EtaEstimate(null, null, null, "UNAVAILABLE", true, note);
    }
}
