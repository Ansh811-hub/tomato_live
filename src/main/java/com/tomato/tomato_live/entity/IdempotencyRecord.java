
package com.tomato.tomato_live.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

// - idempotencyKey: identifies a particular client request.
//- orderId: connects that request to the order it created.
//- createdAt: records when the request was first processed.


@Entity
@Table(
        name = "idempotency_records",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = "idempotency_key")
        }
)
public class IdempotencyRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(nullable = false)
    private UUID orderId;

    @Column(name = "request_hash", length = 64)
    private String requestHash;

    @Column(nullable = false)
    private Instant createdAt;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(
            String idempotencyKey,
            UUID orderId,
            String requestHash) {

        this.idempotencyKey = idempotencyKey;
        this.orderId = orderId;
        this.requestHash = requestHash;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public UUID getOrderId() {
        return orderId;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
