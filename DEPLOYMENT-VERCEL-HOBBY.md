# Tomato Live — Vercel Hobby Deployment Preparation Guide

> **Scope & Status:** This document is a **deployment preparation plan and compatibility audit** for Vercel's **Hobby (Free)** plan. Nothing in this guide has been deployed, no cloud resources have been provisioned, and no `vercel.json` has been created yet. Passing tests (`137/137`) and local Docker smoke tests do **not** certify production readiness or 50,000 orders/day capacity.
>
> **Important Hobby Plan Policy Notice:** Under Vercel's Fair Use Guidelines, the **Hobby plan is strictly for personal, non-commercial use**. Commercial food-delivery operations (revenue, client work, SaaS, ads, or paid orders) require **Vercel Pro** or another commercial host.
>
> **Beta Feature Notice:** Vercel **Container Runtime** and **Vercel Daemons** are beta features. Verify exact limits, `PORT` routing, and region support in Vercel's live dashboard before provisioning.

---

## 1. Proposed Architecture

```mermaid
flowchart LR
  User["Browser / Mobile / Rider Apps"] -->|"HTTPS"| FE["Frontend\n(Vercel Hobby)"]
  FE -->|"HTTPS / JWT / SSE\n(proxy or CORS)"| API["Spring Boot 4.2.1 API\n(Vercel Container Runtime, Beta\nFluid Compute, Scale-to-Zero)"]
  GW["Payment Gateway Webhook\n(Mock in M6; Real later)"] -->|"POST /api/payments/webhook\nX-Signature HMAC-SHA256"| API
  API -->|"TLS JDBC (small pool)"| PG[("External Managed\nPostgreSQL 16/18")]
  API -->|"TLS (REDIS_SSL_ENABLED=true)"| Redis[("External Managed\nRedis 7/8")]
  API -.->|"Optional HTTPS\n(LLM_ENABLED=false by default)"| LLM["External OpenAI-compatible\nLLM Provider"]
  Worker["DispatchWorkerApplication\n(External Always-On Worker Host\nimage: target=worker)"] -->|"SKIP LOCKED / Offer Expiry\nReconcile Unavailable Riders"| PG
  Worker -->|"GEO Query / Stale Eviction\nAvailability Sync"| Redis
```

**Why the worker runs externally (not on Vercel Hobby Daemons):**
- Official Vercel Daemons documentation gives Hobby **420 GB-hours/month** of Provisioned Memory (pooled across the team, billed including idle/waiting time) and **5 Active CPU-hours/month**.
- A single continuously running **2 GiB** daemon exhausts 420 GB-hours in ~**8.75 days**; a **1 GiB** daemon exhausts it in ~**17.5 days** — after which Vercel pauses team daemons until the next UTC month.
- Hosting `tomato-live-worker` on an external always-on container host avoids mid-month pause outages.

---

## 2. Component Compatibility Matrix

| Component | Target Host | Compatibility | Key Constraints & Notes |
|---|---|---|---|
| **Frontend** *(not yet in this repo)* | Vercel Hobby | **PASS** | Standard static/Next.js/Vite deployment. If hosted on a separate origin from the API, configure CORS on the API or use Vercel rewrites to proxy `/api/*`. |
| **Spring Boot 4.2.1 HTTP API** (`target=runtime`) | Vercel Container Runtime (Beta) on Fluid Compute | **PASS w/ Caveats** | Image is `linux/amd64` (~141.8 MB), Java 21, non-root `tomato:tomato`. Scales to zero after **5 min** idle (prod) / **30s** (preview). **Verify `PORT=8080` routing vs default port `80`** and JVM cold start (~12–17s observed locally). Max **2 GB RAM**, **1 vCPU**, **300s** execution duration on Hobby. |
| **Dispatch & Cleanup Worker** (`target=worker`) | External always-on container host | **PASS (Recommended)** | Image is `linux/amd64` (~141.8 MB), `WebApplicationType.NONE`, zero Tomcat/SSE/PubSub, graceful SIGTERM shutdown (verified locally: exit `143`, loop stopped in `89 ms`). Needs `>= 512 MiB–1 GiB` RAM, no inbound HTTP port required, auto-restart on crash. |
| **PostgreSQL 16/18** | External managed PostgreSQL | **PASS** | Must support TLS (`sslmode=require`), `FOR UPDATE SKIP LOCKED`, partial unique indexes, `pg_advisory_xact_lock`, and enough connections for Fluid compute scale-out + worker. |
| **Redis 7/8** | External managed Redis | **PASS** | Must support TLS (`REDIS_SSL_ENABLED=true`), Lua scripts (`TIME`, `GEOADD`, `ZRANGEBYSCORE`, `SISMEMBER`), Pub/Sub (`PSUBSCRIBE`), and ideally `maxmemory-policy noeviction` so live rider keys are never silently evicted. |
| **SSE Tracking** (`GET /api/orders/{id}/track`) | Vercel Container Runtime (Fluid Compute) | **PASS w/ Tuning** | Fluid compute supports SSE streaming, but Hobby **hard-caps every request at 300s**. Lower `TRACKING_SSE_TIMEOUT_MS` (e.g. `240000`–`270000`) so clients reconnect gracefully before Vercel terminates the stream. |
| **WebSockets** | Vercel Functions | **Not Used / Limited** | Vercel supports native WebSockets pinned to one instance, still capped at **300s** on Hobby. Tomato Live uses SSE + Redis Pub/Sub instead (no change needed). |

### Hobby Plan Platform Caps (Verified Official Docs)

| Metric | Hobby Cap | On Exceeding Cap |
|---|---|---|
| Function Invocations | `1,000,000` / month | Project paused (`503 DEPLOYMENT_PAUSED`) until reset (~30 days) or upgrade |
| Active CPU (Functions) | `4` CPU-hours / month | Project paused |
| Provisioned Memory (Functions) | `360` GB-hours / month | Project paused |
| Function Max Duration | `300` seconds (default & max) | Request terminated |
| Function Max Memory / vCPU | `2 GB` / `1 vCPU` | — |
| Fast Data Transfer / Fast Origin Transfer | `100 GB` / `10 GB` / month | Project paused |
| VCR Container Registry | `10` repos/project, `50` images/repo, `1,000` tags/repo | — |
| Daemons (Beta — not recommended for 24/7) | `5` Active CPU-hrs, `420` GB-hrs/month (`1` or `2 GiB`) | Daemons stopped until 1st of next UTC month |

> **Uncertainty note:** Official Vercel docs confirm `Dockerfile` / `Dockerfile.vercel` container builds target `linux/amd64` and route to port `80` or `$PORT` (defaulting to `80`). Whether Vercel Container Runtime honors a `Dockerfile`-defined `ENV PORT=8080` or requires either the Vercel dashboard `PORT=8080` env var or binding port `80` must be confirmed during the first staging test deploy (non-root user `tomato` cannot bind privileged port `80` without `CAP_NET_BIND_SERVICE` or root).

---

## 3. Required Environment Variable Matrix

All secrets must be stored in your host's encrypted environment variable store. Never commit secrets to source control or Docker images.

| Variable | API | Worker | Required | Notes / Recommended Value |
|---|---|---|---|---|
| `JWT_SECRET` | Yes | Yes* | **Yes** | Base64-encoded HMAC-SHA256 secret (`>= 32` decoded bytes). No default in `application.yml`. *(*Validated at startup by `JwtProperties` even on worker.)* |
| `JWT_ISSUER` | Yes | Yes | Recommended | e.g. `tomato-live-prod` |
| `JWT_EXPIRATION_SECONDS` | Yes | Optional | Optional | Default `3600` (1 hour) |
| `PAYMENT_WEBHOOK_SECRET` | Yes | Yes* | **Yes** | Strong random secret `>= 32` chars. Startup **fails** in `prod` / `validate` mode if blank, `< 32` chars, or equal to `whsec_aiopen_r2_test`. |
| `PAYMENT_WEBHOOK_TOLERANCE_SECONDS` | Yes | Optional | Optional | Default `300` |
| `PAYMENT_DEFAULT_CURRENCY` | Yes | Optional | Optional | Default `INR` |
| `DATABASE_URL` | Yes | Yes | **Yes** | `jdbc:postgresql://<host>:<port>/<db>?sslmode=require` (overrides `DB_HOST`/`DB_PORT`/`DB_NAME`/`DB_SSL_MODE` dev fallbacks) |
| `DB_USERNAME` | Yes | Yes | **Yes** | Managed PG user (override local default `tomato`) |
| `DB_PASSWORD` | Yes | Yes | **Yes** | Managed PG password (override local dev fallback) |
| `JPA_DDL_AUTO` | Yes | Yes | **Yes** | `validate` (already set in `Dockerfile`; keep explicit) |
| `JPA_SHOW_SQL` | Yes | Yes | **Yes** | `false` (already set in `Dockerfile`; keep explicit) |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | Yes | Yes | **Recommended** | Start small (e.g. `3`–`5` per API instance, `3`–`5` for worker) to avoid exhausting managed PG connection limits on scale-out. *(Standard Spring Boot env binding for HikariCP.)* |
| `REDIS_HOST` | Yes | Yes | **Yes** | Managed Redis hostname (note: app does **not** currently parse a single `REDIS_URL`; split into host/port/password/SSL) |
| `REDIS_PORT` | Yes | Yes | **Yes** | Managed Redis port (often `6379` or provider TLS port) |
| `REDIS_PASSWORD` | Yes | Yes | **Yes** | Managed Redis password/auth token |
| `REDIS_SSL_ENABLED` | Yes | Yes | **Yes** | `true` for TLS (`rediss://`) |
| `REDIS_CONNECT_TIMEOUT` / `REDIS_TIMEOUT` | Yes | Yes | Optional | Default `1s` / `1s` |
| `PORT` | Yes | No | **Verify** | `Dockerfile` sets `8080`; confirm Vercel routes traffic to `$PORT` (or adjust before deploy) |
| `SPRING_PROFILES_ACTIVE` | Yes | Yes | **Yes** | `prod` (already set in `Dockerfile`) |
| `DISPATCH_WORKER_ENABLED` | `false` | `true` | **Yes** | Already set per target in `Dockerfile` (`runtime`: `false`, `worker`: `true`) |
| `DISPATCH_DEFAULT_RIDER_CAPACITY` | Optional | Yes | Optional | Default `2` |
| `DISPATCH_OFFER_TTL_SECONDS` | Optional | Yes | Optional | Default `30` |
| `TRACKING_SSE_TIMEOUT_MS` | Yes | No | **Recommended** | Set `240000`–`270000` on Hobby (below Vercel's `300s` max duration) |
| `TRACKING_HEARTBEAT_INTERVAL_SECONDS` | Yes | No | Optional | Default `15` |
| `TRACKING_MAX_CONNECTIONS` | Yes | No | Optional | Per-instance cap (default `1000`; tune to 2 GB RAM ceiling) |
| `LLM_ENABLED` | Yes | No | Optional | Keep `false` until real API key and billing caps are configured |
| `LLM_API_URL` / `LLM_API_KEY` / `LLM_MODEL` | If enabled | No | Conditional | OpenAI-compatible endpoint/key/model; never hardcode |
| `RIDER_LOCATION_KEY_PREFIX` | Yes | Yes | Optional | Must match between API and worker (e.g. `prod:`) |
| `TRACKING_CHANNEL_PREFIX` | Yes | Yes | Optional | Must match across API instances (default `tracking:order:`) |
| `VITE_API_BASE_URL` *(Frontend project only)* | No | No | **Yes (Frontend)** | Public build-time API origin (or empty if using Vercel `/api/*` rewrites). **Never put secrets in `VITE_*` variables.** |

---

## 4. API Deployment Procedure (Vercel Container Runtime — Future Execution)

1. **Pre-requisites**:
   - Confirm Hobby non-commercial eligibility (or upgrade to Pro if commercial).
   - Resolve the code/config gaps listed in our audit (CORS or frontend rewrite proxy, `server.forward-headers-strategy`, `PORT` verification, Hikari pool size).
   - Initialize a Git repository and push only source code (verify `.gitignore` excludes `.env*`, logs, `target/`).
   - Apply `V1`–`V4` SQL migrations to external PostgreSQL **first**.
2. **Dockerfile & Build Context**:
   - Vercel automatically detects root `Dockerfile` and builds the **final stage** (`runtime` = HTTP API). It does **not** select intermediate targets like `worker`.
   - Confirm build context stays clean (consider adding `bin/` to `.dockerignore`).
   - Current image architecture is `linux/amd64` (matches Vercel Container Runtime).
3. **Configure Environment Variables** in Vercel Project Settings (Production & Preview separately; never reuse local secrets or `whsec_aiopen_r2_test`).
4. **Verify `PORT` & Startup**:
   - Deploy a staging/preview build first.
   - Confirm whether Vercel routes to `PORT=8080` or expects port `80` (do **not** bind port `80` as root without understanding security trade-offs).
   - Confirm cold-start latency and readiness probe response.
5. **Do not enable `@Scheduled` or `DISPATCH_WORKER_ENABLED=true`** on the API project.

---

## 5. External Worker Hosting Requirements

Host the worker image (`docker build --target worker -t tomato-live-worker:<tag> .`) on any always-on container platform supporting `linux/amd64` OCI images and `SIGTERM` graceful shutdown (e.g., Railway, Render, Fly.io, DigitalOcean App Platform, AWS ECS/Fargate, GCP Cloud Run with always-on CPU/instance, or a small VPS):

- **Inbound HTTP**: None required (no listening port, no Tomcat, no SSE/PubSub beans).
- **Compute**: Start with `1` replica (`>= 512 MiB–1 GiB` RAM, `0.25–1 vCPU`). Multiple replicas are safe because claiming uses PostgreSQL `FOR UPDATE SKIP LOCKED` and lease expiry.
- **Shutdown grace period**: At least `15s` (`DispatchWorkerRunner` joins the active cycle up to `10s`). Note that OpenJDK returns exit code **`143`** on graceful `SIGTERM` — configure health/alert rules accordingly.
- **Restart policy**: Always restart on unexpected crash.
- **Environment**: Must point to the **exact same** PostgreSQL database, Redis instance, `RIDER_LOCATION_KEY_PREFIX`, and `DISPATCH_DEFAULT_RIDER_CAPACITY` as the API.
- **Local build command** (reuses compiled artifact):
  ```powershell
  docker build --target worker -t tomato-live-worker:<tag> .
  ```
- **Run command** (no `--entrypoint`, no `-e DISPATCH_WORKER_ENABLED=true` needed):
  ```powershell
  docker run --rm --env-file worker.env tomato-live-worker:<tag>
  ```

---

## 6. PostgreSQL & Redis Requirements

### PostgreSQL (16 or 18)
- **TLS mandatory**: `sslmode=require` (or `verify-full` with CA cert).
- **Required features**: `FOR UPDATE SKIP LOCKED`, partial unique indexes (`WHERE status IN (...)`), `pg_advisory_xact_lock(hashtextextended(...))`, `uuid`, `timestamptz`.
- **Connection pooling note**: If placing PgBouncer in front of PostgreSQL, prefer **session pooling** or verify that **transaction pooling** supports `pg_advisory_xact_lock` cleanly (transaction-level advisory locks are safe only inside an explicit transaction block, which `OrderService` and `PaymentService` use).
- **Backups**: Enable automated daily backups + point-in-time recovery (PITR) on the managed provider and test restore procedures before live traffic.

### Redis (7 or 8)
- **TLS mandatory**: `REDIS_SSL_ENABLED=true`.
- **Required features**: Lua scripting (`EVAL`/`EVALSHA`), `TIME`, `GEOADD`, `GEOSEARCH`, `ZRANGEBYSCORE`, `SISMEMBER`, `SET NX EX`, `PSUBSCRIBE`/`PUBLISH`.
- **Memory policy**: `noeviction` strongly recommended so active rider `last_seen`, `geo`, `available`, and rate-limit keys are never silently evicted under memory pressure.
- **Compatibility warning**: Verify your managed Redis provider allows `TIME` inside Lua scripts (standard Redis 7/8 allows it; some serverless HTTP-only Redis proxies restrict Lua/PubSub/persistent connections — `TrackingRedisConfig` requires persistent Pub/Sub TCP/TLS).

---

## 7. Database Migration & Backup Procedure

Migrations are **additive, idempotent SQL scripts** in `src/main/resources/db/migration/` (no Flyway/Liquibase is wired):

1. `V1__baseline_schema.sql` — `users`, `orders`, `idempotency_records`.
2. `V2__order_version_and_m4_dispatch.sql` — `orders.version`, pickup coordinates, `rider_profiles`, `dispatch_jobs`, `rider_offers`.
3. `V3__m5_tracking_m6_payments_m7_support.sql` — `orders.delivery_latitude`, `orders.delivery_longitude`, `orders.payment_status`, `payments`, `payment_webhook_events`, `support_conversations`, `support_messages`.
4. `V4__harden_payments_and_rider_availability.sql` — `uk_payments_one_active_or_succeeded_per_order`, `rider_profiles.manually_paused`, `support_conversations.version`.

**Execution rule (always BEFORE deploying new container versions):**
1. Take a managed PostgreSQL snapshot/backup before applying any new migration.
2. Run each unapplied script in order with `psql -v ON_ERROR_STOP=1`.
3. Keep `JPA_DDL_AUTO=validate` on both API and worker so startup fails fast on any schema mismatch.
4. Never run `TRUNCATE`, `DROP`, `FLUSHDB`, or `FLUSHALL` against shared environments.

---

## 8. Health Checks & Smoke Tests

| Check | Command / Endpoint | Expected Result |
|---|---|---|
| API liveness | `GET https://<api>/actuator/health/liveness` | HTTP `200`, `{"status":"UP"}` (no details exposed) |
| API readiness | `GET https://<api>/actuator/health/readiness` | HTTP `200`, `{"status":"UP"}` (verifies PG + Redis) |
| Metrics auth | `GET https://<api>/actuator/metrics` (no token) | HTTP `401` JSON |
| Auth flow | `POST /api/auth/register` → `GET /api/auth/me` | `201` + JWT, then `200` profile (no password hash) |
| Unpaid webhook block | `POST /api/payments/webhook` (invalid sig) | HTTP `401` |
| Order + Payment + Dispatch | Create order → pay → signed `payment.succeeded` → mark `READY` | Worker logs offer creation; rider accepts once |
| Tracking snapshot & SSE | `GET /api/orders/{id}/tracking` & `/track` | `200` JSON snapshot; `text/event-stream` `SNAPSHOT` event |
| Worker logs | Inspect external worker logs | `Starting independent dispatch worker loop` with **no** Tomcat, **no** `sse-heartbeat`, **no** Pub/Sub listener |
| Worker SIGTERM | Trigger graceful restart on worker host | `Shutdown requested` → `Dispatch worker loop stopped cleanly` → `HikariPool-1 - Shutdown completed` (exit `143`) |

---

## 9. SSE Reconnect Behavior

- Endpoint: `GET /api/orders/{id}/track` (`text/event-stream`).
- Every new connection authorizes first, registers in `TrackingStreamManager`, buffers up to `50` concurrent events while loading a fresh snapshot from PostgreSQL + Redis, emits `SNAPSHOT`, flushes buffered events, and sends `HEARTBEAT` every `15s`.
- **On Hobby (300s hard cap)**: set `TRACKING_SSE_TIMEOUT_MS=240000`–`270000` so streams close gracefully before Vercel cuts the connection.
- **Client requirement**: On stream close/timeout/network drop (or container scale-to-zero/recycle), reconnect with backoff (e.g. `1s → 2s → 5s`, jittered) and replace UI state from the fresh `SNAPSHOT` event (do **not** depend on Pub/Sub message replay across disconnects). Stop reconnecting on `ORDER_TERMINAL` (`DELIVERED` / `CANCELLED`).
- Per-instance `TRACKING_MAX_CONNECTIONS` is **local to each container**, not global.

---

## 10. Rollback Procedure

1. **API rollback**: Promote the previous immutable deployment/image in Vercel. Because `V1`–`V4` migrations are additive, older API versions remain schema-compatible.
2. **Worker rollback**: Roll the external worker host back to the previous `tomato-live-worker:<prev-tag>` image. Existing jobs/offers remain durably stored in PostgreSQL and are safely reclaimed after lease expiry.
3. **Database recovery**: Do **not** run destructive down-migrations. Restore from managed PostgreSQL snapshot/PITR only for catastrophic corruption.
4. **Post-rollback checks**: Re-verify `/actuator/health/readiness`, verify worker polling resumes, and inspect dead/retried `dispatch_jobs` and `payment_webhook_events`.

---

## 11. Known Limitations & Cost Considerations

*(No vendor prices are invented here; consult each provider's live pricing page before selecting tiers.)*

### Architectural / Operational Limitations
- **Hobby is non-commercial**: Cannot legally host a live revenue-generating food-delivery service on Hobby.
- **Scale-to-zero JVM cold starts**: ~12–17s local startup; Hobby scales production functions to zero after 5 min idle.
- **Mocks still in place**: `MockPaymentGateway` (no real money), `StraightLineEtaEstimator` (no live road routing), `LLM_ENABLED=false` (never live-tested with paid LLM API).
- **No `restaurants` entity**, **no PostgreSQL foreign keys**, **no CORS bean**, **no `server.forward-headers-strategy`**, **no `REDIS_URL` parser**, and **no automated migration runner**.
- **Load / scale unproven**: Neither 50,000 orders/day nor dense-area Redis `GEOSEARCH` (`maxSearchCandidates=200`) has been load-tested.

### Cost Drivers to Estimate
- **Vercel**: Function invocations, Active CPU-hours, Provisioned Memory GB-hours (SSE connections keep provisioned memory allocated for their open duration!), Fast Data / Origin Transfer.
- **External Worker Host**: 1 continuously running small container (`512 MiB–1 GiB` RAM).
- **Managed PostgreSQL**: Storage, compute tier, connection limit, automated backups/PITR.
- **Managed Redis**: Memory size, TLS/HA tier, command ops/sec (5s GPS pings + Pub/Sub fan-out).
- **Optional LLM Provider**: Per-token cost once `LLM_ENABLED=true`.

---

## 12. Future Upgrade Path to Vercel Pro

Moving from Hobby to **Vercel Pro** (required before any commercial launch) unlocks:
- Commercial use rights and higher/overage-billed Fluid compute allowances (eliminating hard-stop monthly pauses on traffic spikes).
- Extended function execution duration (up to `800s` on Pro, reducing SSE reconnect churn; confirm current beta limits).
- Larger function memory ceilings (up to `4 GB` on Pro).
- Higher Daemon allowances if you later choose to run the worker as a Vercel Daemon instead of an external host (still calculate monthly GB-hours for 24/7 operation before migrating: e.g. `1 GiB × 730 hrs = 730 GB-hrs/month`, `2 GiB × 730 hrs = 1,460 GB-hrs/month`).
- Team collaboration, previews, log drains, and stronger observability integrations.

---

## 13. Frontend Status & Stack Decision (React + Vite + TypeScript)

### Existing Repository Inspection
Confirmed **no frontend code exists** in this repository (`src/main/resources/static`, `src/main/resources/templates`, and the project tree contain zero `.js`, `.jsx`, `.ts`, `.tsx`, `.html`, `.css`, or `.json` files outside `target/`, `.mvn/`, and `bin/`).

### React + Vite + TypeScript vs Next.js

| Criterion | React + Vite + TypeScript (**Recommended**) | Next.js |
|---|---|---|
| Fit with Spring Boot 4.2.1 backend | Clean pure SPA consuming existing stateless JWT REST + SSE APIs; zero duplicate server layer | Adds a second Node.js server/BFF layer you do not need right now |
| Vercel Hobby usage | Serves static assets from Vercel CDN — consumes **zero** Function Invocations, Active CPU, or Fluid Memory for UI pages | SSR/RSC pages consume Fluid compute Hobby quotas (`4 CPU-hrs`, `360 GB-hrs`) |
| SSE & JWT handling | Straightforward client-side `fetch()` streaming with `Authorization: Bearer` header and `AbortController` | Extra care needed to avoid leaking server/client token boundaries or double-proxying SSE |
| Build speed & simplicity | Fast static build (`dist/`), simple `vercel.json` SPA rewrite when created | Heavier toolchain, App Router/Server Action conventions unused against Java backend |
| SEO / public marketing pages | Limited (CSR only) | Strong SSR/SSG if public restaurant SEO pages become a core requirement later |

**Recommendation:** Use **React + Vite + TypeScript** with responsive mobile-first CSS/component architecture (e.g., CSS Modules or Tailwind CSS — decide at scaffold time; do not install dependencies yet). Re-evaluate Next.js only if public SEO-indexed restaurant/menu landing pages become a requirement.

---

## 14. Verified Backend API Integration Inventory (Derived from Source Code)

Every endpoint, HTTP status, role, and DTO field below is verified directly against the current controllers, `SecurityConfig.java`, and DTO classes. **No endpoints or fields are invented.**

### Common Error Shapes (Handle Both in API Client)
- **Field validation (`400`)** — `MethodArgumentNotValidException`:
  `{ "timestamp": string, "status": 400, "error": "Validation Failed", "messages": Record<string, string> }`
- **All other errors (`400`/`401`/`403`/`404`/`409`/`429`/`503`)**:
  `{ "timestamp": string, "status": number, "error": string, "message": string }`

### Roles & Enums
- `Role`: `CUSTOMER` | `RESTAURANT` | `RIDER` | `ADMIN`
- `OrderStatus`: `PLACED` | `ACCEPTED` | `READY` | `PICKED_UP` | `DELIVERED` | `CANCELLED`
  - Legal transitions: `PLACED -> ACCEPTED | CANCELLED`, `ACCEPTED -> READY | CANCELLED`, `READY -> PICKED_UP`, `PICKED_UP -> DELIVERED`, `DELIVERED/CANCELLED -> none`.
- `OrderPaymentStatus`: `UNPAID` | `PENDING` | `PAID` | `FAILED` | `REFUND_PENDING` | `REFUNDED`
- `PaymentStatus`: `PENDING` | `SUCCEEDED` | `FAILED` | `REFUND_PENDING` | `REFUNDED`
- `OfferStatus`: `PENDING` | `ACCEPTED` | `EXPIRED` | `REJECTED` | `CANCELLED`

### Authentication (`AuthController`)
| Method & Path | Access | Request Body / Headers | Response (`Status`) |
|---|---|---|---|
| `POST /api/auth/register` | Public | `{ email, password, fullName }` (`email` valid ≤255; `password` 8–72 chars / ≤72 UTF-8 bytes; `fullName` ≤120). Always creates `CUSTOMER`. | `201` `AuthResponse`: `{ accessToken, tokenType, expiresIn, userId, email, role }` |
| `POST /api/auth/login` | Public | `{ email, password }` | `200` `AuthResponse` (`401` on invalid credentials) |
| `GET /api/auth/me` | Authenticated | `Authorization: Bearer <jwt>` | `200` `UserProfileResponse`: `{ id, email, fullName, role, enabled, createdAt }` |

### Orders (`OrderController`)
| Method & Path | Access | Request Body / Headers | Response (`Status`) |
|---|---|---|---|
| `POST /api/orders` | `CUSTOMER` only (`request.customerId` must equal JWT `sub`) | Header `Idempotency-Key` (non-blank, ≤255). Body `CreateOrderRequest`: `{ customerId, restaurantId, total, deliveryAddress, pickupLatitude?, pickupLongitude?, deliveryLatitude?, deliveryLongitude? }` (coord pairs must both be set or both null; `total >= 0.01`, ≤10 int / 2 frac digits; `deliveryAddress` ≤500). | `200` `OrderResponse`: `{ id, customerId, restaurantId, riderId, total, status, deliveryAddress, createdAt, updatedAt }` |
| `GET /api/orders/{id}` | `ADMIN`, owning `CUSTOMER`, owning `RESTAURANT`, assigned `RIDER` | `Authorization: Bearer <jwt>` | `200` `OrderResponse` |
| `POST /api/orders/{id}/status` | Role + ownership + state machine (`CUSTOMER`: `CANCELLED`; `RESTAURANT`: `ACCEPTED \| READY \| CANCELLED`; `RIDER`: `PICKED_UP \| DELIVERED`; `ADMIN`: any legal) | Body `UpdateOrderStatusRequest`: `{ status }` (`OrderStatus`). Note: `READY` only enqueues dispatch if order `paymentStatus == PAID`. | `200` `OrderResponse` |

### Payments (`PaymentController`)
| Method & Path | Access | Request Body / Headers | Response (`Status`) |
|---|---|---|---|
| `POST /api/payments` | `CUSTOMER` (owning order) | Header `Idempotency-Key` (non-blank, ≤255). Body `CreatePaymentRequest`: `{ orderId, currency? }` (`currency` 3-letter uppercase ISO code; defaults to `INR`). Amount always comes from PostgreSQL `order.total`. | `201` `PaymentResponse`: `{ id, orderId, customerId, providerReference, provider, amount, currency, status, failureReason, createdAt, updatedAt }` (`409` if active/succeeded payment already exists or replay currency/order differs) |
| `GET /api/payments/{id}` | `ADMIN`, owning `CUSTOMER`, owning `RESTAURANT` (`RIDER` denied) | `Authorization: Bearer <jwt>` | `200` `PaymentResponse` |
| `POST /api/payments/webhook` | Public (**server-to-server only**, HMAC-SHA256 — **never call from browser**) | Header `X-Signature: t=<unix>,v1=<hex>`, raw JSON body (`eventId`, `eventType`, `providerReference`, `reason?`) | `200` JSON outcome map |

### Live Tracking (`OrderTrackingController`)
| Method & Path | Access | Request Headers | Response (`Status`) |
|---|---|---|---|
| `GET /api/orders/{id}/tracking` | `ADMIN`, owning `CUSTOMER`, owning `RESTAURANT`, assigned `RIDER` | `Authorization: Bearer <jwt>` | `200` `OrderTrackingSnapshot`: `{ orderId, status, paymentStatus, assignedRiderId, riderOnline, riderAvailable, latitude, longitude, lastLocationUpdateAt, eta, snapshotAt }` where `eta` is `{ estimatedMinutes, estimatedArrivalAt, distanceKm, method, uncertain, note }` |
| `GET /api/orders/{id}/track` | Same as `/tracking` | `Authorization: Bearer <jwt>` (**use `fetch()` streaming, NOT native `EventSource`**) | `200` `text/event-stream` emitting events `SNAPSHOT` (`OrderTrackingSnapshot`), `HEARTBEAT` (`{ timestamp }`), `LOCATION_UPDATE`, `STATUS_CHANGE`, `RIDER_ASSIGNED`, `ORDER_TERMINAL` (`TrackingEvent`: `{ eventId, type, orderId, orderStatus, riderId, riderOnline, latitude, longitude, eta, timestamp }`) |

### Rider Location & Offers (`RiderLocationController`, `RiderOfferController`)
| Method & Path | Access | Request Body / Headers | Response (`Status`) |
|---|---|---|---|
| `POST /api/riders/{id}/location` | `RIDER` (self: `{id}` == JWT `sub`) | Body `UpdateRiderLocationRequest`: `{ latitude, longitude, available? }` (`lat` −90..90, `lng` −180..180, finite; `available` optional — omitting preserves prior state; explicit `false` persists manual pause). | `200` `RiderLocationResponse`: `{ riderId, latitude, longitude, available, online, updatedAt }` |
| `GET /api/riders/{id}/offers` | `RIDER` (self) | `Authorization: Bearer <jwt>` | `200` `RiderOfferResponse[]`: `[{ id, orderId, riderId, status, distanceKm, createdAt, expiresAt, respondedAt }]` |
| `POST /api/riders/{id}/offers/{offerId}/accept` | `RIDER` (self) | `Authorization: Bearer <jwt>` | `200` `RiderOfferResponse` (`409` if expired, unpaid, already assigned, or at max capacity) |
| `POST /api/riders/{id}/offers/{offerId}/reject` | `RIDER` (self) | `Authorization: Bearer <jwt>` | `200` `RiderOfferResponse` |

### AI Customer Support (`SupportController`)
| Method & Path | Access | Request Body / Headers | Response (`Status`) |
|---|---|---|---|
| `POST /api/support/chat` | Authenticated (any role; tools enforce order ownership) | Body `SupportChatRequest`: `{ message, conversationId? }` (`message` non-blank, ≤1000 chars). | `200` `SupportChatResponse`: `{ conversationId, reply, toolsUsed, timestamp }` (`409` on concurrent conversation turn, `429` rate limited, `503` when `LLM_ENABLED=false` or Redis/LLM unavailable) |

### Backend API Gaps to Know Before Building UI
- No list/collection endpoints exist yet (`GET /api/orders`, `GET /api/payments`, `GET /api/restaurants`, `GET /api/support/conversations`). Initial UI views must navigate by known `orderId`/`paymentId` (or save IDs client-side from creation responses) until list endpoints are added.
- `OrderResponse` omits `paymentStatus` and coordinates; read `paymentStatus` from `GET /api/orders/{id}/tracking` or `GET /api/payments/{id}`.
- No public `GET /api/riders/{id}/location`, no refresh-token/logout endpoint, and no admin user-provisioning endpoint (`RESTAURANT`/`RIDER`/`ADMIN` accounts are provisioned out-of-band).

---

## 15. Frontend Architecture & Role Matrix

- **Auth & JWT Handling**:
  - Store `accessToken` in memory (preferred) or `sessionStorage` with an expiry check (`expiresIn` seconds). Never place JWTs in URL query strings.
  - On app load, call `GET /api/auth/me` to restore `user` (`id`, `email`, `fullName`, `role`). On `401`, clear token and redirect to `/login`.
  - Logout clears client auth state/token (backend is stateless).
- **Protected Routes & Role Layouts**:
  - Public routes: `/login`, `/register` (creates `CUSTOMER` only).
  - `CUSTOMER` layout (`/customer/*`): Create Order (generates `crypto.randomUUID()` `Idempotency-Key`), Order Detail & Payment (`POST /api/payments` with `Idempotency-Key`), Live Tracking (SSE + snapshot recovery), AI Support Chat.
  - `RESTAURANT` layout (`/restaurant/*`): Order Lookup & Lifecycle Controls (`ACCEPTED`, `READY` with unpaid warning, `CANCELLED`), Payment Status view.
  - `RIDER` layout (`/rider/*`): Shift Availability Toggle (`available: true/false`), 5-second GPS Publisher (`navigator.geolocation` + manual coordinate fallback for testing), Pending Offers queue (30s countdown + Accept/Reject), Assigned Order Delivery Controls (`PICKED_UP`, `DELIVERED`).
  - `ADMIN` layout (`/admin/*`): Order & Tracking Inspector, Status Override controls, Payment Inspector, Support Chat tester.
- **API Client Structure**:
  - Single typed `apiFetch<T>()` wrapper reading `import.meta.env.VITE_API_BASE_URL`, attaching `Authorization: Bearer <token>`, injecting `Idempotency-Key` where required, and normalizing both `{ message }` and `{ messages }` error payloads into a typed `ApiError`.
  - Separate `streamOrderTracking(orderId, token, handlers, signal)` using **`fetch()` + `ReadableStream` SSE parser** (native `EventSource` cannot send `Authorization` headers) with `AbortController` cleanup.
- **SSE & Snapshot Recovery**:
  1. Open streaming `fetch()` to `GET /api/orders/{id}/track`.
  2. Replace local tracking state completely on `SNAPSHOT`.
  3. Apply incremental `LOCATION_UPDATE`, `STATUS_CHANGE`, and `RIDER_ASSIGNED` events; ignore stale events older than current `snapshotAt`/timestamp.
  4. On `HEARTBEAT`, update last-seen connection indicator.
  5. On `ORDER_TERMINAL` (`DELIVERED`/`CANCELLED`), stop reconnecting and display terminal state.
  6. On disconnect/300s Hobby timeout/container scale-to-zero, reconnect with jittered exponential backoff (`1s → 2s → 5s`, capped); optionally fetch `GET /api/orders/{id}/tracking` for immediate fallback while offline.
- **Responsive Mobile-First Layout**:
  - Design Rider & Customer tracking views for `360px`–`430px` mobile viewports first (thumb-friendly action buttons, sticky status bar), scaling cleanly to tablet/desktop dashboard layouts for Restaurant & Admin.
- **Error & Loading States**:
  - Skeletons on initial loads, disabled submit buttons during mutations (preserving the same `Idempotency-Key` across retries of the same form submission), inline field errors from `400` `messages`, explicit banners for `401` (re-login), `403` (forbidden), `409` (conflict/retry), `429` (rate limit), and `503` (service/AI/location temporarily unavailable).

---

## 16. Proposed Frontend Folder Structure

*(For future scaffolding — do NOT create these files yet.)*

```text
frontend/
├── index.html
├── package.json
├── tsconfig.json
├── vite.config.ts
├── vercel.json                  # Future: SPA rewrite /* -> /index.html (+ optional /api/* proxy)
├── .env.example                 # VITE_API_BASE_URL=
└── src/
    ├── main.tsx
    ├── App.tsx
    ├── styles/
    │   ├── tokens.css
    │   └── global.css
    ├── api/
    │   ├── client.ts            # Typed fetch wrapper, Bearer header, normalized ApiError
    │   ├── auth.ts
    │   ├── orders.ts
    │   ├── payments.ts
    │   ├── riders.ts
    │   ├── tracking.ts          # fetch() ReadableStream SSE parser + snapshot recovery
    │   ├── support.ts
    │   └── types.ts             # Exact TypeScript mirrors of backend DTOs & enums
    ├── auth/
    │   ├── AuthContext.tsx
    │   ├── ProtectedRoute.tsx
    │   └── RoleGuard.tsx
    ├── components/
    │   ├── ErrorBanner.tsx
    │   ├── LoadingState.tsx
    │   ├── OrderStatusBadge.tsx
    │   └── OrderTimeline.tsx
    ├── layouts/
    │   ├── CustomerLayout.tsx
    │   ├── RestaurantLayout.tsx
    │   ├── RiderLayout.tsx
    │   └── AdminLayout.tsx
    ├── pages/
    │   ├── LoginPage.tsx
    │   ├── RegisterPage.tsx
    │   ├── customer/
    │   ├── restaurant/
    │   ├── rider/
    │   └── admin/
    └── hooks/
        ├── useOrderTracking.ts  # SSE lifecycle + jittered backoff reconnect
        └── useRiderLocation.ts  # 5s GPS update + explicit pause/resume
```

---

## 17. Frontend Vercel Hobby Deployment Configuration

When ready to create and deploy the frontend:

- **Deployment Separation**: Deploy `frontend/` as its **own Vercel Hobby project** (separate from the Spring Boot API container project and separate from the external worker host).
- **Root Directory**: `frontend`
- **Framework Preset**: `Vite`
- **Build Command**: `npm run build`
- **Output Directory**: `dist`
- **Frontend Environment Variables**:
  | Variable | Scope | Example / Value | Notes |
  |---|---|---|---|
  | `VITE_API_BASE_URL` | Build-time (public, **no secrets**) | `https://<api-project>.vercel.app` (or `""` if using Vercel rewrites for `/api/*`) | Never put `JWT_SECRET`, `PAYMENT_WEBHOOK_SECRET`, DB/Redis creds, or `LLM_API_KEY` in `VITE_*` variables — they are embedded into browser JS! |
- **SPA Routing Fallback** (in future `frontend/vercel.json`):
  - Rewrite non-asset routes to `/index.html` so direct refreshes on `/customer/orders/<id>` or `/rider/offers` return `200`.
- **HTTPS & CORS Requirements**:
  - Both frontend and API run over **HTTPS** on Vercel.
  - **Option A (Recommended for Hobby)**: Proxy `/api/:path*` → `https://<api-origin>/api/:path*` via Vercel rewrites (keeps requests same-origin, avoids CORS preflight latency and backend changes). Note: verify Vercel rewrite timeout behavior with SSE streams up to 300s.
  - **Option B**: Direct cross-origin calls (`VITE_API_BASE_URL=https://<api-origin>`) — **requires** adding a `CorsConfigurationSource` bean in backend `SecurityConfig.java` allowing only the exact frontend origin(s), methods (`GET`, `POST`, `OPTIONS`), and headers (`Authorization`, `Content-Type`, `Idempotency-Key`, `X-Request-Id`). Never use `allowedOrigins("*")` with credentials/auth tokens.
- **Production Build Verification** (before pushing):
  - `npx tsc --noEmit` (strict TypeScript check)
  - `npm run build` (verify `dist/` builds cleanly with zero errors)
  - `npm run preview` (smoke-test SPA routes and API error handling locally)

---

## 18. Frontend Smoke-Test Checklist

- [ ] Direct navigation & page refresh on nested routes (`/login`, `/customer/...`, `/rider/...`) return SPA HTML (`200`, not `404`).
- [ ] Unauthenticated visit to protected route redirects to `/login`.
- [ ] Public registration (`POST /api/auth/register`) creates `CUSTOMER` only and lands on Customer layout.
- [ ] Wrong-role access (e.g. `CUSTOMER` visiting `/rider/...` or `/admin/...`) is blocked by `RoleGuard` (and backend still returns `403`).
- [ ] Invalid/expired token triggers `401` handling, clears auth state, and redirects cleanly.
- [ ] Order creation reuses the same `Idempotency-Key` on retry and renders `400` field errors (`messages`) and `409` conflicts (`message`).
- [ ] Payment creation derives amount from backend, shows `PENDING`, and blocks duplicate active payment (`409`).
- [ ] SSE tracking connects via `fetch()` with `Authorization: Bearer`, renders `SNAPSHOT`, updates on `LOCATION_UPDATE` / `STATUS_CHANGE` / `RIDER_ASSIGNED`, survives a forced disconnect/300s close by reconnecting to a fresh `SNAPSHOT`, and stops on `ORDER_TERMINAL`.
- [ ] Rider 5s GPS updates send explicit `available: false` on pause, omit `available` on routine pings, and handle `503` Redis outages gracefully.
- [ ] Rider offer countdown updates cleanly, and `accept`/`reject` handle `409` expiry/capacity conflicts.
- [ ] AI support chat handles `503` (`LLM_ENABLED=false`) and `429` (rate limit) without crashing or exposing secrets.
- [ ] No secrets or `VITE_*` private keys appear anywhere in the built `dist/` bundle.
