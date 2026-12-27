package com.tomato.tomato_live.dto;
import com.tomato.tomato_live.entity.OrderStatus;
import jakarta.validation.constraints.NotNull;

//Why do we need this?


// incoming status update
//Previously, the API accepted a raw string:
//        "ACCEPTED"
//With this DTO, it will accept a structured JSON object:
//        {
//        "status": "ACCEPTED"
//        }
//This makes the API easier to extend and validate.


public class UpdateOrderStatusRequest {

    @NotNull(message = "Order status is required")
    private OrderStatus status;

    public OrderStatus getStatus() {
        return status;
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
    }
}