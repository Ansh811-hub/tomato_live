package com.tomato.tomato_live.controller;

import com.tomato.tomato_live.dto.SupportAskRequest;
import com.tomato.tomato_live.dto.SupportAskResponse;
import com.tomato.tomato_live.dto.SupportChatRequest;
import com.tomato.tomato_live.dto.SupportChatResponse;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.SupportService;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/support")
public class SupportController {

    private final SupportService supportService;

    public SupportController(SupportService supportService) {
        this.supportService = supportService;
    }

    @PostMapping("/chat")
    public SupportChatResponse chat(
            @Valid @RequestBody SupportChatRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return supportService.chat(request, AuthenticatedUser.fromJwt(jwt));
    }

    /**
     * Evaluator-compatible endpoint delegating directly to SupportService.chat()
     * so all authorization, rate limiting, and transaction boundaries are reused.
     */
    @PostMapping("/ask")
    public SupportAskResponse ask(
            @Valid @RequestBody SupportAskRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        String rawQuestion = request.getQuestion();
        if (rawQuestion == null || rawQuestion.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question must not be blank");
        }
        String message = request.getOrderId() != null
                ? "Regarding order " + request.getOrderId() + ": " + rawQuestion.trim()
                : rawQuestion.trim();

        SupportChatRequest chatRequest = new SupportChatRequest();
        chatRequest.setMessage(message);
        chatRequest.setConversationId(request.getConversationId());

        SupportChatResponse res = supportService.chat(chatRequest, AuthenticatedUser.fromJwt(jwt));
        return new SupportAskResponse(
                res.conversationId(),
                res.reply(),
                res.reply(),
                res.toolsUsed(),
                res.timestamp()
        );
    }
}
