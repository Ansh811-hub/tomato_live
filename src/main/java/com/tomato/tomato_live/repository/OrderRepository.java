
package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM Order o WHERE o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT o FROM Order o
            WHERE o.riderId = :riderId
              AND o.status NOT IN (
                  com.tomato.tomato_live.entity.OrderStatus.DELIVERED,
                  com.tomato.tomato_live.entity.OrderStatus.CANCELLED
              )
            """)
    List<Order> findActiveOrdersByRiderId(@Param("riderId") UUID riderId);

    List<Order> findByCustomerIdOrderByCreatedAtDesc(UUID customerId, Pageable pageable);

    List<Order> findByRestaurantIdOrderByCreatedAtDesc(UUID restaurantId, Pageable pageable);

    List<Order> findByRiderIdOrderByCreatedAtDesc(UUID riderId, Pageable pageable);

    List<Order> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
