package com.tomato.tomato_live.dto;
import com.tomato.tomato_live.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

// - CreateOrderRequest → what the client sends.
//- OrderResponse → what the server returns.
//- Order → what the application stores in PostgreSQL.

public class OrderResponse {

    private UUID id;
    private UUID customerId;
    private UUID restaurantId;
    private UUID riderId;
    private BigDecimal total;
    private OrderStatus status;
    private String deliveryAddress;
    private Instant createdAt;
    private Instant updatedAt;

    // Constructor
    public OrderResponse(UUID id, UUID customerId, UUID restaurantId,
                         UUID riderId, BigDecimal total, OrderStatus status,
                         String deliveryAddress, Instant createdAt,
                         Instant updatedAt) {

        this.id = id;
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.riderId = riderId;
        this.total = total;
        this.status = status;
        this.deliveryAddress = deliveryAddress;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    // Getters
    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public UUID getRestaurantId() { return restaurantId; }
    public UUID getRiderId() { return riderId; }
    public BigDecimal getTotal() { return total; }
    public OrderStatus getStatus() { return status; }
    public String getDeliveryAddress() { return deliveryAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}