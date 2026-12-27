package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.OfferStatus;
import com.tomato.tomato_live.entity.RiderOffer;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface RiderOfferRepository extends JpaRepository<RiderOffer, UUID> {

    @Query("SELECT o.orderId FROM RiderOffer o WHERE o.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM RiderOffer o WHERE o.id = :id")
    Optional<RiderOffer> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT o FROM RiderOffer o
            WHERE o.riderId = :riderId
              AND o.status = com.tomato.tomato_live.entity.OfferStatus.PENDING
              AND o.expiresAt > :now
            ORDER BY o.createdAt ASC
            """)
    List<RiderOffer> findActivePendingOffersForRider(
            @Param("riderId") UUID riderId,
            @Param("now") Instant now
    );

    @Query("SELECT o.riderId FROM RiderOffer o WHERE o.orderId = :orderId")
    Set<UUID> findOfferedRiderIdsByOrderId(@Param("orderId") UUID orderId);

    List<RiderOffer> findByOrderIdAndStatus(UUID orderId, OfferStatus status);

    @Query(value = """
            SELECT id
            FROM rider_offers
            WHERE status = 'PENDING'
              AND expires_at <= :now
            ORDER BY expires_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<UUID> findExpiredPendingOfferIds(@Param("now") Instant now, @Param("batchSize") int batchSize);
}
