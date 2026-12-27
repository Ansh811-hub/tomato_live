package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class OrderListIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private JwtService jwtService;

    private final List<UUID> createdOrderIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID id : createdOrderIds) {
            if (orderRepository.existsById(id)) {
                orderRepository.deleteById(id);
            }
        }
        createdOrderIds.clear();
    }

    @Test
    void listOrdersIsStrictlyScopedByAuthenticatedRoleAndOwnership() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        UUID restaurantA = UUID.randomUUID();
        UUID restaurantB = UUID.randomUUID();
        UUID riderA = UUID.randomUUID();
        UUID admin = UUID.randomUUID();

        Order orderA = persistOrder(customerA, restaurantA, riderA, OrderStatus.PICKED_UP);
        Order orderB = persistOrder(customerB, restaurantB, null, OrderStatus.PLACED);

        // Customer A sees only order A.
        mockMvc.perform(get("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerA, Role.CUSTOMER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(orderA.getId().toString()));

        // Restaurant B sees only order B.
        mockMvc.perform(get("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(restaurantB, Role.RESTAURANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(orderB.getId().toString()));

        // Rider A sees only assigned order A.
        mockMvc.perform(get("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderA, Role.RIDER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(orderA.getId().toString()));

        // Admin sees both latest orders (bounded by limit=2).
        mockMvc.perform(get("/api/orders?limit=2")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(admin, Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Unauthenticated -> 401.
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized());
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, UUID riderId, OrderStatus status) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("299.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        order.setPaymentStatus(OrderPaymentStatus.PAID);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("list-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
