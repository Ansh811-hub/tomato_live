package com.tomato.tomato_live.repository;

import com.tomato.tomato_live.entity.Restaurant;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RestaurantRepository extends JpaRepository<Restaurant, UUID> {
    List<Restaurant> findByOpenTrueOrderByNameAsc();
}
