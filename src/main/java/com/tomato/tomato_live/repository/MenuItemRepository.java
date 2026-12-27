package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.MenuItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MenuItemRepository extends JpaRepository<MenuItem, UUID> {
    List<MenuItem> findByRestaurantIdAndAvailableTrueOrderByCategoryAscNameAsc(UUID restaurantId);
}
