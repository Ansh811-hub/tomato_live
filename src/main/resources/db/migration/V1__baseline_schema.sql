-- V1: Baseline schema (idempotent for existing databases and fresh databases)
CREATE TABLE IF NOT EXISTS users (
    id uuid NOT NULL,
    email varchar(255) NOT NULL,
    password_hash varchar(100) NOT NULL,
    full_name varchar(120) NOT NULL,
    role varchar(30) NOT NULL CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN')),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT users_pkey PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
);

CREATE TABLE IF NOT EXISTS orders (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    restaurant_id uuid NOT NULL,
    rider_id uuid,
    total numeric(12, 2) NOT NULL,
    status varchar(30) NOT NULL,
    delivery_address varchar(500) NOT NULL,
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT orders_pkey PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS idempotency_records (
    id uuid NOT NULL,
    idempotency_key varchar(255) NOT NULL,
    order_id uuid NOT NULL,
    request_hash varchar(64),
    created_at timestamptz NOT NULL,
    CONSTRAINT idempotency_records_pkey PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_records_key UNIQUE (idempotency_key)
);
