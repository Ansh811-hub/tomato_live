package com.tomato.tomato_live.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public class SupportAskRequest {

    @JsonAlias("message")
    @Size(max = 1000, message = "Question must not exceed 1000 characters")
    private String question;

    @JsonAlias("order_id")
    private UUID orderId;

    @JsonAlias("conversation_id")
    private UUID conversationId;

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public void setOrderId(UUID orderId) {
        this.orderId = orderId;
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public void setConversationId(UUID conversationId) {
        this.conversationId = conversationId;
    }
}
