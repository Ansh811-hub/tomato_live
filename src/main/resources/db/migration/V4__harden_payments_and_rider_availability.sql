-- V4: Final resource & failure-handling hardening (additive & idempotent)
-- Active/succeeded payment states are PENDING, SUCCEEDED, REFUND_PENDING.
-- Terminal states FAILED and REFUNDED allow a new payment intent while keeping history.
CREATE UNIQUE INDEX IF NOT EXISTS uk_payments_one_active_or_succeeded_per_order
    ON payments (order_id)
    WHERE status IN ('PENDING', 'SUCCEEDED', 'REFUND_PENDING');

-- Distinguish rider's manual pause/break preference from admin/system dispatch_enabled.
ALTER TABLE rider_profiles
    ADD COLUMN IF NOT EXISTS manually_paused boolean NOT NULL DEFAULT false;

-- Optimistic version on support_conversations to prevent concurrent history corruption.
ALTER TABLE support_conversations
    ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
