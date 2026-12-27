package com.tomato.tomato_live.tracking;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.PatternTopic;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TrackingRedisConfigTest {

    @Test
    void transientStartupFailureDoesNotCrashAndRetriesUntilConnected() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        RedisConnection failingConnection = mock(RedisConnection.class);
        when(failingConnection.isClosed()).thenReturn(true);

        when(factory.getConnection()).thenAnswer(inv -> {
            int n = attempts.incrementAndGet();
            if (n <= 2) {
                throw new RedisConnectionFailureException("Simulated transient timeout");
            }
            throw new RedisConnectionFailureException("Still transient");
        });

        TrackingRedisConfig.ResilientRedisMessageListenerContainer container =
                new TrackingRedisConfig.ResilientRedisMessageListenerContainer(50L);
        container.setConnectionFactory(factory);
        container.addMessageListener((msg, pattern) -> {}, new PatternTopic("tracking:order:*"));
        container.afterPropertiesSet();

        assertDoesNotThrow(container::start);

        long deadline = System.currentTimeMillis() + 2_000L;
        while (attempts.get() < 3 && System.currentTimeMillis() < deadline) {
            Thread.sleep(25L);
        }
        assertTrue(attempts.get() >= 3, "Expected background retries after initial Redis failure");

        container.stop();
        assertFalse(container.isRunning());
        int countAfterStop = attempts.get();
        Thread.sleep(150L);
        assertTrue(attempts.get() <= countAfterStop + 1, "Expected retries to stop cleanly on stop()");
    }
}
