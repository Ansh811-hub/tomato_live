
package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.CreateOrderRequest;
import com.tomato.tomato_live.dto.OrderResponse;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.OrderService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class OrderIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Test
    void sameIdempotencyKeyShouldReturnSameOrder() {

        CreateOrderRequest request = new CreateOrderRequest();

        request.setCustomerId(UUID.randomUUID());
        request.setRestaurantId(UUID.randomUUID());
        request.setTotal(new BigDecimal("599.00"));
        request.setDeliveryAddress("Sector 62, Noida");

        String idempotencyKey = "test-" + UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(request.getCustomerId(), Role.CUSTOMER);

        // First request creates the order.
        OrderResponse firstResponse =
                orderService.createOrder(request, idempotencyKey, actor);

        // Second request uses the same key.
        OrderResponse secondResponse =
                orderService.createOrder(request, idempotencyKey, actor);

        assertNotNull(firstResponse.getId());

        // Both requests must return the same order.
        assertEquals(firstResponse.getId(), secondResponse.getId());

        // The returned order must actually exist in PostgreSQL.
        assertTrue(orderRepository.existsById(firstResponse.getId()));
    }
}


// What this tests:
//- @SpringBootTest starts the Spring application context.
//- Spring attempts to initialize your controllers, services, repositories and database configuration.
//- contextLoads() passes if the application context starts successfully.