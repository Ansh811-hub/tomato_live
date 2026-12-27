package com.tomato.tomato_live.entity;

public enum PaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    REFUND_PENDING,
    REFUNDED;

    public boolean canTransitionTo(PaymentStatus next) {
        return switch (this) {
            case PENDING -> next == SUCCEEDED || next == FAILED;
            case FAILED -> next == PENDING;
            case SUCCEEDED -> next == REFUND_PENDING || next == REFUNDED;
            case REFUND_PENDING -> next == REFUNDED;
            case REFUNDED -> false;
        };
    }
}
