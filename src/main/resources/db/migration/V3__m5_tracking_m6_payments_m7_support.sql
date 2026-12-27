-- V3: M5 tracking destination coordinates, M6 payments & webhooks, M7 AI support history (additive & idempotent)
ALTER TABLE orders ADD COLUMN IF NOT EXISTS delivery_latitude double precision;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS delivery_longitude double precision;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS payment_status varchar(30) NOT NULL DEFAULT 'UNPAID';

CREATE TABLE IF NOT EXISTS payments (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    idempotency_key varchar(255) NOT NULL,
    provider_reference varchar(120) NOT NULL,
    provider varchar(40) NOT NULL,
    amount numeric(12, 2) NOT NULL,
    currency varchar(3) NOT NULL,
    status varchar(30) NOT NULL CHECK (status IN ('PENDING', 'SUCCEEDED', 'FAILED', 'REFUND_PENDING', 'REFUNDED')),
    failure_reason varchar(500),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT payments_pkey PRIMARY KEY (id),
    CONSTRAINT uk_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uk_payments_provider_reference UNIQUE (provider_reference)
);

CREATE INDEX IF NOT EXISTS idx_payments_order_id ON payments (order_id);
CREATE INDEX IF NOT EXISTS idx_payments_customer_id ON payments (customer_id);

CREATE TABLE IF NOT EXISTS payment_webhook_events (
    id uuid NOT NULL,
    event_id varchar(120) NOT NULL,
    provider_reference varchar(120),
    event_type varchar(60) NOT NULL,
    payload_hash varchar(64) NOT NULL,
    outcome varchar(40) NOT NULL,
    received_at timestamptz NOT NULL,
    CONSTRAINT payment_webhook_events_pkey PRIMARY KEY (id),
    CONSTRAINT uk_payment_webhook_events_event_id UNIQUE (event_id)
);

CREATE INDEX IF NOT EXISTS idx_payment_webhook_provider_ref ON payment_webhook_events (provider_reference);

CREATE TABLE IF NOT EXISTS support_conversations (
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT support_conversations_pkey PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_support_conversations_user ON support_conversations (user_id, updated_at);

CREATE TABLE IF NOT EXISTS support_messages (
    id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    role varchar(20) NOT NULL,
    content varchar(2000) NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT support_messages_pkey PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_support_messages_conv_created ON support_messages (conversation_id, created_at);
