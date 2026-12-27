package com.tomato.tomato_live.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final JdbcTemplate jdbcTemplate;

    public AdminController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/metrics")
    @Transactional(readOnly = true)
    public Map<String, Object> getMetrics() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", Instant.now().toString());
        result.put("ordersByStatus", queryCounts("SELECT status, COUNT(*) FROM orders GROUP BY status"));
        result.put("ordersByPaymentStatus", queryCounts("SELECT payment_status, COUNT(*) FROM orders GROUP BY payment_status"));
        result.put("dispatchJobsByStatus", queryCounts("SELECT status, COUNT(*) FROM dispatch_jobs GROUP BY status"));
        result.put("offersByStatus", queryCounts("SELECT status, COUNT(*) FROM rider_offers GROUP BY status"));
        result.put("totalRiders", queryLong("SELECT COUNT(*) FROM rider_profiles"));
        result.put("activeAssignedRiders", queryLong("SELECT COUNT(*) FROM rider_profiles WHERE active_assignments > 0"));
        return result;
    }

    @GetMapping("/dispatch/jobs")
    @Transactional(readOnly = true)
    public List<DispatchJobSummary> getRecentDispatchJobs(
            @RequestParam(name = "limit", defaultValue = "30") int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return jdbcTemplate.query(
                """
                SELECT j.id, j.order_id, j.status, j.attempts, j.max_attempts,
                       j.current_radius_km, j.last_error, j.next_run_at, j.updated_at, o.rider_id
                FROM dispatch_jobs j
                LEFT JOIN orders o ON o.id = j.order_id
                ORDER BY j.updated_at DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new DispatchJobSummary(
                        rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("attempts"),
                        rs.getInt("max_attempts"),
                        rs.getDouble("current_radius_km"),
                        rs.getString("last_error"),
                        rs.getTimestamp("next_run_at").toInstant(),
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getObject("rider_id", UUID.class)
                ),
                clamped
        );
    }

    private Map<String, Long> queryCounts(String sql) {
        Map<String, Long> map = new LinkedHashMap<>();
        jdbcTemplate.query(sql, rs -> {
            map.put(rs.getString(1), rs.getLong(2));
        });
        return map;
    }

    private long queryLong(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0L : value;
    }

    @GetMapping("/riders")
    @Transactional(readOnly = true)
    public List<RiderSummary> getRiders(
            @RequestParam(name = "limit", defaultValue = "50") int limit) {
        int clamped = Math.max(1, Math.min(limit, 100));
        return jdbcTemplate.query(
                """
                SELECT rider_id, max_capacity, active_assignments, dispatch_enabled, manually_paused, updated_at
                FROM rider_profiles
                ORDER BY updated_at DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new RiderSummary(
                        rs.getObject("rider_id", UUID.class),
                        rs.getInt("max_capacity"),
                        rs.getInt("active_assignments"),
                        rs.getBoolean("dispatch_enabled"),
                        rs.getBoolean("manually_paused"),
                        rs.getTimestamp("updated_at").toInstant()
                ),
                clamped
        );
    }

    public record RiderSummary(
            UUID riderId,
            int maxCapacity,
            int activeAssignments,
            boolean dispatchEnabled,
            boolean manuallyPaused,
            Instant updatedAt
    ) {
    }

    public record DispatchJobSummary(
            UUID id,
            UUID orderId,
            String status,
            int attempts,
            int maxAttempts,
            double currentRadiusKm,
            String lastError,
            Instant nextRunAt,
            Instant updatedAt,
            UUID assignedRiderId
    ) {
    }
}
