-- V2: M2 optimistic locking & M4 dispatch outbox / rider profiles / offers (additive & idempotent)
ALTER TABLE orders ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS pickup_latitude double precision;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS pickup_longitude double precision;

CREATE INDEX IF NOT EXISTS idx_orders_rider_status ON orders (rider_id, status);

CREATE TABLE IF NOT EXISTS rider_profiles (
    rider_id uuid NOT NULL,
    max_capacity integer NOT NULL,
    active_assignments integer NOT NULL,
    dispatch_enabled boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT rider_profiles_pkey PRIMARY KEY (rider_id),
    CONSTRAINT chk_rider_profiles_capacity CHECK (
        max_capacity > 0 AND active_assignments >= 0 AND active_assignments <= max_capacity
    )
);

CREATE INDEX IF NOT EXISTS idx_rider_profiles_dispatch_enabled ON rider_profiles (dispatch_enabled);

CREATE TABLE IF NOT EXISTS dispatch_jobs (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    status varchar(30) NOT NULL CHECK (status IN ('PENDING', 'WAITING_OFFER', 'RETRY_WAIT', 'ASSIGNED', 'CANCELLED', 'FAILED')),
    pickup_latitude double precision NOT NULL,
    pickup_longitude double precision NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    max_attempts integer NOT NULL,
    current_radius_km double precision NOT NULL,
    next_run_at timestamptz NOT NULL,
    last_error varchar(500),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT dispatch_jobs_pkey PRIMARY KEY (id),
    CONSTRAINT uk_dispatch_jobs_order_id UNIQUE (order_id)
);

CREATE INDEX IF NOT EXISTS idx_dispatch_jobs_status_next_run ON dispatch_jobs (status, next_run_at);

CREATE TABLE IF NOT EXISTS rider_offers (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    rider_id uuid NOT NULL,
    status varchar(30) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'EXPIRED', 'REJECTED', 'CANCELLED')),
    distance_km double precision NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    responded_at timestamptz,
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT rider_offers_pkey PRIMARY KEY (id),
    CONSTRAINT uk_rider_offers_order_rider UNIQUE (order_id, rider_id)
);

CREATE INDEX IF NOT EXISTS idx_rider_offers_rider_pending ON rider_offers (rider_id, status, expires_at);
CREATE INDEX IF NOT EXISTS idx_rider_offers_expiry ON rider_offers (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_rider_offers_order_status ON rider_offers (order_id, status);

CREATE UNIQUE INDEX IF NOT EXISTS uk_rider_offers_one_pending_per_order
    ON rider_offers (order_id) WHERE status = 'PENDING';

CREATE UNIQUE INDEX IF NOT EXISTS uk_rider_offers_one_accepted_per_order
    ON rider_offers (order_id) WHERE status = 'ACCEPTED';
