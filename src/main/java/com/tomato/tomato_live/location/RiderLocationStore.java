package com.tomato.tomato_live.location;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Repository
public class RiderLocationStore {

    private static final String GEO_KEY_SUFFIX = "riders:geo";
    private static final String LAST_SEEN_KEY_SUFFIX = "riders:last_seen";
    private static final String AVAILABLE_KEY_SUFFIX = "riders:available";
    private static final String STATE_KEY_PREFIX_SUFFIX = "rider:state:";
    private static final String ACTIVE_ORDER_HINT_PREFIX_SUFFIX = "rider:active:";
    private static final Duration ACTIVE_ORDER_HINT_ACTIVE_TTL = Duration.ofSeconds(300);
    private static final Duration ACTIVE_ORDER_HINT_IDLE_TTL = Duration.ofSeconds(60);

    private static final DefaultRedisScript<List> UPDATE_LOCATION_SCRIPT = createUpdateLocationScript();
    private static final DefaultRedisScript<List> FILTER_ONLINE_AVAILABLE_SCRIPT = createFilterScript();
    private static final DefaultRedisScript<Long> EVICT_STALE_SCRIPT = createEvictStaleScript();
    private static final DefaultRedisScript<Long> SET_AVAILABILITY_SCRIPT = createSetAvailabilityScript();

    private final StringRedisTemplate redisTemplate;
    private final RiderLocationProperties properties;

    public RiderLocationStore(
            StringRedisTemplate redisTemplate,
            RiderLocationProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    /**
     * Atomically updates the rider's location, authoritative Redis TIME timestamp,
     * metadata hash (with safety TTL), and availability set membership.
     */
    public RiderLocationResponse updateLocation(
            UUID riderId,
            double latitude,
            double longitude,
            Boolean available) {

        String riderIdStr = riderId.toString();
        String availableArg = available == null ? "" : Boolean.toString(available);

        List<String> keys = List.of(
                geoKey(),
                lastSeenKey(),
                availableKey(),
                stateKey(riderId)
        );

        @SuppressWarnings("unchecked")
        List<Object> result = redisTemplate.execute(
                UPDATE_LOCATION_SCRIPT,
                keys,
                riderIdStr,
                Double.toString(longitude),
                Double.toString(latitude),
                availableArg,
                Long.toString(properties.getStateTtlSeconds())
        );

        if (result == null || result.size() < 4) {
            throw new IllegalStateException("Unexpected Redis response while updating rider location");
        }

        long updatedAtMs = Long.parseLong(result.get(0).toString());
        double storedLat = Double.parseDouble(result.get(1).toString());
        double storedLng = Double.parseDouble(result.get(2).toString());
        boolean storedAvailable = Boolean.parseBoolean(result.get(3).toString());

        return new RiderLocationResponse(
                riderId,
                storedLat,
                storedLng,
                storedAvailable,
                true,
                Instant.ofEpochMilli(updatedAtMs)
        );
    }

    /**
     * Returns the latest stored rider state, evaluating online status against referenceTime.
     */
    public Optional<RiderLocationResponse> findLatestLocation(UUID riderId, Instant referenceTime) {
        Map<Object, Object> entries = redisTemplate.opsForHash().entries(stateKey(riderId));
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }

        Object latVal = entries.get("lat");
        Object lngVal = entries.get("lng");
        Object availVal = entries.get("available");
        Object updatedAtVal = entries.get("updatedAt");
        if (latVal == null || lngVal == null || availVal == null || updatedAtVal == null) {
            return Optional.empty();
        }

        double lat = Double.parseDouble(latVal.toString());
        double lng = Double.parseDouble(lngVal.toString());
        boolean available = Boolean.parseBoolean(availVal.toString());
        long updatedAtMs = Long.parseLong(updatedAtVal.toString());
        long offlineThresholdMs = properties.getOfflineThresholdSeconds() * 1000L;
        boolean online = (referenceTime.toEpochMilli() - updatedAtMs) <= offlineThresholdMs;

        return Optional.of(new RiderLocationResponse(
                riderId,
                lat,
                lng,
                available,
                online,
                Instant.ofEpochMilli(updatedAtMs)
        ));
    }

    /**
     * Finds nearby riders within radiusKm sorted ascending by distance.
     * Independently excludes offline (> offlineThresholdSeconds) and unavailable riders
     * without relying on scheduled cleanup.
     *
     * <p>M4 note (dense-area candidate cap): because {@code riders:geo} holds all recently
     * pinged riders (available, unavailable, and uncleaned stale), GEOSEARCH is intentionally
     * capped at {@code maxSearchCandidates}. If the closest {@code maxSearchCandidates} riders
     * in a dense zone are all busy or stale, this query may return fewer results than
     * {@code limit} (or empty). M4 dispatch can widen the radius if needed, or introduce a
     * dedicated available-only GEO index only if load testing shows starvation.
     */
    public List<NearbyRider> findNearbyAvailableRiders(
            double latitude,
            double longitude,
            double radiusKm,
            int limit,
            Instant referenceTime) {

        if (limit <= 0
                || !Double.isFinite(radiusKm) || radiusKm <= 0
                || !Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0
                || !Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0) {
            return List.of();
        }

        int fetchLimit = Math.min(Math.max(limit * 5, 50), properties.getMaxSearchCandidates());

        RedisGeoCommands.GeoSearchCommandArgs args = RedisGeoCommands.GeoSearchCommandArgs
                .newGeoSearchArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(fetchLimit);

        GeoResults<RedisGeoCommands.GeoLocation<String>> geoResults = redisTemplate.opsForGeo().search(
                geoKey(),
                GeoReference.fromCoordinate(longitude, latitude),
                new Distance(radiusKm, Metrics.KILOMETERS),
                args
        );

        if (geoResults == null || geoResults.getContent().isEmpty()) {
            return List.of();
        }

        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> candidates = geoResults.getContent();
        long cutoffMs = referenceTime.toEpochMilli() - (properties.getOfflineThresholdSeconds() * 1000L);

        Object[] scriptArgs = new Object[candidates.size() + 1];
        scriptArgs[0] = Long.toString(cutoffMs);
        for (int i = 0; i < candidates.size(); i++) {
            scriptArgs[i + 1] = candidates.get(i).getContent().getName();
        }

        @SuppressWarnings("unchecked")
        List<Object> lastSeenResults = redisTemplate.execute(
                FILTER_ONLINE_AVAILABLE_SCRIPT,
                List.of(lastSeenKey(), availableKey()),
                scriptArgs
        );

        if (lastSeenResults == null || lastSeenResults.size() != candidates.size()) {
            return List.of();
        }

        List<NearbyRider> nearby = new ArrayList<>();
        for (int i = 0; i < candidates.size() && nearby.size() < limit; i++) {
            Object lastSeenObj = lastSeenResults.get(i);
            String lastSeenStr = lastSeenObj == null ? "" : lastSeenObj.toString();
            if (lastSeenStr.isEmpty()) {
                continue;
            }

            GeoResult<RedisGeoCommands.GeoLocation<String>> geoResult = candidates.get(i);
            if (geoResult == null || geoResult.getContent() == null) {
                continue;
            }
            RedisGeoCommands.GeoLocation<String> location = geoResult.getContent();
            Point point = location.getPoint();
            Distance distance = geoResult.getDistance();
            if (point == null || distance == null) {
                continue;
            }

            nearby.add(new NearbyRider(
                    UUID.fromString(location.getName()),
                    point.getY(),
                    point.getX(),
                    distance.getValue(),
                    Instant.ofEpochMilli(Long.parseLong(lastSeenStr))
            ));
        }

        return nearby;
    }

    /**
     * Atomically removes riders whose last-seen score is strictly older than
     * (referenceTime - offlineThresholdSeconds), re-checking each score inside Lua
     * so concurrent updates cannot be evicted.
     */
    public long evictStaleRiders(Instant referenceTime) {
        long cutoffMs = referenceTime.toEpochMilli() - (properties.getOfflineThresholdSeconds() * 1000L);

        Long removed = redisTemplate.execute(
                EVICT_STALE_SCRIPT,
                List.of(geoKey(), lastSeenKey(), availableKey()),
                Long.toString(cutoffMs),
                Integer.toString(properties.getCleanupBatchSize())
        );

        return removed == null ? 0L : removed;
    }

    /**
     * Updates a rider's availability flag without altering stored coordinates or updatedAt.
     * Used after PostgreSQL assignment/release commits for best-effort Redis synchronization.
     */
    public boolean updateAvailabilityIfPresent(UUID riderId, boolean available) {
        Long updated = redisTemplate.execute(
                SET_AVAILABILITY_SCRIPT,
                List.of(availableKey(), stateKey(riderId)),
                riderId.toString(),
                Boolean.toString(available)
        );
        return updated != null && updated == 1L;
    }

    /**
     * Reads authoritative current time from Redis so timestamp comparisons use
     * the same clock source as the Lua update script.
     */
    public Instant currentRedisTime() {
        Long epochMs = redisTemplate.execute(
                (RedisCallback<Long>) connection -> connection.serverCommands().time(TimeUnit.MILLISECONDS)
        );
        if (epochMs == null) {
            throw new IllegalStateException("Unable to read current time from Redis");
        }
        return Instant.ofEpochMilli(epochMs);
    }

    public String geoKey() {
        return properties.getKeyPrefix() + GEO_KEY_SUFFIX;
    }

    public String lastSeenKey() {
        return properties.getKeyPrefix() + LAST_SEEN_KEY_SUFFIX;
    }

    public String availableKey() {
        return properties.getKeyPrefix() + AVAILABLE_KEY_SUFFIX;
    }

    public String stateKey(UUID riderId) {
        return properties.getKeyPrefix() + STATE_KEY_PREFIX_SUFFIX + riderId;
    }

    public String activeOrderHintKey(UUID riderId) {
        return properties.getKeyPrefix() + ACTIVE_ORDER_HINT_PREFIX_SUFFIX + riderId;
    }

    /**
     * Reads the non-authoritative Redis hint indicating whether a rider currently has active orders.
     * Returns Optional.empty() on cache miss so callers fall back to PostgreSQL.
     */
    public Optional<Boolean> getActiveOrderHint(UUID riderId) {
        String key = activeOrderHintKey(riderId);
        String value = redisTemplate.opsForValue().get(key);
        if ("1".equals(value)) {
            return Optional.of(true);
        }
        if ("0".equals(value)) {
            return Optional.of(false);
        }
        if (value != null) {
            // Self-heal invalid/corrupt hint values so subsequent SET NX can store a valid hint.
            redisTemplate.delete(key);
        }
        return Optional.empty();
    }

    public void setActiveOrderHint(UUID riderId, boolean hasActiveOrders) {
        if (hasActiveOrders) {
            redisTemplate.opsForValue().set(
                    activeOrderHintKey(riderId),
                    "1",
                    ACTIVE_ORDER_HINT_ACTIVE_TTL
            );
        } else {
            // SET NX prevents a stale idle PostgreSQL read from clobbering a concurrent assignment's "1" hint.
            // Bounded 60s TTL guarantees self-healing even if an afterCommit update was dropped during a Redis outage.
            redisTemplate.opsForValue().setIfAbsent(
                    activeOrderHintKey(riderId),
                    "0",
                    ACTIVE_ORDER_HINT_IDLE_TTL
            );
        }
    }

    public void invalidateActiveOrderHint(UUID riderId) {
        redisTemplate.delete(activeOrderHintKey(riderId));
    }

    private static DefaultRedisScript<List> createUpdateLocationScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setResultType(List.class);
        script.setScriptText("""
                local geoKey = KEYS[1]
                local lastSeenKey = KEYS[2]
                local availableKey = KEYS[3]
                local stateKey = KEYS[4]

                local riderId = ARGV[1]
                local lng = ARGV[2]
                local lat = ARGV[3]
                local availableArg = ARGV[4]
                local stateTtlSeconds = tonumber(ARGV[5])

                local t = redis.call('TIME')
                local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

                local prevUpdatedAt = redis.call('HGET', stateKey, 'updatedAt')
                if prevUpdatedAt then
                    local prevMs = tonumber(prevUpdatedAt)
                    if prevMs and nowMs < prevMs then
                        local prevLat = redis.call('HGET', stateKey, 'lat') or lat
                        local prevLng = redis.call('HGET', stateKey, 'lng') or lng
                        local prevAvailable = redis.call('HGET', stateKey, 'available') or 'true'
                        return { tostring(prevMs), prevLat, prevLng, prevAvailable }
                    end
                end

                local available
                if availableArg == 'true' or availableArg == 'false' then
                    available = availableArg
                else
                    local prevAvailable = redis.call('HGET', stateKey, 'available')
                    if prevAvailable == 'true' or prevAvailable == 'false' then
                        available = prevAvailable
                    else
                        available = 'true'
                    end
                end

                redis.call('GEOADD', geoKey, lng, lat, riderId)
                redis.call('ZADD', lastSeenKey, nowMs, riderId)
                redis.call('HSET', stateKey, 'lat', lat, 'lng', lng, 'available', available, 'updatedAt', tostring(nowMs))
                redis.call('EXPIRE', stateKey, stateTtlSeconds)

                if available == 'true' then
                    redis.call('SADD', availableKey, riderId)
                else
                    redis.call('SREM', availableKey, riderId)
                end

                return { tostring(nowMs), lat, lng, available }
                """);
        return script;
    }

    private static DefaultRedisScript<List> createFilterScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setResultType(List.class);
        script.setScriptText("""
                local lastSeenKey = KEYS[1]
                local availableKey = KEYS[2]
                local cutoffMs = tonumber(ARGV[1])

                local results = {}
                for i = 2, #ARGV do
                    local riderId = ARGV[i]
                    local score = redis.call('ZSCORE', lastSeenKey, riderId)
                    local isAvailable = redis.call('SISMEMBER', availableKey, riderId)
                    if score and tonumber(score) >= cutoffMs and isAvailable == 1 then
                        results[#results + 1] = tostring(score)
                    else
                        results[#results + 1] = ''
                    end
                end
                return results
                """);
        return script;
    }

    private static DefaultRedisScript<Long> createEvictStaleScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setResultType(Long.class);
        script.setScriptText("""
                local geoKey = KEYS[1]
                local lastSeenKey = KEYS[2]
                local availableKey = KEYS[3]
                local cutoffMs = tonumber(ARGV[1])
                local batchLimit = tonumber(ARGV[2])

                local expired = redis.call('ZRANGEBYSCORE', lastSeenKey, '-inf', '(' .. tostring(cutoffMs), 'LIMIT', 0, batchLimit)
                local removed = 0
                for _, riderId in ipairs(expired) do
                    local score = redis.call('ZSCORE', lastSeenKey, riderId)
                    if score and tonumber(score) < cutoffMs then
                        redis.call('ZREM', geoKey, riderId)
                        redis.call('ZREM', lastSeenKey, riderId)
                        redis.call('SREM', availableKey, riderId)
                        removed = removed + 1
                    end
                end
                return removed
                """);
        return script;
    }

    private static DefaultRedisScript<Long> createSetAvailabilityScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setResultType(Long.class);
        script.setScriptText("""
                local availableKey = KEYS[1]
                local stateKey = KEYS[2]
                local riderId = ARGV[1]
                local available = ARGV[2]

                if redis.call('EXISTS', stateKey) == 0 then
                    if available == 'false' then
                        redis.call('SREM', availableKey, riderId)
                    end
                    return 0
                end

                redis.call('HSET', stateKey, 'available', available)
                if available == 'true' then
                    redis.call('SADD', availableKey, riderId)
                else
                    redis.call('SREM', availableKey, riderId)
                end
                return 1
                """);
        return script;
    }
}
