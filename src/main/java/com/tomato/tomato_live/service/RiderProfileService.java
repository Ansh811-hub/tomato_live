package com.tomato.tomato_live.service;

import com.tomato.tomato_live.dispatch.DispatchProperties;
import com.tomato.tomato_live.entity.RiderProfile;
import com.tomato.tomato_live.repository.RiderProfileRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class RiderProfileService {

    private final RiderProfileRepository riderProfileRepository;
    private final DispatchProperties dispatchProperties;
    private final JdbcTemplate jdbcTemplate;

    public RiderProfileService(
            RiderProfileRepository riderProfileRepository,
            DispatchProperties dispatchProperties,
            JdbcTemplate jdbcTemplate) {
        this.riderProfileRepository = riderProfileRepository;
        this.dispatchProperties = dispatchProperties;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Atomically ensures a rider_profiles row exists (without failing on concurrent
     * first-time creation) and locks it FOR UPDATE inside the caller's transaction.
     */
    @Transactional
    public RiderProfile getOrCreateForUpdate(UUID riderId) {
        Instant now = Instant.now();
        jdbcTemplate.update("""
                INSERT INTO rider_profiles (rider_id, max_capacity, active_assignments, dispatch_enabled, manually_paused, updated_at, version)
                VALUES (?, ?, 0, true, false, ?, 0)
                ON CONFLICT (rider_id) DO NOTHING
                """,
                riderId,
                dispatchProperties.getDefaultRiderCapacity(),
                java.sql.Timestamp.from(now)
        );

        return riderProfileRepository.findByIdForUpdate(riderId)
                .orElseThrow(() -> new IllegalStateException("Failed to load rider profile for riderId: " + riderId));
    }

    /**
     * Persists an explicit rider manual pause/resume choice in PostgreSQL and returns
     * whether the rider is effectively available (dispatchEnabled && !manuallyPaused && has capacity).
     */
    @Transactional
    public boolean updateManualPause(UUID riderId, boolean paused) {
        RiderProfile profile = getOrCreateForUpdate(riderId);
        profile.setManuallyPaused(paused);
        riderProfileRepository.saveAndFlush(profile);
        return profile.hasAvailableCapacity();
    }
}
