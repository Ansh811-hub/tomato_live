package com.tomato.tomato_live;

import com.tomato.tomato_live.entity.IdempotencyRecord;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.repository.IdempotencyRecordRepository;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.JwtService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "spring.datasource.hikari.maximum-pool-size=6")
class OrderLifecycleConcurrencyIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final List<UUID> createdOrderIds = Collections.synchronizedList(new ArrayList<>());
    private final List<String> createdIdempotencyKeys = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void cleanupOnlyCreatedTestRecords() {
        for (String key : createdIdempotencyKeys) {
            idempotencyRecordRepository.findByIdempotencyKey(key)
                    .ifPresent(idempotencyRecordRepository::delete);
        }
        createdIdempotencyKeys.clear();

        for (UUID orderId : createdOrderIds) {
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();
    }

    // -------------------------------------------------------------------------
    // 1. Concurrent idempotent order creation
    // -------------------------------------------------------------------------

    @Test
    void fiveConcurrentIdenticalCreateRequestsShouldCreateSingleOrder() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String token = tokenFor(customerId, Role.CUSTOMER);
        String key = trackKey("conc-same-" + UUID.randomUUID());
        String payload = createOrderJson(customerId, restaurantId, "599.00");

        List<HttpResult> results = runConcurrently(5, i ->
                performCreateOrder(token, key, payload)
        );

        assertEquals(5, results.size());
        for (HttpResult result : results) {
            assertEquals(200, result.status(), "Unexpected body: " + result.body());
        }

        Set<String> returnedIds = results.stream()
                .map(r -> extractField(r.body(), "id"))
                .collect(Collectors.toSet());
        assertEquals(1, returnedIds.size());

        UUID createdId = UUID.fromString(returnedIds.iterator().next());
        trackOrder(createdId);

        assertEquals(1L, countOrdersByCustomerAndRestaurant(customerId, restaurantId));
        assertEquals(1L, countIdempotencyRecordsByKey(key));

        IdempotencyRecord record = idempotencyRecordRepository.findByIdempotencyKey(key).orElseThrow();
        assertEquals(createdId, record.getOrderId());
    }

    @Test
    void concurrentSameKeyDifferentPayloadShouldReturnOne200AndOne409() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String token = tokenFor(customerId, Role.CUSTOMER);
        String key = trackKey("conc-diff-" + UUID.randomUUID());

        String payloadA = createOrderJson(customerId, restaurantId, "599.00");
        String payloadB = createOrderJson(customerId, restaurantId, "999.00");

        List<HttpResult> results = runConcurrently(2, i ->
                performCreateOrder(token, key, i == 0 ? payloadA : payloadB)
        );

        List<Integer> statuses = results.stream().map(HttpResult::status).sorted().toList();
        assertEquals(List.of(200, 409), statuses);

        HttpResult winner = results.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
        trackOrder(UUID.fromString(extractField(winner.body(), "id")));

        assertEquals(1L, countOrdersByCustomerAndRestaurant(customerId, restaurantId));
        assertEquals(1L, countIdempotencyRecordsByKey(key));
    }

    @Test
    void concurrentSameKeyDifferentCustomersShouldReturnOne200AndOne403() throws Exception {
        UUID customerA = UUID.randomUUID();
        UUID customerB = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        String key = trackKey("conc-cross-" + UUID.randomUUID());

        String tokenA = tokenFor(customerA, Role.CUSTOMER);
        String tokenB = tokenFor(customerB, Role.CUSTOMER);
        String payloadA = createOrderJson(customerA, restaurantId, "450.00");
        String payloadB = createOrderJson(customerB, restaurantId, "450.00");

        List<HttpResult> results = runConcurrently(2, i ->
                i == 0
                        ? performCreateOrder(tokenA, key, payloadA)
                        : performCreateOrder(tokenB, key, payloadB)
        );

        List<Integer> statuses = results.stream().map(HttpResult::status).sorted().toList();
        assertEquals(List.of(200, 403), statuses);

        HttpResult winner = results.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
        HttpResult loser = results.stream().filter(r -> r.status() == 403).findFirst().orElseThrow();

        UUID winnerOrderId = UUID.fromString(extractField(winner.body(), "id"));
        trackOrder(winnerOrderId);

        // Unauthorized customer must never receive the winning order ID or payload.
        assertTrue(!loser.body().contains(winnerOrderId.toString()));
        assertEquals(1L, countOrdersByRestaurant(restaurantId));
        assertEquals(1L, countIdempotencyRecordsByKey(key));
    }

    // -------------------------------------------------------------------------
    // 2. Concurrent status transitions (deterministic PostgreSQL row-lock barrier)
    // -------------------------------------------------------------------------

    @Test
    void concurrentAcceptAndCancelFromPlacedShouldAllowExactlyOne() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);

        String restaurantToken = tokenFor(restaurantId, Role.RESTAURANT);
        String customerToken = tokenFor(customerId, Role.CUSTOMER);

        List<HttpResult> results = runConcurrentStatusUpdatesWithRowLockBarrier(
                order.getId(),
                () -> performStatusUpdate(restaurantToken, order.getId(), OrderStatus.ACCEPTED),
                () -> performStatusUpdate(customerToken, order.getId(), OrderStatus.CANCELLED)
        );

        List<Integer> statuses = results.stream().map(HttpResult::status).sorted().toList();
        assertEquals(List.of(200, 409), statuses);

        HttpResult winner = results.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
        OrderStatus expectedStatus = OrderStatus.valueOf(extractField(winner.body(), "status"));

        Order persisted = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(expectedStatus, persisted.getStatus());
        assertEquals(1L, persisted.getVersion());
    }

    @Test
    void twoConcurrentDeliverAttemptsShouldAllowExactlyOne() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, riderId, OrderStatus.PICKED_UP);

        String riderToken = tokenFor(riderId, Role.RIDER);

        List<HttpResult> results = runConcurrentStatusUpdatesWithRowLockBarrier(
                order.getId(),
                () -> performStatusUpdate(riderToken, order.getId(), OrderStatus.DELIVERED),
                () -> performStatusUpdate(riderToken, order.getId(), OrderStatus.DELIVERED)
        );

        List<Integer> statuses = results.stream().map(HttpResult::status).sorted().toList();
        assertEquals(List.of(200, 409), statuses);

        Order persisted = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.DELIVERED, persisted.getStatus());
        assertEquals(1L, persisted.getVersion());
    }

    @Test
    void concurrentReadyAndCancelFromAcceptedShouldAllowExactlyOne() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        Order order = persistOrder(customerId, restaurantId, null, OrderStatus.ACCEPTED);

        String restaurantToken = tokenFor(restaurantId, Role.RESTAURANT);
        String customerToken = tokenFor(customerId, Role.CUSTOMER);

        List<HttpResult> results = runConcurrentStatusUpdatesWithRowLockBarrier(
                order.getId(),
                () -> performStatusUpdate(restaurantToken, order.getId(), OrderStatus.READY),
                () -> performStatusUpdate(customerToken, order.getId(), OrderStatus.CANCELLED)
        );

        List<Integer> statuses = results.stream().map(HttpResult::status).sorted().toList();
        assertEquals(List.of(200, 409), statuses);

        HttpResult winner = results.stream().filter(r -> r.status() == 200).findFirst().orElseThrow();
        OrderStatus expectedStatus = OrderStatus.valueOf(extractField(winner.body(), "status"));

        Order persisted = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(expectedStatus, persisted.getStatus());
        assertEquals(1L, persisted.getVersion());
    }

    // -------------------------------------------------------------------------
    // 3. Stale entity test across two independent persistence contexts
    // -------------------------------------------------------------------------

    @Test
    void staleEntityUpdateAcrossPersistenceContextsShouldThrowOptimisticLockException() {
        Order seed = persistOrder(UUID.randomUUID(), UUID.randomUUID(), null, OrderStatus.PLACED);

        EntityManager em1 = entityManagerFactory.createEntityManager();
        EntityManager em2 = entityManagerFactory.createEntityManager();
        try {
            em1.getTransaction().begin();
            Order firstView = em1.find(Order.class, seed.getId());

            em2.getTransaction().begin();
            Order staleView = em2.find(Order.class, seed.getId());

            assertEquals(0L, firstView.getVersion());
            assertEquals(0L, staleView.getVersion());

            // Commit first update: PLACED -> ACCEPTED (version 0 -> 1).
            firstView.setStatus(OrderStatus.ACCEPTED);
            firstView.setUpdatedAt(Instant.now());
            em1.getTransaction().commit();

            // Attempt stale update: PLACED (version 0) -> CANCELLED.
            staleView.setStatus(OrderStatus.CANCELLED);
            staleView.setUpdatedAt(Instant.now());

            PersistenceException ex = assertThrows(PersistenceException.class, () -> em2.flush());
            assertTrue(containsOptimisticLockCause(ex),
                    "Expected OptimisticLockException cause, got: " + ex);
            if (em2.getTransaction().isActive()) {
                em2.getTransaction().rollback();
            }
        } finally {
            em1.close();
            em2.close();
        }

        Order persisted = orderRepository.findById(seed.getId()).orElseThrow();
        assertEquals(OrderStatus.ACCEPTED, persisted.getStatus());
        assertEquals(1L, persisted.getVersion());
    }

    // -------------------------------------------------------------------------
    // 4. Lifecycle and state-machine regression (with M1 authorization intact)
    // -------------------------------------------------------------------------

    @Test
    void fullValidLifecycleAndCustomerCancellationRulesShouldWork() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        String customerToken = tokenFor(customerId, Role.CUSTOMER);
        String restaurantToken = tokenFor(restaurantId, Role.RESTAURANT);
        String riderToken = tokenFor(riderId, Role.RIDER);

        // Full happy path: PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED
        Order happyPath = persistOrder(customerId, restaurantId, riderId, OrderStatus.PLACED);
        assertEquals(200, performStatusUpdate(restaurantToken, happyPath.getId(), OrderStatus.ACCEPTED).status());
        assertEquals(200, performStatusUpdate(restaurantToken, happyPath.getId(), OrderStatus.READY).status());
        assertEquals(200, performStatusUpdate(riderToken, happyPath.getId(), OrderStatus.PICKED_UP).status());
        assertEquals(200, performStatusUpdate(riderToken, happyPath.getId(), OrderStatus.DELIVERED).status());

        Order delivered = orderRepository.findById(happyPath.getId()).orElseThrow();
        assertEquals(OrderStatus.DELIVERED, delivered.getStatus());
        assertEquals(4L, delivered.getVersion());

        // Customer cancellation allowed in PLACED
        Order cancelFromPlaced = persistOrder(customerId, restaurantId, null, OrderStatus.PLACED);
        assertEquals(200, performStatusUpdate(customerToken, cancelFromPlaced.getId(), OrderStatus.CANCELLED).status());
        assertEquals(OrderStatus.CANCELLED, orderRepository.findById(cancelFromPlaced.getId()).orElseThrow().getStatus());

        // Customer cancellation allowed in ACCEPTED (confirmed business rule)
        Order cancelFromAccepted = persistOrder(customerId, restaurantId, null, OrderStatus.ACCEPTED);
        assertEquals(200, performStatusUpdate(customerToken, cancelFromAccepted.getId(), OrderStatus.CANCELLED).status());
        assertEquals(OrderStatus.CANCELLED, orderRepository.findById(cancelFromAccepted.getId()).orElseThrow().getStatus());
    }

    @Test
    void invalidAndTerminalTransitionsShouldReturn409() throws Exception {
        UUID customerId = UUID.randomUUID();
        UUID restaurantId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        String adminToken = tokenFor(UUID.randomUUID(), Role.ADMIN);
        String customerToken = tokenFor(customerId, Role.CUSTOMER);
        String restaurantToken = tokenFor(restaurantId, Role.RESTAURANT);

        Order placed = persistOrder(customerId, restaurantId, riderId, OrderStatus.PLACED);
        Order accepted = persistOrder(customerId, restaurantId, riderId, OrderStatus.ACCEPTED);
        Order ready = persistOrder(customerId, restaurantId, riderId, OrderStatus.READY);
        Order pickedUp = persistOrder(customerId, restaurantId, riderId, OrderStatus.PICKED_UP);
        Order delivered = persistOrder(customerId, restaurantId, riderId, OrderStatus.DELIVERED);
        Order cancelled = persistOrder(customerId, restaurantId, riderId, OrderStatus.CANCELLED);

        // Skip transitions
        assertEquals(409, performStatusUpdate(adminToken, placed.getId(), OrderStatus.READY).status());
        assertEquals(409, performStatusUpdate(adminToken, placed.getId(), OrderStatus.PICKED_UP).status());
        assertEquals(409, performStatusUpdate(adminToken, placed.getId(), OrderStatus.DELIVERED).status());
        assertEquals(409, performStatusUpdate(adminToken, accepted.getId(), OrderStatus.PICKED_UP).status());
        assertEquals(409, performStatusUpdate(adminToken, accepted.getId(), OrderStatus.DELIVERED).status());
        assertEquals(409, performStatusUpdate(adminToken, ready.getId(), OrderStatus.DELIVERED).status());

        // Cancellation blocked after READY and PICKED_UP for CUSTOMER, RESTAURANT, and ADMIN
        assertEquals(409, performStatusUpdate(customerToken, ready.getId(), OrderStatus.CANCELLED).status());
        assertEquals(409, performStatusUpdate(restaurantToken, ready.getId(), OrderStatus.CANCELLED).status());
        assertEquals(409, performStatusUpdate(adminToken, ready.getId(), OrderStatus.CANCELLED).status());
        assertEquals(409, performStatusUpdate(customerToken, pickedUp.getId(), OrderStatus.CANCELLED).status());
        assertEquals(409, performStatusUpdate(adminToken, pickedUp.getId(), OrderStatus.CANCELLED).status());

        // No transition allowed out of DELIVERED or CANCELLED
        for (OrderStatus next : OrderStatus.values()) {
            assertEquals(409, performStatusUpdate(adminToken, delivered.getId(), next).status(),
                    "DELIVERED -> " + next + " must return 409");
            assertEquals(409, performStatusUpdate(adminToken, cancelled.getId(), next).status(),
                    "CANCELLED -> " + next + " must return 409");
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Holds a real PostgreSQL row lock on the target order so both HTTP worker threads
     * read the exact same committed row version via MVCC and block on UPDATE. Once both
     * threads are confirmed waiting in pg_locks, the barrier rolls back and PostgreSQL
     * executes both updates concurrently, deterministically exercising @Version.
     */
    private List<HttpResult> runConcurrentStatusUpdatesWithRowLockBarrier(
            UUID orderId,
            Callable<HttpResult> taskA,
            Callable<HttpResult> taskB) throws Exception {

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(3);

        try {
            Future<Void> lockHolder = executor.submit(() -> {
                TransactionTemplate tx = new TransactionTemplate(transactionManager);
                tx.executeWithoutResult(status -> {
                    jdbcTemplate.queryForObject(
                            "SELECT id FROM orders WHERE id = ? FOR UPDATE",
                            UUID.class,
                            orderId
                    );
                    lockAcquired.countDown();
                    try {
                        if (!releaseLock.await(15, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("Timed out waiting to release row lock barrier");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Interrupted while holding row lock barrier", ex);
                    }
                    status.setRollbackOnly();
                });
                return null;
            });

            assertTrue(lockAcquired.await(10, TimeUnit.SECONDS), "Failed to acquire PostgreSQL row lock barrier");

            Future<HttpResult> futureA = executor.submit(taskA);
            Future<HttpResult> futureB = executor.submit(taskB);

            waitForBlockedUpdateWaiters(2, 10);
            releaseLock.countDown();

            lockHolder.get(15, TimeUnit.SECONDS);
            return List.of(
                    futureA.get(15, TimeUnit.SECONDS),
                    futureB.get(15, TimeUnit.SECONDS)
            );
        } finally {
            releaseLock.countDown();
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private void waitForBlockedUpdateWaiters(int expectedWaiters, long timeoutSeconds) {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (System.nanoTime() < deadlineNanos) {
            Integer waiting = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM pg_stat_activity " +
                            "WHERE datname = current_database() " +
                            "AND wait_event_type = 'Lock' " +
                            "AND state = 'active' " +
                            "AND query ILIKE '%update%orders%'",
                    Integer.class
            );
            if (waiting != null && waiting >= expectedWaiters) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
        throw new IllegalStateException("Timed out waiting for " + expectedWaiters + " concurrent UPDATE waiters");
    }

    private List<HttpResult> runConcurrently(int threadCount, IntTask task) throws Exception {
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        List<Future<HttpResult>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threadCount; i++) {
                final int index = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return task.run(index);
                }));
            }

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();

            List<HttpResult> results = new ArrayList<>();
            for (Future<HttpResult> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    private HttpResult performCreateOrder(String token, String idempotencyKey, String payload) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andReturn();
        return new HttpResult(result.getResponse().getStatus(), result.getResponse().getContentAsString());
    }

    private HttpResult performStatusUpdate(String token, UUID orderId, OrderStatus status) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("status", status.name()));
        MvcResult result = mockMvc.perform(post("/api/orders/{id}/status", orderId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        return new HttpResult(result.getResponse().getStatus(), result.getResponse().getContentAsString());
    }

    private Order persistOrder(UUID customerId, UUID restaurantId, UUID riderId, OrderStatus status) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("499.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        Order saved = orderRepository.saveAndFlush(order);
        trackOrder(saved.getId());
        return saved;
    }

    private long countOrdersByCustomerAndRestaurant(UUID customerId, UUID restaurantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE customer_id = ? AND restaurant_id = ?",
                Long.class,
                customerId,
                restaurantId
        );
        return count == null ? 0L : count;
    }

    private long countOrdersByRestaurant(UUID restaurantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE restaurant_id = ?",
                Long.class,
                restaurantId
        );
        return count == null ? 0L : count;
    }

    private long countIdempotencyRecordsByKey(String key) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_records WHERE idempotency_key = ?",
                Long.class,
                key
        );
        return count == null ? 0L : count;
    }

    private boolean containsOptimisticLockCause(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof OptimisticLockException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String createOrderJson(UUID customerId, UUID restaurantId, String total) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "customerId", customerId,
                "restaurantId", restaurantId,
                "total", total,
                "deliveryAddress", "Sector 62, Noida"
        ));
    }

    private String extractField(String json, String field) {
        var node = objectMapper.readTree(json).get(field);
        assertNotNull(node, "Missing JSON field '" + field + "' in response: " + json);
        return node.asString();
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("conc-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
        try {
            var idField = User.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(user, userId);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to set test user ID", ex);
        }
        return jwtService.generateToken(user);
    }

    private UUID trackOrder(UUID id) {
        createdOrderIds.add(id);
        return id;
    }

    private String trackKey(String key) {
        createdIdempotencyKeys.add(key);
        return key;
    }

    @FunctionalInterface
    private interface IntTask {
        HttpResult run(int index) throws Exception;
    }

    private record HttpResult(int status, String body) {
    }
}
