package com.tomato.tomato_live.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "payment_webhook_events",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_payment_webhook_events_event_id", columnNames = "event_id")
        },
        indexes = {
                @Index(name = "idx_payment_webhook_provider_ref", columnList = "provider_reference")
        }
)
public class PaymentWebhookEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "event_id", nullable = false, updatable = false, length = 120)
    private String eventId;

    @Column(name = "provider_reference", length = 120)
    private String providerReference;

    @Column(name = "event_type", nullable = false, length = 60)
    private String eventType;

    @Column(name = "payload_hash", nullable = false, length = 64)
    private String payloadHash;

    @Column(nullable = false, length = 40)
    private String outcome;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected PaymentWebhookEvent() {
    }

    public PaymentWebhookEvent(
            String eventId,
            String providerReference,
            String eventType,
            String payloadHash,
            String outcome,
            Instant receivedAt) {
        this.eventId = eventId;
        this.providerReference = providerReference;
        this.eventType = eventType;
        this.payloadHash = payloadHash;
        this.outcome = outcome;
        this.receivedAt = receivedAt;
    }

    public UUID getId() {
        return id;
    }

    public String getEventId() {
        return eventId;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getEventType() {
        return eventType;
    }

    public String getPayloadHash() {
        return payloadHash;
    }

    public String getOutcome() {
        return outcome;
    }

    public void setOutcome(String outcome) {
        this.outcome = outcome;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
