package com.tomato.tomato_live.entity;


// Why use an enum instead of String?
//
//A String can contain anything ("DONE", "COMPLETED", "xyz"). An enum restricts status values to the constants we define.
//We'll also enforce valid transitions, so an order cannot jump directly from PLACED to DELIVERED.

public enum OrderStatus {   // order lifecycle and transition rules

    PLACED,
    ACCEPTED,
    READY,
    PICKED_UP,
    DELIVERED,
    CANCELLED;

    public boolean canTransitionTo(OrderStatus next) {

        return switch (this) {
            case PLACED -> next == ACCEPTED || next == CANCELLED;
            case ACCEPTED -> next == READY || next == CANCELLED;
            case READY -> next == PICKED_UP;
            case PICKED_UP -> next == DELIVERED;
            case DELIVERED, CANCELLED -> false;
        };
    }

//    Understand the logic
//    Current status	Allowed next status

//    PLACED        	ACCEPTED, CANCELLED
//    ACCEPTED	        READY, CANCELLED
//    READY	            PICKED_UP
//    PICKED_UP	        DELIVERED
//    DELIVERED	        None
//    CANCELLED	        None

//    Why does this matter?
//
//    Without transition validation, someone could change an order directly from PLACED to DELIVERED.
//    The state machine prevents invalid transitions.
}
