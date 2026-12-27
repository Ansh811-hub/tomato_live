package com.tomato.tomato_live.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SupportAskResponse(
        UUID conversationId,
        String answer,
        String reply,
        List<String> toolsUsed,
        Instant timestamp
) {
}
