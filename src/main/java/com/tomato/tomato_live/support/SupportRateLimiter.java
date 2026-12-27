package com.tomato.tomato_live.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Shared Redis-backed fixed-window rate limiter per authenticated user.
 * Fails closed (HTTP 503) when LLM_ENABLED=true and Redis is unavailable so
 * rate limits cannot be silently bypassed during outages.
 */
@Component
public class SupportRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(SupportRateLimiter.class);

    private final StringRedisTemplate redisTemplate;
    private final SupportProperties properties;

    public SupportRateLimiter(StringRedisTemplate redisTemplate, SupportProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    public boolean allowRequest(UUID userId) {
        if (!properties.isEnabled()) {
            // Preserve disabled behavior when LLM_ENABLED=false.
            return true;
        }

        long minuteBucket = Instant.now().getEpochSecond() / 60;
        String key = "ratelimit:support:" + userId + ":" + minuteBucket;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count == null) {
                log.warn("Rate limiter returned null count for userId={}; failing closed", userId);
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "AI support service is temporarily unavailable"
                );
            }
            if (count == 1L) {
                redisTemplate.expire(key, Duration.ofSeconds(120));
            }
            return count <= properties.getRateLimitPerMinute();
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("Rate limiter unavailable for userId={}; failing closed", userId);
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI support service is temporarily unavailable"
            );
        }
    }
}
