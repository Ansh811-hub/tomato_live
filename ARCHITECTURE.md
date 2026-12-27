# Tomato Live — Architecture

## 1. System Diagram

```mermaid
flowchart LR
    subgraph Client["Frontend (React 19 + Vite + TS)"]
        UI["Customer / Restaurant / Rider / Admin SPA"]
    end

    subgraph Render["Backend Container (Spring Boot 4.2.1 / Java 21)"]
        API["HTTP API + SSE Streaming\n(JWT Resource Server, RBAC)"]
        WRK["DispatchWorkerRunner\n(Outbox Poller, Offer Expiry,\nAvailability Reconciliation)"]
        PUB["TrackingRedisConfig\n(Resilient Pub/Sub Listener)"]
    end

    subgraph Data["Managed Cloud Data Layer"]
        PG[("PostgreSQL 18 (Neon)\nAuthoritative State + Outbox")]
        RD[("Redis 8 (Upstash TLS)\nGEO, Lua, TTL, Pub/Sub")]
    end

    LLM["External OpenAI-Compatible LLM\n(Optional, LLM_ENABLED=false default)"]

    UI -- "HTTPS REST + Bearer JWT" --> API
    UI -- "GET /api/orders/{id}/track\n(fetch + ReadableStream SSE)" --> API
    API -- "JPA + Advisory/Row Locks" --> PG
    API -- "GEO / Lua / Rate Limit / Publish" --> RD
    API -- "Outside DB Tx" --> LLM
    WRK -- "FOR UPDATE SKIP LOCKED" --> PG
    WRK -- "GEOSEARCH / Stale Eviction" --> RD
    RD -- "Pub/Sub Events" --> PUB
    PUB --> API
```

**Deployment topologies:**
- **Production / Scaled:** Separate `Dockerfile` targets — `runtime` (HTTP API, `DISPATCH_WORKER_ENABLED=false`) and `worker` (`DispatchWorkerApplication`, `WebApplicationType.NONE`).
- **Render Free Tier (512 MB RAM):** Single `runtime` container with `SPRING_PROFILES_ACTIVE=prod,render` (`DISPATCH_WORKER_ENABLED=true`, Hikari max pool `5`, Tomcat max threads `25`, JVM `-Xmx256m`).

---

## 2. Data Model (`V1`–`V5`)

Migrations live in `src/main/resources/db/migration/` as additive, idempotent SQL scripts (applied explicitly via `psql`; Flyway is not used).

| Table | Purpose | Key Constraints / Indexes |
|---|---|---|
| `users` | Auth accounts (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) | `uk_users_email`, role `CHECK` |
| `restaurants` | Open restaurant listings with pickup lat/lng (`V5`) | `idx_restaurants_open` |
| `menu_items` | Menu catalog linked to restaurants (`V5`) | FK `restaurant_id`, `price > 0`, `idx_menu_items_restaurant` |
| `orders` | Order lifecycle, totals, coordinates, payment state | `@Version`, `idx_orders_rider_status` |
| `idempotency_records` | Order-creation replay protection | `uk_idempotency_records_key`, `request_hash` |
| `rider_profiles` | Capacity, `dispatch_enabled`, `manually_paused` | `@Version`, `0 <= active_assignments <= max_capacity` |
| `dispatch_jobs` | Transactional dispatch outbox | `uk_dispatch_jobs_order_id`, `idx_dispatch_jobs_status_next_run` |
| `rider_offers` | 30s time-bounded rider offers | `uk_rider_offers_order_rider`, partial unique `PENDING` and `ACCEPTED` per order |
| `payments` | Payment intents & history | `uk_payments_idempotency_key`, `uk_payments_provider_reference`, partial unique active/succeeded per order |
| `payment_webhook_events` | Webhook deduplication & audit | `uk_payment_webhook_events_event_id`, `payload_hash` |
| `support_conversations` | AI support conversation metadata | `@Version`, `idx_support_conversations_user` |
| `support_messages` | Bounded user/assistant message history | `idx_support_messages_conv_created` |

### Global Lock Ordering
Every mutating dispatch/order transaction acquires row locks in a fixed order to prevent deadlocks:
1. `orders`
2. `rider_profiles`
3. `rider_offers`
4. `dispatch_jobs`

### Order State Machine
`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED`
- Cancellation (`CANCELLED`) is allowed from `PLACED` and `ACCEPTED` only (blocked from `READY` onward).
- Dispatch enqueues **only** when an order is both `READY` and `PAID`.

---

## 3. Key Trade-Offs

| Decision | Trade-Off & Rationale |
|---|---|
| **PostgreSQL transactional outbox vs Kafka/RabbitMQ** | Zero extra infrastructure and atomic order-status + job-enqueue commits via `FOR UPDATE SKIP LOCKED`. Lower peak throughput than a dedicated broker, but sufficient and far simpler for a single-city service. |
| **Redis GEO + Lua + 60s freshness vs PostGIS** | Sub-millisecond 5s GPS writes without hammering PostgreSQL. Authoritative timestamp is generated inside Lua via Redis `TIME`, and nearby queries independently filter stale riders. |
| **Optimistic locking (`@Version`) + Advisory Locks** | `pg_advisory_xact_lock` serializes concurrent order-creation retries by idempotency key; `@Version` rejects stale concurrent status updates cleanly with HTTP `409`. |
| **Manual SQL `V1`–`V5` vs Flyway** | Avoids runtime migration locks/dependencies on Spring Boot 4.2.1 and keeps `prod` at `JPA_DDL_AUTO=validate`. Requires running SQL files once before booting a fresh cloud DB. |
| **SSE via `fetch()` + `ReadableStream` vs `EventSource`** | Native `EventSource` cannot send `Authorization: Bearer <jwt>`. Streaming with `fetch()` avoids leaking JWTs in query strings and adds jittered exponential backoff + snapshot recovery. |
| **Resilient Redis Pub/Sub listener startup** | Catches transient cold-start TLS timeouts (e.g. Render Free 0.1 CPU → Upstash) and retries on a single daemon thread every 5s without crashing Tomcat, while keeping `/actuator/health/readiness` strictly truthful via `RedisHealthIndicator`. |
| **LLM calls outside DB transactions** | `SupportService` loads history in a short read tx, executes LLM/tool calls with no JDBC connection held, and persists turns in a short write tx protected by `@Version`. |
| **Combined API + Worker mode for Render Free** | Runs the exact existing `DispatchWorkerRunner` loop inside the API container to stay inside free-tier limits (512 MB RAM, sleeps after inactivity). Independent `worker` Docker target remains intact for production scaling. |
| **Mock payment gateway + opt-in server-signed confirm** | No live PSP credentials required for demos while still exercising raw-body HMAC-SHA256 verification and replay protection. `PAYMENT_MOCK_COMPLETE_ENABLED` defaults to `false`. |
