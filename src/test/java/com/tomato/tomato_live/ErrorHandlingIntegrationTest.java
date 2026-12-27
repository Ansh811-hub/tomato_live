package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.exception.GlobalExceptionHandler;
import com.tomato.tomato_live.security.JwtService;
import jakarta.persistence.OptimisticLockException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ErrorHandlingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    private final GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();

    @Test
    void missingIdempotencyKeyHeaderShouldReturn400Json() throws Exception {
        UUID customerId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(customerId)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message", containsString("Idempotency-Key")));
    }

    @Test
    void blankIdempotencyKeyHeaderShouldReturn400Json() throws Exception {
        UUID customerId = UUID.randomUUID();

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .header("Idempotency-Key", "   ")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(customerId)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void idempotencyKeyExceeding255CharactersShouldReturn400Json() throws Exception {
        UUID customerId = UUID.randomUUID();
        String overLengthKey = "k".repeat(256);

        mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(customerId, Role.CUSTOMER)))
                        .header("Idempotency-Key", overLengthKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createOrderJson(customerId)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message", containsString("255")));
    }

    @Test
    void malformedJsonShouldReturn400JsonWithoutInternalDetails() throws Exception {
        String token = tokenFor(UUID.randomUUID(), Role.ADMIN);

        MvcResult result = mockMvc.perform(post("/api/orders/{id}/status", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Malformed request body or invalid field value"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("jackson"));
        assertFalse(body.contains("JsonParseException"));
    }

    @Test
    void invalidOrderStatusEnumValueShouldReturn400Json() throws Exception {
        String token = tokenFor(UUID.randomUUID(), Role.ADMIN);

        MvcResult result = mockMvc.perform(post("/api/orders/{id}/status", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"TELEPORTED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Malformed request body or invalid field value"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertFalse(body.contains("OrderStatus"));
        assertFalse(body.contains("TELEPORTED"));
    }

    @Test
    void responseStatusExceptionShouldPreserveStandardErrorStructure() throws Exception {
        String token = tokenFor(UUID.randomUUID(), Role.ADMIN);

        mockMvc.perform(get("/api/orders/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(token)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void constraintViolationExceptionHandlerShouldReturn400Json() {
        @SuppressWarnings("unchecked")
        ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
        when(violation.getMessage()).thenReturn("Header value is invalid");

        ConstraintViolationException ex = new ConstraintViolationException(Set.of(violation));
        ResponseEntity<Map<String, Object>> response = exceptionHandler.handleConstraintViolationException(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        Map<String, Object> body = response.getBody();
        assertNotNull(body);
        assertNotNull(body.get("timestamp"));
        assertEquals(400, body.get("status"));
        assertEquals("Bad Request", body.get("error"));
        assertEquals("Header value is invalid", body.get("message"));
    }

    @Test
    void optimisticLockExceptionsShouldMapTo409ConflictJson() {
        ResponseEntity<Map<String, Object>> springResponse =
                exceptionHandler.handleOptimisticLockException(
                        new ObjectOptimisticLockingFailureException(Order.class, UUID.randomUUID())
                );
        assertOptimisticLockConflict(springResponse);

        ResponseEntity<Map<String, Object>> jpaResponse =
                exceptionHandler.handleOptimisticLockException(
                        new OptimisticLockException("Row was updated or deleted by another transaction")
                );
        assertOptimisticLockConflict(jpaResponse);
    }

    private void assertOptimisticLockConflict(ResponseEntity<Map<String, Object>> response) {
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        Map<String, Object> body = response.getBody();
        assertNotNull(body);
        assertNotNull(body.get("timestamp"));
        assertEquals(409, body.get("status"));
        assertEquals("Conflict", body.get("error"));
        assertEquals("Order was modified by another request. Please retry.", body.get("message"));
    }

    private String createOrderJson(UUID customerId) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "restaurantId", UUID.randomUUID(),
                "total", "499.00",
                "deliveryAddress", "Sector 62, Noida"
        ));
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("err-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
