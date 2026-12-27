package com.tomato.tomato_live;

import com.tomato.tomato_live.controller.OrderTrackingController;
import com.tomato.tomato_live.dto.CreatePaymentRequest;
import com.tomato.tomato_live.dto.PaymentResponse;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.SupportChatRequest;
import com.tomato.tomato_live.dto.SupportChatResponse;
import com.tomato.tomato_live.dto.UpdateRiderLocationRequest;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderPaymentStatus;
import com.tomato.tomato_live.entity.OrderStatus;
import com.tomato.tomato_live.entity.PaymentStatus;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.SupportConversation;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.repository.PaymentRepository;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import com.tomato.tomato_live.repository.SupportConversationRepository;
import com.tomato.tomato_live.repository.SupportMessageRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.service.DispatchWorkerService;
import com.tomato.tomato_live.service.OrderService;
import com.tomato.tomato_live.service.OrderTrackingService;
import com.tomato.tomato_live.service.PaymentService;
import com.tomato.tomato_live.service.RiderLocationService;
import com.tomato.tomato_live.service.RiderProfileService;
import com.tomato.tomato_live.service.SupportService;
import com.tomato.tomato_live.support.LlmProvider;
import com.tomato.tomato_live.support.LlmProviderException;
import com.tomato.tomato_live.support.SupportProperties;
import com.tomato.tomato_live.support.SupportRateLimiter;
import com.tomato.tomato_live.support.SupportToolExecutor;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import com.tomato.tomato_live.tracking.TrackingStreamManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@TestPropertySource(properties = {
        "rider.location.key-prefix=test:hardening:"
})
class FinalHardeningIntegrationTest {

    @Autowired
    private SupportToolExecutor toolExecutor;

    @Autowired
    private SupportConversationRepository conversationRepository;

    @Autowired
    private SupportMessageRepository messageRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderService orderService;

    @Autowired
    private RiderLocationService riderLocationService;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private RiderProfileRepository riderProfileRepository;

    @Autowired
    private RiderProfileService riderProfileService;

    @Autowired
    private DispatchWorkerService dispatchWorkerService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ConfigurableApplicationContext webContext;

    private final List<UUID> createdOrderIds = new ArrayList<>();
    private final List<UUID> createdPaymentIds = new ArrayList<>();
    private final List<UUID> createdRiderIds = new ArrayList<>();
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

        for (UUID paymentId : createdPaymentIds) {
            if (paymentRepository.existsById(paymentId)) {
                paymentRepository.deleteById(paymentId);
            }
        }
        createdPaymentIds.clear();

        for (UUID orderId : createdOrderIds) {
            if (orderRepository.existsById(orderId)) {
                orderRepository.deleteById(orderId);
            }
        }
        createdOrderIds.clear();

        for (UUID riderId : createdRiderIds) {
            if (riderProfileRepository.existsById(riderId)) {
                riderProfileRepository.deleteById(riderId);
            }
            String member = riderId.toString();
            redisTemplate.opsForZSet().remove(riderLocationStore.geoKey(), member);
            redisTemplate.opsForZSet().remove(riderLocationStore.lastSeenKey(), member);
            redisTemplate.opsForSet().remove(riderLocationStore.availableKey(), member);
            redisTemplate.delete(riderLocationStore.stateKey(riderId));
            redisTemplate.delete(riderLocationStore.activeOrderHintKey(riderId));
        }
        createdRiderIds.clear();
    }

    @Test
    void llmCallRunsOutsideDatabaseTransactionAndFailsCleanlyWithoutOrphanMessages() {
        UUID userId = UUID.randomUUID();
        AtomicBoolean txActiveDuringLlm = new AtomicBoolean(true);

        LlmProvider mockLlm = mock(LlmProvider.class);
        when(mockLlm.chat(anyList(), anyList())).thenAnswer(invocation -> {
            txActiveDuringLlm.set(TransactionSynchronizationManager.isActualTransactionActive());
            return new LlmProvider.LlmResponse("Checked your order.", List.of());
        });

        SupportRateLimiter allowAll = mock(SupportRateLimiter.class);
        when(allowAll.allowRequest(any())).thenReturn(true);

        SupportService service = new SupportService(
                mockLlm, toolExecutor, allowAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );

        SupportChatRequest req = new SupportChatRequest();
        req.setMessage("Status please");
        SupportChatResponse res = service.chat(req, new AuthenticatedUser(userId, Role.CUSTOMER));
        createdConversationIds.add(res.conversationId());

        assertFalse(txActiveDuringLlm.get(), "LLM HTTP call must NOT execute inside an active DB transaction");
        assertEquals(2, messageRepository.findAll().stream()
                .filter(m -> m.getConversationId().equals(res.conversationId())).count());

        // Partial failure: LLM throws -> NO new conversation or dangling user message persisted.
        LlmProvider failingLlm = mock(LlmProvider.class);
        when(failingLlm.chat(anyList(), anyList())).thenThrow(new LlmProviderException("down"));
        SupportService failingService = new SupportService(
                failingLlm, toolExecutor, allowAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );

        SupportChatRequest existingReq = new SupportChatRequest();
        existingReq.setConversationId(res.conversationId());
        existingReq.setMessage("This will fail");
        assertThrows(LlmProviderException.class,
                () -> failingService.chat(existingReq, new AuthenticatedUser(userId, Role.CUSTOMER)));
        assertEquals(2, messageRepository.findAll().stream()
                .filter(m -> m.getConversationId().equals(res.conversationId())).count());
    }

    @Test
    void concurrentSupportTurnsOnSameConversationRejectStaleVersionWith409() throws Exception {
        UUID userId = UUID.randomUUID();
        SupportConversation conv = conversationRepository.saveAndFlush(new SupportConversation(userId, Instant.now()));
        createdConversationIds.add(conv.getId());

        CountDownLatch bothInLlm = new CountDownLatch(2);
        CountDownLatch releaseLlm = new CountDownLatch(1);
        LlmProvider slowLlm = mock(LlmProvider.class);
        when(slowLlm.chat(anyList(), anyList())).thenAnswer(invocation -> {
            bothInLlm.countDown();
            assertTrue(bothInLlm.await(5, TimeUnit.SECONDS));
            assertTrue(releaseLlm.await(5, TimeUnit.SECONDS));
            return new LlmProvider.LlmResponse("Reply", List.of());
        });

        SupportRateLimiter allowAll = mock(SupportRateLimiter.class);
        when(allowAll.allowRequest(any())).thenReturn(true);
        SupportService service = new SupportService(
                slowLlm, toolExecutor, allowAll, new SupportProperties(),
                conversationRepository, messageRepository, objectMapper, transactionManager
        );

        AuthenticatedUser actor = new AuthenticatedUser(userId, Role.CUSTOMER);
        Callable<Integer> turn = () -> {
            try {
                SupportChatRequest r = new SupportChatRequest();
                r.setConversationId(conv.getId());
                r.setMessage("Concurrent question");
                service.chat(r, actor);
                return 200;
            } catch (ResponseStatusException ex) {
                return ex.getStatusCode().value();
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(turn);
            Future<Integer> f2 = pool.submit(turn);
            assertTrue(bothInLlm.await(5, TimeUnit.SECONDS));
            releaseLlm.countDown();
            List<Integer> codes = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertTrue(codes.contains(200));
            assertTrue(codes.contains(409));
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }

        // Only the winning turn's 2 messages (USER + ASSISTANT) are stored.
        assertEquals(2, messageRepository.findAll().stream()
                .filter(m -> m.getConversationId().equals(conv.getId())).count());
    }

    @Test
    @SuppressWarnings("unchecked")
    void supportRateLimiterFailsClosedWhenEnabledAndRedisUnavailable() {
        UUID userId = UUID.randomUUID();
        StringRedisTemplate mockRedis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(mockRedis.opsForValue()).thenReturn(valueOps);

        SupportProperties enabledProps = new SupportProperties();
        enabledProps.setEnabled(true);
        enabledProps.setRateLimitPerMinute(2);
        SupportRateLimiter enabledLimiter = new SupportRateLimiter(mockRedis, enabledProps);

        // Normal operation up to limit, then denied.
        when(valueOps.increment(anyString())).thenReturn(1L, 2L, 3L);
        assertTrue(enabledLimiter.allowRequest(userId));
        assertTrue(enabledLimiter.allowRequest(userId));
        assertFalse(enabledLimiter.allowRequest(userId));

        // Redis failure -> fail closed with 503.
        when(valueOps.increment(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> enabledLimiter.allowRequest(userId)
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatusCode());

        // Disabled mode preserves existing bypass behavior.
        SupportProperties disabledProps = new SupportProperties();
        disabledProps.setEnabled(false);
        SupportRateLimiter disabledLimiter = new SupportRateLimiter(mockRedis, disabledProps);
        assertTrue(disabledLimiter.allowRequest(userId));
    }

    @Test
    void concurrentPaymentCreationAllowsOnlyOneActiveIntentAndChecksCurrencyOnReplay() throws Exception {
        UUID customerId = UUID.randomUUID();
        Order order = persistOrder(customerId, UUID.randomUUID(), null, OrderStatus.PLACED, OrderPaymentStatus.UNPAID);

        AuthenticatedUser actor = new AuthenticatedUser(customerId, Role.CUSTOMER);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Object> createWithNewKey = () -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                try {
                    CreatePaymentRequest req = new CreatePaymentRequest();
                    req.setOrderId(order.getId());
                    req.setCurrency("INR");
                    return paymentService.createPayment(req, "pay-conc-" + UUID.randomUUID(), actor);
                } catch (ResponseStatusException ex) {
                    return ex.getStatusCode().value();
                }
            };

            Future<Object> f1 = pool.submit(createWithNewKey);
            Future<Object> f2 = pool.submit(createWithNewKey);
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Object r1 = f1.get(15, TimeUnit.SECONDS);
            Object r2 = f2.get(15, TimeUnit.SECONDS);
            int created = 0;
            int conflicts = 0;
            PaymentResponse winner = null;
            for (Object r : List.of(r1, r2)) {
                if (r instanceof PaymentResponse pr) {
                    created++;
                    winner = pr;
                    createdPaymentIds.add(pr.id());
                } else if (Integer.valueOf(409).equals(r)) {
                    conflicts++;
                }
            }
            assertEquals(1, created);
            assertEquals(1, conflicts);

            // Idempotent replay with DIFFERENT currency must return 409 Conflict.
            String winningKey = paymentRepository.findById(winner.id()).orElseThrow().getIdempotencyKey();
            CreatePaymentRequest diffCurrency = new CreatePaymentRequest();
            diffCurrency.setOrderId(order.getId());
            diffCurrency.setCurrency("USD");
            ResponseStatusException currencyMismatch = assertThrows(
                    ResponseStatusException.class,
                    () -> paymentService.createPayment(diffCurrency, winningKey, actor)
            );
            assertEquals(HttpStatus.CONFLICT, currencyMismatch.getStatusCode());

            // Mark first payment FAILED -> new retry payment intent MUST succeed while preserving history.
            var entity = paymentRepository.findById(winner.id()).orElseThrow();
            entity.setStatus(PaymentStatus.FAILED);
            paymentRepository.saveAndFlush(entity);

            CreatePaymentRequest retryReq = new CreatePaymentRequest();
            retryReq.setOrderId(order.getId());
            retryReq.setCurrency("INR");
            PaymentResponse retry = paymentService.createPayment(retryReq, "pay-retry-" + UUID.randomUUID(), actor);
            createdPaymentIds.add(retry.id());
            assertEquals(PaymentStatus.PENDING, retry.status());
            assertEquals(2, paymentRepository.findAll().stream()
                    .filter(p -> p.getOrderId().equals(order.getId())).count());
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void activeOrderHintSkipsPostgresReadsForIdleRidersAndFallsBackOnMissOrRedisError() {
        UUID riderId = UUID.randomUUID();
        RiderLocationStore mockStore = mock(RiderLocationStore.class);
        OrderRepository mockOrderRepo = mock(OrderRepository.class);
        OrderTrackingEventPublisher mockPub = mock(OrderTrackingEventPublisher.class);
        EtaEstimator mockEta = mock(EtaEstimator.class);
        RiderProfileService mockProfileService = mock(RiderProfileService.class);

        RiderLocationService service = new RiderLocationService(
                mockStore, mockOrderRepo, mockPub, mockEta, mockProfileService
        );
        when(mockStore.updateLocation(any(), any(Double.class), any(Double.class), any()))
                .thenReturn(new RiderLocationResponse(riderId, 28.6279, 77.3649, true, true, Instant.now()));

        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest();
        req.setLatitude(28.6279);
        req.setLongitude(77.3649);
        AuthenticatedUser actor = new AuthenticatedUser(riderId, Role.RIDER);

        // Idle hint "0" -> zero PostgreSQL reads.
        when(mockStore.getActiveOrderHint(riderId)).thenReturn(Optional.of(false));
        service.updateLocation(riderId, req, actor);
        verify(mockOrderRepo, never()).findActiveOrdersByRiderId(riderId);

        // Cache miss -> queries PostgreSQL once and caches false hint.
        when(mockStore.getActiveOrderHint(riderId)).thenReturn(Optional.empty());
        when(mockOrderRepo.findActiveOrdersByRiderId(riderId)).thenReturn(List.of());
        service.updateLocation(riderId, req, actor);
        verify(mockOrderRepo, times(1)).findActiveOrdersByRiderId(riderId);
        verify(mockStore).setActiveOrderHint(riderId, false);

        // Redis failure on hint read -> safely falls back to PostgreSQL.
        when(mockStore.getActiveOrderHint(riderId)).thenThrow(new RedisConnectionFailureException("down"));
        service.updateLocation(riderId, req, actor);
        verify(mockOrderRepo, times(2)).findActiveOrdersByRiderId(riderId);
    }

    @Test
    void manualRiderPauseSurvivesDeliveryCompletionAndWorkerReconciliation() {
        UUID riderId = UUID.randomUUID();
        createdRiderIds.add(riderId);
        AuthenticatedUser riderActor = new AuthenticatedUser(riderId, Role.RIDER);

        // Rider comes online with explicit available=true.
        UpdateRiderLocationRequest goOnline = new UpdateRiderLocationRequest();
        goOnline.setLatitude(28.6279);
        goOnline.setLongitude(77.3649);
        goOnline.setAvailable(true);
        RiderLocationResponse onlineRes = riderLocationService.updateLocation(riderId, goOnline, riderActor);
        assertTrue(onlineRes.isAvailable());

        // Rider takes an active order (capacity 2 -> 1 active).
        Order order = persistOrder(UUID.randomUUID(), UUID.randomUUID(), riderId, OrderStatus.PICKED_UP, OrderPaymentStatus.PAID);
        RiderProfile profile = riderProfileService.getOrCreateForUpdate(riderId);
        profile.reserveCapacity();
        riderProfileRepository.saveAndFlush(profile);
        riderLocationService.markHasActiveOrderBestEffort(riderId);

        // Rider explicitly pauses availability (available=false).
        UpdateRiderLocationRequest pauseReq = new UpdateRiderLocationRequest();
        pauseReq.setLatitude(28.6280);
        pauseReq.setLongitude(77.3650);
        pauseReq.setAvailable(false);
        RiderLocationResponse pausedRes = riderLocationService.updateLocation(riderId, pauseReq, riderActor);
        assertFalse(pausedRes.isAvailable());
        assertTrue(riderProfileRepository.findById(riderId).orElseThrow().isManuallyPaused());

        // Completing the delivery must NOT override manual pause back to available=true.
        orderService.updateOrderStatus(order.getId(), OrderStatus.DELIVERED, riderActor);
        RiderLocationResponse afterDelivery = riderLocationStore.findLatestLocation(
                riderId, riderLocationStore.currentRedisTime()
        ).orElseThrow();
        assertFalse(afterDelivery.isAvailable());
        assertTrue(riderProfileRepository.findById(riderId).orElseThrow().isManuallyPaused());
        // Active-order hint was invalidated on delivery.
        assertTrue(riderLocationStore.getActiveOrderHint(riderId).isEmpty());

        // Worker reconciliation must keep paused rider unavailable without touching coords or updatedAt.
        redisTemplate.opsForHash().put(riderLocationStore.stateKey(riderId), "available", "true");
        redisTemplate.opsForSet().add(riderLocationStore.availableKey(), riderId.toString());
        dispatchWorkerService.runOnce();
        RiderLocationResponse afterReconcile = riderLocationStore.findLatestLocation(
                riderId, riderLocationStore.currentRedisTime()
        ).orElseThrow();
        assertFalse(afterReconcile.isAvailable());
        assertEquals(afterDelivery.getLatitude(), afterReconcile.getLatitude(), 1e-6);
        assertEquals(afterDelivery.getLongitude(), afterReconcile.getLongitude(), 1e-6);
        assertEquals(afterDelivery.getUpdatedAt(), afterReconcile.getUpdatedAt());

        // Explicit available=true reactivates rider cleanly.
        RiderLocationResponse resumed = riderLocationService.updateLocation(riderId, goOnline, riderActor);
        assertTrue(resumed.isAvailable());
        assertFalse(riderProfileRepository.findById(riderId).orElseThrow().isManuallyPaused());
    }

    @Test
    void apiContextLoadsTrackingBeansWhileWorkerContextExcludesThem() {
        // Servlet API context loads SSE & tracking beans.
        assertEquals(1, webContext.getBeansOfType(TrackingStreamManager.class).size());
        assertTrue(webContext.containsBean("trackingMessageListenerContainer"));
        assertEquals(1, webContext.getBeansOfType(OrderTrackingService.class).size());
        assertEquals(1, webContext.getBeansOfType(OrderTrackingController.class).size());

        // Non-web worker context excludes SSE, heartbeat, Pub/Sub listener, and tracking controller/service.
        try (ConfigurableApplicationContext workerCtx = new SpringApplicationBuilder(TomatoLiveApplication.class)
                .web(WebApplicationType.NONE)
                .properties(
                        "dispatch.worker.enabled=false",
                        "security.jwt.secret=dG9tYXRvLWxpdmUtdGVzdC1vbmx5LWp3dC1zZWNyZXQta2V5LTI1Ni1iaXQ=",
                        "security.jwt.issuer=tomato-live-test",
                        "payment.webhook-secret=whsec_aiopen_r2_test",
                        "support.llm.enabled=false"
                )
                .run()) {
            assertTrue(workerCtx.getBeansOfType(TrackingStreamManager.class).isEmpty());
            assertFalse(workerCtx.containsBean("trackingMessageListenerContainer"));
            assertTrue(workerCtx.getBeansOfType(OrderTrackingService.class).isEmpty());
            assertTrue(workerCtx.getBeansOfType(OrderTrackingController.class).isEmpty());
            assertEquals(1, workerCtx.getBeansOfType(DispatchWorkerService.class).size());
        }
    }

    private Order persistOrder(
            UUID customerId,
            UUID restaurantId,
            UUID riderId,
            OrderStatus status,
            OrderPaymentStatus paymentStatus) {
        Order order = new Order(customerId, restaurantId, new BigDecimal("499.00"), "Sector 62, Noida");
        order.setRiderId(riderId);
        order.setStatus(status);
        order.setPaymentStatus(paymentStatus);
        Order saved = orderRepository.saveAndFlush(order);
        createdOrderIds.add(saved.getId());
        return saved;
    }
}
