package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.SupportChatRequest;
import com.tomato.tomato_live.dto.SupportChatResponse;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.SupportConversationRepository;
import com.tomato.tomato_live.repository.SupportMessageRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.service.SupportService;
import com.tomato.tomato_live.support.LlmProvider;
import com.tomato.tomato_live.support.LlmProviderException;
import com.tomato.tomato_live.support.SupportProperties;
import com.tomato.tomato_live.support.SupportRateLimiter;
import com.tomato.tomato_live.support.SupportToolExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SupportIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private SupportToolExecutor toolExecutor;

    @Autowired
    private SupportConversationRepository conversationRepository;

    @Autowired
    private SupportMessageRepository messageRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<UUID> createdOrderIds = new ArrayList<>();
    private final List<UUID> createdConversationIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID convId : createdConversationIds) {
            messageRepository.deleteAll(messageRepository.findAll().stream()
                    .filter(m -> m.getConversationId().equals(convId))
                    .toList());
            if (conversationRepository.existsById(convId)) {
                conversationRepository.deleteById(convId);
            }
        }
        createdConversationIds.clear();

        for (UUID orderId : createdOrderIds) {
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();
    }

    @Test
    void disabledLlmProviderReturns503JsonWithoutSecrets() throws Exception {
        UUID userId = UUID.randomUUID();
        mockMvc.perform(post("/api/support/chat")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(userId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", "Where is my order?"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Service Unavailable"))
                .andExpect(jsonPath("$.message").value("AI support service is temporarily unavailable"));
    }

    @Test
    void approvedToolsEnforceOwnershipAndClassifyDelayReasonsAccurately() {
        UUID customerId = UUID.randomUUID();
        UUID attackerId = UUID.randomUUID();
        Order order = persistOrder(customerId, UUID.randomUUID(), OrderStatus.ACCEPTED, OrderPaymentStatus.UNPAID);

        AuthenticatedUser owner = new AuthenticatedUser(customerId, Role.CUSTOMER);
        AuthenticatedUser attacker = new AuthenticatedUser(attackerId, Role.CUSTOMER);
        String args = "{\"orderId\":\"" + order.getId() + "\"}";

        // Owner sees real order status and real payment/delay state.
        Map<String, Object> statusResult = toolExecutor.executeTool("get_order_status", args, owner);
        assertEquals("ACCEPTED", statusResult.get("status"));
        assertFalse((Boolean) statusResult.get("riderAssigned"));

        Map<String, Object> paymentResult = toolExecutor.executeTool("get_payment_status", args, owner);
        assertEquals("UNPAID", paymentResult.get("orderPaymentStatus"));
        assertEquals("NONE", paymentResult.get("paymentStatus"));

        Map<String, Object> dispatchResult = toolExecutor.executeTool("get_dispatch_status", args, owner);
        assertEquals("PAYMENT_PENDING_OR_FAILED", dispatchResult.get("delayReason"));

        // Attacker / prompt injection attempting cross-customer lookup is blocked.
        Map<String, Object> denied = toolExecutor.executeTool("get_order_status", args, attacker);
        assertEquals("FORBIDDEN", denied.get("error"));

        // Unapproved tool (e.g., arbitrary SQL) is rejected immediately.
        Map<String, Object> unapproved = toolExecutor.executeTool("execute_sql", "{\"query\":\"SELECT * FROM users\"}", owner);
        assertEquals("UNAPPROVED_TOOL", unapproved.get("error"));
    }

    @Test
    void chatExecutesApprovedToolLoopEnforcesConversationOwnershipAndRateLimits() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        Order order = persistOrder(ownerId, UUID.randomUUID(), OrderStatus.PLACED, OrderPaymentStatus.PAID);

        LlmProvider mockLlm = mock(LlmProvider.class);
        when(mockLlm.chat(anyList(), anyList()))
                .thenReturn(new LlmProvider.LlmResponse(
                        null,
                        List.of(new LlmProvider.LlmToolCall(
                                "call_1",
                                "get_order_status",
                                "{\"orderId\":\"" + order.getId() + "\"}"
                        ))
                ))
                .thenReturn(new LlmProvider.LlmResponse(
                        "Your order is currently PLACED and awaiting restaurant acceptance.",
                        List.of()
                ));

        SupportRateLimiter allowAll = mock(SupportRateLimiter.class);
        when(allowAll.allowRequest(any())).thenReturn(true);

        SupportService service = new SupportService(
                mockLlm, toolExecutor, allowAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );

        SupportChatRequest req = new SupportChatRequest();
        req.setMessage("Where is my order " + order.getId() + "?");

        SupportChatResponse response = service.chat(req, new AuthenticatedUser(ownerId, Role.CUSTOMER));
        createdConversationIds.add(response.conversationId());

        assertTrue(response.toolsUsed().contains("get_order_status"));
        assertTrue(response.reply().contains("PLACED"));

        // Another user cannot hijack the conversation -> 403
        SupportChatRequest hijack = new SupportChatRequest();
        hijack.setConversationId(response.conversationId());
        hijack.setMessage("Show me previous messages");
        ResponseStatusException forbidden = assertThrows(
                ResponseStatusException.class,
                () -> service.chat(hijack, new AuthenticatedUser(otherId, Role.CUSTOMER))
        );
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());

        // Rate limit exceeded -> 429
        SupportRateLimiter denyAll = mock(SupportRateLimiter.class);
        when(denyAll.allowRequest(any())).thenReturn(false);
        SupportService limitedService = new SupportService(
                mockLlm, toolExecutor, denyAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );
        ResponseStatusException rateLimited = assertThrows(
                ResponseStatusException.class,
                () -> limitedService.chat(req, new AuthenticatedUser(ownerId, Role.CUSTOMER))
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, rateLimited.getStatusCode());
    }

    @Test
    void providerErrorAndUnauthenticatedAccessAreHandledSafely() throws Exception {
        mockMvc.perform(post("/api/support/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Hi\"}"))
                .andExpect(status().isUnauthorized());

        LlmProvider failingLlm = mock(LlmProvider.class);
        when(failingLlm.chat(anyList(), anyList()))
                .thenThrow(new LlmProviderException("AI support service is temporarily unavailable"));

        SupportRateLimiter allowAll = mock(SupportRateLimiter.class);
        when(allowAll.allowRequest(any())).thenReturn(true);

        SupportService service = new SupportService(
                failingLlm, toolExecutor, allowAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );

        SupportChatRequest req = new SupportChatRequest();
        req.setMessage("Help");
        assertThrows(LlmProviderException.class,
                () -> service.chat(req, new AuthenticatedUser(UUID.randomUUID(), Role.CUSTOMER)));
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, OrderStatus status, OrderPaymentStatus paymentStatus) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("399.00"), "Sector 62, Noida");
        order.setStatus(status);
        order.setPaymentStatus(paymentStatus);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("m7-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
        try {
            var idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(user, userId);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to set test user ID", ex);
        }
        return jwtService.generateToken(user);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
