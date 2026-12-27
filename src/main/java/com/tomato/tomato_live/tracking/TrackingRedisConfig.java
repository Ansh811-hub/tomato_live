package com.tomato.tomato_live.tracking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class TrackingRedisConfig {

    private static final long RECOVERY_INTERVAL_MS = 5_000L;

    @Bean
    public RedisMessageListenerContainer trackingMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            TrackingStreamManager streamManager,
            TrackingProperties properties) {
        ResilientRedisMessageListenerContainer container =
                new ResilientRedisMessageListenerContainer(RECOVERY_INTERVAL_MS);
        container.setConnectionFactory(connectionFactory);
        container.setRecoveryInterval(RECOVERY_INTERVAL_MS);
        container.addMessageListener(streamManager, new PatternTopic(properties.getChannelPrefix() + "*"));
        return container;
    }

    /**
     * Prevents transient cloud TLS/network latency during initial Redis Pub/Sub subscription
     * from crashing application startup, while continuously retrying until subscribed.
     * Does NOT alter /actuator/health/readiness, which continues reporting real Redis status.
     */
    static class ResilientRedisMessageListenerContainer extends RedisMessageListenerContainer {

        private static final Logger log = LoggerFactory.getLogger(ResilientRedisMessageListenerContainer.class);

        private final long retryDelayMs;
        private final AtomicBoolean stopped = new AtomicBoolean(false);
        private final AtomicBoolean startScheduled = new AtomicBoolean(false);
        private volatile ScheduledExecutorService retryExecutor;
        private volatile ScheduledFuture<?> retryFuture;

        ResilientRedisMessageListenerContainer(long retryDelayMs) {
            this.retryDelayMs = retryDelayMs;
        }

        @Override
        public void start() {
            stopped.set(false);
            try {
                super.start();
                if (!isListening()) {
                    safeSuperStop();
                    scheduleRetry();
                }
            } catch (DataAccessException ex) {
                log.warn("Initial Redis Pub/Sub listener startup failed ({}); retrying every {} ms",
                        ex.getClass().getSimpleName(), retryDelayMs);
                safeSuperStop();
                scheduleRetry();
            }
        }

        private void safeSuperStop() {
            try {
                super.stop();
            } catch (RuntimeException ignored) {
                // Ignore cleanup errors while preparing to retry a failed start.
            }
        }

        private void scheduleRetry() {
            if (stopped.get() || !startScheduled.compareAndSet(false, true)) {
                return;
            }
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "redis-tracking-retry");
                t.setDaemon(true);
                return t;
            });
            this.retryExecutor = executor;
            this.retryFuture = executor.scheduleWithFixedDelay(() -> {
                if (stopped.get() || (isRunning() && isListening())) {
                    cancelRetry();
                    return;
                }
                try {
                    super.start();
                    if (isRunning() && isListening()) {
                        log.info("Redis Pub/Sub tracking listener connected after retry");
                        cancelRetry();
                    } else {
                        safeSuperStop();
                    }
                } catch (DataAccessException ex) {
                    log.warn("Redis Pub/Sub listener retry failed ({}); will retry in {} ms",
                            ex.getClass().getSimpleName(), retryDelayMs);
                    safeSuperStop();
                }
            }, retryDelayMs, retryDelayMs, TimeUnit.MILLISECONDS);
        }

        private void cancelRetry() {
            ScheduledFuture<?> future = this.retryFuture;
            if (future != null) {
                future.cancel(false);
            }
            ScheduledExecutorService executor = this.retryExecutor;
            if (executor != null) {
                executor.shutdownNow();
                this.retryExecutor = null;
            }
            startScheduled.set(false);
        }

        @Override
        public void stop() {
            stopped.set(true);
            cancelRetry();
            super.stop();
        }

        @Override
        public void destroy() throws Exception {
            stopped.set(true);
            cancelRetry();
            super.destroy();
        }
    }
}
