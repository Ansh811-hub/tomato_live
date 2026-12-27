package com.tomato.tomato_live.tracking;

import com.tomato.tomato_live.dto.OrderTrackingSnapshot;
import com.tomato.tomato_live.dto.TrackingEvent;
import com.tomato.tomato_live.entity.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Manages local SSE emitters fed by Redis Pub/Sub so multiple API instances
 * share real-time order tracking events without local in-memory cross-instance coupling.
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class TrackingStreamManager implements MessageListener, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TrackingStreamManager.class);
    private static final int MAX_PENDING_EVENTS = 50;

    private final ObjectMapper objectMapper;
    private final TrackingProperties properties;
    private final ConcurrentHashMap<UUID, Set<ClientConnection>> connectionsByOrder = new ConcurrentHashMap<>();
    private final AtomicInteger activeConnections = new AtomicInteger(0);
    private final ExecutorService dispatchExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeatExecutor;

    public TrackingStreamManager(ObjectMapper objectMapper, TrackingProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        long intervalSec = properties.getHeartbeatIntervalSeconds();
        this.heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeats, intervalSec, intervalSec, TimeUnit.SECONDS);
    }

    public SseEmitter register(UUID orderId, OrderTrackingSnapshot initialSnapshot) {
        return register(orderId, () -> initialSnapshot);
    }

    /**
     * Registers the emitter BEFORE taking the fresh snapshot so events arriving during
     * snapshot construction are buffered and flushed in order without missed-event races.
     * Per-connection synchronization prevents concurrent SseEmitter.send() corruption.
     */
    public SseEmitter register(UUID orderId, Supplier<OrderTrackingSnapshot> snapshotSupplier) {
        int current = activeConnections.incrementAndGet();
        if (current > properties.getMaxConnections()) {
            activeConnections.decrementAndGet();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Tracking stream capacity reached. Please retry shortly."
            );
        }

        SseEmitter emitter = new SseEmitter(properties.getSseTimeoutMs());
        ClientConnection connection = new ClientConnection(emitter);
        Set<ClientConnection> orderConnections = connectionsByOrder.computeIfAbsent(
                orderId,
                ignored -> new CopyOnWriteArraySet<>()
        );
        orderConnections.add(connection);

        Runnable cleanup = () -> removeConnection(orderId, connection);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        OrderTrackingSnapshot initialSnapshot;
        try {
            initialSnapshot = snapshotSupplier.get();
        } catch (RuntimeException ex) {
            cleanup.run();
            throw ex;
        }

        synchronized (connection) {
            try {
                emitter.send(SseEmitter.event()
                        .id(UUID.randomUUID().toString())
                        .name("SNAPSHOT")
                        .data(initialSnapshot, MediaType.APPLICATION_JSON));

                boolean terminal = isTerminal(initialSnapshot.status());
                if (terminal) {
                    connection.pendingEvents.clear();
                    connection.snapshotSent = true;
                    emitter.complete();
                    cleanup.run();
                    return emitter;
                }

                connection.snapshotSent = true;
                while (!connection.pendingEvents.isEmpty()) {
                    TrackingEvent queued = connection.pendingEvents.pollFirst();
                    boolean queuedTerminal = sendEventLocked(orderId, connection, queued);
                    if (queuedTerminal) {
                        break;
                    }
                }
            } catch (IOException | IllegalStateException ex) {
                cleanup.run();
            }
        }

        return emitter;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String json = new String(message.getBody(), StandardCharsets.UTF_8);
            TrackingEvent event = objectMapper.readValue(json, TrackingEvent.class);
            if (event == null || event.orderId() == null) {
                return;
            }
            broadcastLocal(event.orderId(), event);
        } catch (RuntimeException ex) {
            log.warn("Ignoring malformed tracking Pub/Sub message", ex);
        }
    }

    public void broadcastLocal(UUID orderId, TrackingEvent event) {
        Set<ClientConnection> connections = connectionsByOrder.get(orderId);
        if (connections == null || connections.isEmpty()) {
            return;
        }

        for (ClientConnection connection : connections) {
            // Dispatch per connection asynchronously so a slow client never blocks others.
            dispatchExecutor.execute(() -> {
                synchronized (connection) {
                    if (!connection.snapshotSent) {
                        if (connection.pendingEvents.size() >= MAX_PENDING_EVENTS) {
                            connection.pendingEvents.pollFirst();
                        }
                        connection.pendingEvents.addLast(event);
                        return;
                    }
                    try {
                        sendEventLocked(orderId, connection, event);
                    } catch (IOException | IllegalStateException ex) {
                        removeConnection(orderId, connection);
                    }
                }
            });
        }
    }

    private boolean sendEventLocked(UUID orderId, ClientConnection connection, TrackingEvent event)
            throws IOException {
        boolean terminal = "ORDER_TERMINAL".equals(event.type())
                || isTerminal(event.orderStatus());
        connection.emitter.send(SseEmitter.event()
                .id(event.eventId())
                .name(event.type())
                .data(event, MediaType.APPLICATION_JSON));
        if (terminal) {
            connection.emitter.complete();
            removeConnection(orderId, connection);
        }
        return terminal;
    }

    public int getActiveConnectionCount() {
        return activeConnections.get();
    }

    private void sendHeartbeats() {
        if (connectionsByOrder.isEmpty()) {
            return;
        }
        Map<String, String> payload = Map.of("timestamp", Instant.now().toString());
        for (Map.Entry<UUID, Set<ClientConnection>> entry : connectionsByOrder.entrySet()) {
            UUID orderId = entry.getKey();
            for (ClientConnection connection : entry.getValue()) {
                dispatchExecutor.execute(() -> {
                    synchronized (connection) {
                        if (!connection.snapshotSent) {
                            return;
                        }
                        try {
                            connection.emitter.send(SseEmitter.event()
                                    .name("HEARTBEAT")
                                    .data(payload, MediaType.APPLICATION_JSON));
                        } catch (IOException | IllegalStateException ex) {
                            removeConnection(orderId, connection);
                        }
                    }
                });
            }
        }
    }

    private void removeConnection(UUID orderId, ClientConnection connection) {
        Set<ClientConnection> orderConnections = connectionsByOrder.get(orderId);
        if (orderConnections != null && orderConnections.remove(connection)) {
            activeConnections.decrementAndGet();
            if (orderConnections.isEmpty()) {
                connectionsByOrder.remove(orderId, orderConnections);
            }
        }
    }

    private boolean isTerminal(OrderStatus status) {
        return status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED;
    }

    @Override
    public void destroy() {
        heartbeatExecutor.shutdownNow();
        dispatchExecutor.shutdownNow();
        connectionsByOrder.forEach((orderId, connections) -> {
            for (ClientConnection connection : connections) {
                try {
                    connection.emitter.complete();
                } catch (RuntimeException ignored) {
                    // Already closed
                }
            }
        });
        connectionsByOrder.clear();
        activeConnections.set(0);
    }

    private static final class ClientConnection {
        final SseEmitter emitter;
        final Deque<TrackingEvent> pendingEvents = new ArrayDeque<>();
        boolean snapshotSent;

        ClientConnection(SseEmitter emitter) {
            this.emitter = emitter;
        }
    }
}
