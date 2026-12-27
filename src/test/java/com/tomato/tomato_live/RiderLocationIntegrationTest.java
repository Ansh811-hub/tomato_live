package com.tomato.tomato_live;

import com.tomato.tomato_live.dto.NearbyRider;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.dto.UpdateRiderLocationRequest;
import com.tomato.tomato_live.entity.Role;
import com.tomato.tomato_live.entity.User;
import com.tomato.tomato_live.exception.GlobalExceptionHandler;
import com.tomato.tomato_live.location.RiderLocationStore;
import com.tomato.tomato_live.location.RiderLocationUnavailableException;
import com.tomato.tomato_live.repository.OrderRepository;
import com.tomato.tomato_live.security.AuthenticatedUser;
import com.tomato.tomato_live.security.JwtService;
import com.tomato.tomato_live.service.RiderLocationService;
import com.tomato.tomato_live.service.RiderProfileService;
import com.tomato.tomato_live.tracking.EtaEstimator;
import com.tomato.tomato_live.tracking.OrderTrackingEventPublisher;
import io.lettuce.core.RedisCommandTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "rider.location.key-prefix=test:m3step2:")
class RiderLocationIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private RiderLocationService riderLocationService;

    @Autowired
    private RiderLocationStore riderLocationStore;

    @Autowired
    private StringRedisTemplate redisTemplate;

    private final List<UUID> createdRiderIds = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void cleanUpOnlyCreatedTestEntries() {
        for (UUID riderId : createdRiderIds) {
            String member = riderId.toString();
            redisTemplate.opsForZSet().remove(riderLocationStore.geoKey(), member);
            redisTemplate.opsForZSet().remove(riderLocationStore.lastSeenKey(), member);
            redisTemplate.opsForSet().remove(riderLocationStore.availableKey(), member);
            redisTemplate.delete(riderLocationStore.stateKey(riderId));
        }
        createdRiderIds.clear();
    }

    @Test
    void riderShouldUpdateOwnLocationSuccessfully() throws Exception {
        UUID riderId = trackRider();
        String token = tokenFor(riderId, Role.RIDER);

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "latitude", 28.6279,
                                "longitude", 77.3649
                        ))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.riderId").value(riderId.toString()))
                .andExpect(jsonPath("$.latitude").value(28.6279))
                .andExpect(jsonPath("$.longitude").value(77.3649))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.online").value(true))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty());

        Optional<RiderLocationResponse> stored = riderLocationService.getLatestLocation(riderId);
        assertTrue(stored.isPresent());
        assertTrue(stored.get().isAvailable());
        assertTrue(stored.get().isOnline());
    }

    @Test
    void missingAndInvalidJwtShouldReturn401Json() throws Exception {
        UUID riderId = UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("latitude", 28.6279, "longitude", 77.3649));

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer("invalid.jwt.value"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "RESTAURANT", "ADMIN"})
    void nonRiderRolesShouldReturn403Json(Role role) throws Exception {
        UUID userId = UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("latitude", 28.6279, "longitude", 77.3649));

        mockMvc.perform(post("/api/riders/{id}/location", userId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(userId, role)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"));
    }

    @Test
    void riderUpdatingAnotherRidersLocationShouldReturn403Json() throws Exception {
        UUID authenticatedRider = UUID.randomUUID();
        UUID otherRider = trackRider();
        String body = objectMapper.writeValueAsString(Map.of("latitude", 28.6279, "longitude", 77.3649));

        mockMvc.perform(post("/api/riders/{id}/location", otherRider)
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(authenticatedRider, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"));

        assertTrue(riderLocationService.getLatestLocation(otherRider).isEmpty());
    }

    @Test
    void invalidUuidPathVariableShouldReturn400Json() throws Exception {
        UUID riderId = UUID.randomUUID();
        String body = objectMapper.writeValueAsString(Map.of("latitude", 28.6279, "longitude", 77.3649));

        mockMvc.perform(post("/api/riders/{id}/location", "not-a-uuid")
                        .header(HttpHeaders.AUTHORIZATION, bearer(tokenFor(riderId, Role.RIDER)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Invalid value for parameter: id"));
    }

    @Test
    void invalidCoordinatesAndMalformedJsonShouldReturn400Json() throws Exception {
        UUID riderId = trackRider();
        String token = tokenFor(riderId, Role.RIDER);

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "latitude", 95.0,
                                "longitude", -190.0
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.messages.latitude").exists())
                .andExpect(jsonPath("$.messages.longitude").exists());

        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.messages.latitude").exists())
                .andExpect(jsonPath("$.messages.longitude").exists());

        MvcResult malformed = mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andReturn();

        assertFalse(malformed.getResponse().getContentAsString().contains("jackson"));
    }

    @Test
    void availabilityShouldBePreservedAcrossApiCallsWhenOmitted() throws Exception {
        UUID riderId = trackRider();
        String token = tokenFor(riderId, Role.RIDER);

        // First call omits available -> defaults to true
        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(locationJson(28.6279, 77.3649, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true));

        // Explicit false -> unavailable but still online
        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(locationJson(28.6285, 77.3655, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.online").value(true));

        // Omitted again -> preserves false
        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(locationJson(28.6290, 77.3660, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.online").value(true));

        // Explicit true -> available again
        mockMvc.perform(post("/api/riders/{id}/location", riderId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(locationJson(28.6295, 77.3665, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.online").value(true));
    }

    @Test
    void redisConnectionAndTimeoutFailuresShouldMapTo503SafeJson() {
        RiderLocationStore failingStore = mock(RiderLocationStore.class);
        RiderLocationService service = new RiderLocationService(
                failingStore,
                mock(OrderRepository.class),
                mock(OrderTrackingEventPublisher.class),
                mock(EtaEstimator.class),
                mock(RiderProfileService.class)
        );
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        UUID riderId = UUID.randomUUID();
        AuthenticatedUser actor = new AuthenticatedUser(riderId, Role.RIDER);
        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest();
        req.setLatitude(28.6279);
        req.setLongitude(77.3649);

        for (RuntimeException redisFailure : List.of(
                new RedisConnectionFailureException("Connection refused: redis-prod.internal:6379"),
                new RedisCommandTimeoutException("Command timed out after 1000 ms"),
                new QueryTimeoutException("Redis command timed out")
        )) {
            doThrow(redisFailure)
                    .when(failingStore)
                    .updateLocation(any(), anyDouble(), anyDouble(), any());

            RiderLocationUnavailableException thrown = assertThrows(
                    RiderLocationUnavailableException.class,
                    () -> service.updateLocation(riderId, req, actor)
            );

            ResponseEntity<Map<String, Object>> response =
                    handler.handleRiderLocationUnavailableException(thrown);

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
            Map<String, Object> body = response.getBody();
            assertNotNull(body);
            assertNotNull(body.get("timestamp"));
            assertEquals(503, body.get("status"));
            assertEquals("Service Unavailable", body.get("error"));
            assertEquals("Location service is temporarily unavailable", body.get("message"));
            assertFalse(body.toString().contains("6379"));
            assertFalse(body.toString().contains("redis-prod"));
        }
    }

    @Test
    void nearbySearchAndLatestLocationShouldEnforceOfflineThresholdIndependentlyOfCleanup() {
        UUID onlineAvailable = trackRider();
        UUID onlineUnavailable = trackRider();
        UUID staleRider = trackRider();

        double originLat = 28.6279;
        double originLng = 77.3649;

        riderLocationService.updateLocation(onlineAvailable, locationReq(28.6285, 77.3655, true), riderActor(onlineAvailable));
        riderLocationService.updateLocation(onlineUnavailable, locationReq(28.6281, 77.3651, false), riderActor(onlineUnavailable));
        riderLocationService.updateLocation(staleRider, locationReq(28.6282, 77.3652, true), riderActor(staleRider));

        Instant now = riderLocationStore.currentRedisTime();
        long staleMs = now.toEpochMilli() - 65_000L; // >60s offline, but <120s Hash TTL
        redisTemplate.opsForZSet().add(riderLocationStore.lastSeenKey(), staleRider.toString(), staleMs);
        redisTemplate.opsForHash().put(riderLocationStore.stateKey(staleRider), "updatedAt", Long.toString(staleMs));

        // Nearby search excludes stale and unavailable riders even without calling cleanup.
        List<NearbyRider> nearby = riderLocationService.findNearbyAvailableRiders(originLat, originLng, 5.0, 10, now);
        assertEquals(1, nearby.size());
        assertEquals(onlineAvailable, nearby.get(0).riderId());

        // Latest-location read must NOT report stale rider as online just because Hash TTL (120s) has not expired.
        Optional<RiderLocationResponse> staleState = riderLocationService.getLatestLocation(staleRider, now);
        assertTrue(staleState.isPresent());
        assertFalse(staleState.get().isOnline());
    }

    @Test
    void explicitCleanupShouldRemoveStaleRidersWithoutAffectingRecentRiders() {
        UUID recentRider = trackRider();
        UUID staleRider = trackRider();

        riderLocationService.updateLocation(recentRider, locationReq(28.6279, 77.3649, true), riderActor(recentRider));
        riderLocationService.updateLocation(staleRider, locationReq(28.6280, 77.3650, true), riderActor(staleRider));

        Instant now = riderLocationStore.currentRedisTime();
        long staleMs = now.toEpochMilli() - 61_000L;
        redisTemplate.opsForZSet().add(riderLocationStore.lastSeenKey(), staleRider.toString(), staleMs);

        long removed = riderLocationService.evictStaleRiders(now);
        assertTrue(removed >= 1L);

        assertNotNull(redisTemplate.opsForZSet().score(riderLocationStore.lastSeenKey(), recentRider.toString()));
        assertTrue(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(riderLocationStore.availableKey(), recentRider.toString())));

        assertNull(redisTemplate.opsForZSet().score(riderLocationStore.lastSeenKey(), staleRider.toString()));
        assertFalse(Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(riderLocationStore.availableKey(), staleRider.toString())));
        assertNull(redisTemplate.opsForGeo().position(riderLocationStore.geoKey(), staleRider.toString()).get(0));
    }

    private UpdateRiderLocationRequest locationReq(double lat, double lng, Boolean available) {
        UpdateRiderLocationRequest req = new UpdateRiderLocationRequest();
        req.setLatitude(lat);
        req.setLongitude(lng);
        req.setAvailable(available);
        return req;
    }

    private String locationJson(double lat, double lng, Boolean available) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("latitude", lat);
        body.put("longitude", lng);
        if (available != null) {
            body.put("available", available);
        }
        return objectMapper.writeValueAsString(body);
    }

    private AuthenticatedUser riderActor(UUID riderId) {
        return new AuthenticatedUser(riderId, Role.RIDER);
    }

    private UUID trackRider() {
        UUID id = UUID.randomUUID();
        createdRiderIds.add(id);
        return id;
    }

    private String tokenFor(UUID userId, Role role) {
        User user = new User("rloc-" + userId + "@tomato.local", "$2a$10$placeholderhash", "Test User", role);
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
