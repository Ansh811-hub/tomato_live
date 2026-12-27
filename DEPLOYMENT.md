# Tomato Live — Deployment & Operations Guide

## 1. Local Development Setup

Local development uses Docker Compose (`compose.yaml`) for PostgreSQL 18 (`localhost:5433`) and Redis 8 (`localhost:6379`).

```powershell
# Start local PostgreSQL and Redis (never use `down -v`)
docker compose up -d

# Required JWT secret (Base64-encoded >= 32 bytes)
$env:JWT_SECRET = [Convert]::ToBase64String((1..32 | ForEach-Object { Get-Random -Maximum 256 }))

# Start the HTTP API (worker polling is disabled)
.\mvnw.cmd spring-boot:run

# In a separate terminal, start the independent dispatch & cleanup worker
.\mvnw.cmd spring-boot:run -Dspring-boot.run.main-class=com.tomato.tomato_live.worker.DispatchWorkerApplication
```

## 2. Database Migrations

Versioned, additive, idempotent SQL migrations live in `src/main/resources/db/migration/`:
1. `V1__baseline_schema.sql` — `users`, `orders`, `idempotency_records`.
2. `V2__order_version_and_m4_dispatch.sql` — `orders.version`, pickup coordinates, `rider_profiles` (with `chk_rider_profiles_capacity`), `dispatch_jobs`, `rider_offers` (with partial unique indexes `uk_rider_offers_one_pending_per_order` and `uk_rider_offers_one_accepted_per_order`).
3. `V3__m5_tracking_m6_payments_m7_support.sql` — `orders.delivery_latitude`, `orders.delivery_longitude`, `orders.payment_status`, `payments`, `payment_webhook_events`, `support_conversations`, `support_messages`.

Apply against PostgreSQL in order (safe to re-run, preserves all existing rows):
```powershell
Get-Content src\main\resources\db\migration\V1__baseline_schema.sql | docker exec -i tomato-postgres psql -U tomato -d tomato_live -v ON_ERROR_STOP=1
Get-Content src\main\resources\db\migration\V2__order_version_and_m4_dispatch.sql | docker exec -i tomato-postgres psql -U tomato -d tomato_live -v ON_ERROR_STOP=1
Get-Content src\main\resources\db\migration\V3__m5_tracking_m6_payments_m7_support.sql | docker exec -i tomato-postgres psql -U tomato -d tomato_live -v ON_ERROR_STOP=1
```

In production, set `JPA_DDL_AUTO=validate` and apply migrations before rolling out new container versions.

## 3. Production Docker Build & Run

```powershell
# Build HTTP API image (default target: runtime)
docker build -t tomato-live:latest .

# Build Independent Worker image (dedicated target: worker; reuses compiled artifact)
docker build --target worker -t tomato-live-worker:latest .

# Run HTTP API container
docker run --rm -p 8080:8080 `
  -e JWT_SECRET="<base64-256bit-secret>" `
  -e DATABASE_URL="jdbc:postgresql://<host>:5432/<db>?sslmode=require" `
  -e DB_USERNAME="<user>" -e DB_PASSWORD="<pass>" `
  -e REDIS_HOST="<redis-host>" -e REDIS_PORT="6379" -e REDIS_PASSWORD="<pass>" -e REDIS_SSL_ENABLED="true" `
  -e PAYMENT_WEBHOOK_SECRET="<prod-webhook-secret>" `
  tomato-live:latest

# Run Independent Worker container (no HTTP port, graceful SIGTERM shutdown)
docker run --rm `
  -e JWT_SECRET="<base64-256bit-secret>" `
  -e DATABASE_URL="jdbc:postgresql://<host>:5432/<db>?sslmode=require" `
  -e DB_USERNAME="<user>" -e DB_PASSWORD="<pass>" `
  -e REDIS_HOST="<redis-host>" -e REDIS_PORT="6379" -e REDIS_PASSWORD="<pass>" -e REDIS_SSL_ENABLED="true" `
  -e PAYMENT_WEBHOOK_SECRET="<prod-webhook-secret>" `
  tomato-live-worker:latest
```

## 4. Vercel Deployment Architecture

Verified against official Vercel Container Runtime / Services / Daemons documentation:
- **HTTP API (`Dockerfile`)**: Deployed via Vercel Container Runtime (Fluid compute). Auto-scales on incoming HTTP traffic and scales to zero when idle. SSE streams (`GET /api/orders/{id}/track`) use bounded `sse-timeout-ms` (`300s`) and fresh snapshots on reconnect so clients seamlessly recover across instance recycles.
- **Dispatch & Cleanup Worker**: Deployed as a **Vercel Daemon** (continuous OCI container with no inbound HTTP traffic, fixed replica count per region, auto-restart on crash) running `DispatchWorkerApplication` with `WebApplicationType.NONE` and `dispatch.worker.enabled=true`. Handles dispatch outbox polling, 30s offer expiry, and bounded stale-rider Redis eviction.
- **External Managed Services**:
  - **PostgreSQL 16/18** (TLS `sslmode=require` mandatory in prod).
  - **Redis 7/8** (TLS `REDIS_SSL_ENABLED=true`, `maxmemory-policy noeviction` recommended so live GEO/last_seen keys are never randomly evicted).
- **Note**: No `@Scheduled` tasks run inside the HTTP API. All mutable state lives in PostgreSQL or Redis.

## 5. Environment Variable Reference

| Variable | Default (Local Dev) | Required in Prod | Description |
|---|---|---|---|
| `JWT_SECRET` | *(none)* | Yes | Base64-encoded HMAC-SHA256 key (`>= 32` decoded bytes) |
| `JWT_ISSUER` | `tomato-live` | Recommended | JWT `iss` claim |
| `JWT_EXPIRATION_SECONDS` | `3600` | Optional | Access token TTL in seconds |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5433/tomato_live?sslmode=prefer` | Yes | Full JDBC URL (use `sslmode=require` in prod) |
| `DB_USERNAME` / `DB_PASSWORD` | `tomato` / `tomato_dev_password` | Yes | Managed PostgreSQL credentials |
| `JPA_DDL_AUTO` | `update` (`validate` in Dockerfile) | Yes (`validate`) | Hibernate schema mode |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Yes | Managed Redis endpoint |
| `REDIS_PASSWORD` | `""` | Yes | Managed Redis password |
| `REDIS_SSL_ENABLED` | `false` | Yes (`true`) | Enable TLS for Redis |
| `PAYMENT_WEBHOOK_SECRET` | `whsec_aiopen_r2_test` | Yes | HMAC-SHA256 webhook signing secret |
| `PAYMENT_WEBHOOK_TOLERANCE_SECONDS` | `300` | Optional | Max webhook timestamp skew (replay protection) |
| `LLM_ENABLED` | `false` | Optional | Enable OpenAI-compatible AI support |
| `LLM_API_URL` | `https://api.openai.com/v1/chat/completions` | Optional | OpenAI-compatible endpoint |
| `LLM_API_KEY` | `""` | If `LLM_ENABLED=true` | Provider API key |
| `LLM_MODEL` | `gpt-4o-mini` | Optional | Model identifier |
| `DISPATCH_WORKER_ENABLED` | `false` | Worker only (`true`) | Opt-in polling loop |
| `DISPATCH_DEFAULT_RIDER_CAPACITY` | `2` | Optional | Default max concurrent orders per rider |
| `DISPATCH_OFFER_TTL_SECONDS` | `30` | Optional | Rider offer expiration |

## 6. Health Checks, Observability & Rollback

- Liveness probe: `GET /actuator/health/liveness`
- Readiness probe: `GET /actuator/health/readiness` (verifies PostgreSQL and Redis)
- Correlation ID: every request receives/echoes `X-Request-Id` and injects `requestId` into MDC structured logs.
- Metrics: `GET /actuator/metrics` (authenticated — never publicly exposed).
- **Rollback**: Re-deploy the previous immutable container tag from Vercel Container Registry. Because all SQL migrations are additive (`IF NOT EXISTS`, nullable columns or safe defaults), rolling back the API or worker image never breaks existing rows.
