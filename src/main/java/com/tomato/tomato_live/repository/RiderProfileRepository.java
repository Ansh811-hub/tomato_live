package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.RiderProfile;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RiderProfileRepository extends JpaRepository<RiderProfile, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT rp FROM RiderProfile rp WHERE rp.riderId = :riderId")
    Optional<RiderProfile> findByIdForUpdate(@Param("riderId") UUID riderId);

    List<RiderProfile> findByRiderIdIn(Collection<UUID> riderIds);

    @Query("""
            SELECT rp.riderId FROM RiderProfile rp
            WHERE rp.dispatchEnabled = false
               OR rp.manuallyPaused = true
               OR rp.activeAssignments >= rp.maxCapacity
            ORDER BY rp.updatedAt DESC
            """)
    List<UUID> findUnavailableRiderIds(Pageable pageable);
}
