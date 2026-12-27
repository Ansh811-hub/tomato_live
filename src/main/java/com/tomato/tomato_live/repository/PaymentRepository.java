package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.Payment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    Optional<Payment> findByProviderReference(String providerReference);

    @Query("SELECT p.orderId FROM Payment p WHERE p.providerReference = :providerReference")
    Optional<UUID> findOrderIdByProviderReference(@Param("providerReference") String providerReference);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.providerReference = :providerReference")
    Optional<Payment> findByProviderReferenceForUpdate(@Param("providerReference") String providerReference);

    Optional<Payment> findFirstByOrderIdOrderByCreatedAtDesc(UUID orderId);

    @Query("""
            SELECT COUNT(p) > 0 FROM Payment p
            WHERE p.orderId = :orderId
              AND p.status IN (
                  com.tomato.tomato_live.entity.PaymentStatus.PENDING,
                  com.tomato.tomato_live.entity.PaymentStatus.SUCCEEDED,
                  com.tomato.tomato_live.entity.PaymentStatus.REFUND_PENDING
              )
            """)
    boolean existsActiveOrSucceededByOrderId(@Param("orderId") UUID orderId);
}
