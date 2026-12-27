package com.tomato.tomato_live.dto;

import java.util.List;
import java.util.UUID;

public record EvalActorsResponse(
        List<EvalActor> riders,
        List<EvalActor> restaurants,
        List<EvalActor> customers
) {
    public record EvalActor(
            UUID id,
            String email,
            String role,
            String token,
            Integer capacity,
            Double latitude,
            Double longitude
    ) {
    }
}
