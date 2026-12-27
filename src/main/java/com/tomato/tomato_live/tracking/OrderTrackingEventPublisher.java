package com.tomato.tomato_live.tracking;

import com.tomato.tomato_live.dto.TrackingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Component
public class OrderTrackingEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(OrderTrackingEventPublisher.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final TrackingProperties properties;

    public OrderTrackingEventPublisher(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            TrackingProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * Publishes a tracking event only after the active PostgreSQL transaction commits.
     * If no transaction synchronization is active, publishes immediately (best-effort).
     */
    public void publishAfterCommit(UUID orderId, TrackingEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishNow(orderId, event);
                }
            });
        } else {
            publishNow(orderId, event);
        }
    }

    /**
     * Publishes a tracking event immediately (used for already-committed Redis location updates).
     * Never throws so tracking hiccups cannot break location ingestion or order writes.
     */
    public void publishNow(UUID orderId, TrackingEvent event) {
        try {
            String channel = channelFor(orderId);
            String payload = objectMapper.writeValueAsString(event);
            redisTemplate.convertAndSend(channel, payload);
        } catch (RuntimeException ex) {
            log.warn("Failed to publish tracking event type={} for orderId={}",
                    event.type(), orderId, ex);
        }
    }

    public String channelFor(UUID orderId) {
        return properties.getChannelPrefix() + orderId;
    }
}
