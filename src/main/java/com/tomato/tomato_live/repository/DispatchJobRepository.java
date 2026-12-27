package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.DispatchJob;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DispatchJobRepository extends JpaRepository<DispatchJob, UUID> {

    Optional<DispatchJob> findByOrderId(UUID orderId);

    boolean existsByOrderId(UUID orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM DispatchJob j WHERE j.id = :id")
    Optional<DispatchJob> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM DispatchJob j WHERE j.orderId = :orderId")
    Optional<DispatchJob> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    /**
     * Native PostgreSQL SKIP LOCKED batch claim query so multiple worker instances
     * never pick up the same pending/retryable dispatch job concurrently.
     */
    @Query(value = """
            SELECT id
            FROM dispatch_jobs
            WHERE status IN ('PENDING', 'RETRY_WAIT')
              AND next_run_at <= :now
            ORDER BY next_run_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> findClaimableJobIds(@Param("now") Instant now, @Param("batchSize") int batchSize);
}
