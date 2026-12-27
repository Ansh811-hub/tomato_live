package com.tomato.tomato_live.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SupportChatResponse(
        UUID conversationId,
        String reply,
        List<String> toolsUsed,
        Instant timestamp
) {
}
