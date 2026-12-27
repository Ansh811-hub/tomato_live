# Tomato Live

Asynchronous food-delivery backend and role-based web application built with **Java 21**, **Spring Boot 4.2.1**, **PostgreSQL 18**, **Redis 8**, **React 19**, **Vite 7**, and **TypeScript**.

## Architecture

- **HTTP API (`tomato-live` / default Docker target `runtime`)** — Stateless JWT resource server (`ROLE_CUSTOMER`, `ROLE_RESTAURANT`, `ROLE_RIDER`, `ROLE_ADMIN`), idempotent order creation (`pg_advisory_xact_lock` + `idempotency_records`), optimistic locking (`@Version`), catalog browsing, HMAC-verified payment webhooks, live SSE order tracking (`fetch` + `ReadableStream`), and grounded AI support.
- **Independent Dispatch Worker (Docker target `worker`)** — Runs `DispatchWorkerApplication` without Tomcat/HTTP/SSE. Claims outbox jobs from PostgreSQL using `FOR UPDATE SKIP LOCKED`, finds nearby online/available riders in Redis GEO, creates 30-second offers, expires stale offers, and handles graceful SIGTERM shutdown.
- **Frontend (`frontend/`)** — Monochrome React + Vite + Tailwind CSS v4 + TanStack Query workspace with dedicated routes for Customer, Restaurant, Rider, and Admin.
- **Migrations (`src/main/resources/db/migration/V1`–`V5`)** — Additive PostgreSQL schema migrations (`V5` adds `restaurants` and `menu_items` with idempotent seed data).

## Key API Endpoints

| Area | Endpoint | Access |
|---|---|---|
| Health & Docs | `GET /actuator/health/readiness`, `GET /docs`, `GET /api/openapi.json` | Public |
| Auth | `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/auth/me` | Public / JWT |
| Catalog | `GET /api/restaurants`, `GET /api/restaurants/{id}`, `GET /api/restaurants/{id}/menu` | Public |
| Orders | `POST /api/orders` (`Idempotency-Key`), `GET /api/orders`, `GET /api/orders/{id}`, `POST /api/orders/{id}/status` | Role & ownership checked |
| Tracking | `GET /api/orders/{id}/tracking`, `GET /api/orders/{id}/track` (SSE) | Order participant / ADMIN |
| Riders | `POST /api/riders/{id}/location`, `GET /api/riders/{id}/offers`, `POST /api/riders/{id}/offers/{offerId}/accept\|reject` | `RIDER` (self) |
| Payments | `POST /api/payments` (`Idempotency-Key`), `GET /api/payments/{id}`, `GET /api/payments/by-order/{orderId}` | Role & ownership checked |
| Webhook | `POST /api/payments/webhook` (`X-Signature: t=<ts>,v1=<hmac_sha256>`) | Raw-body HMAC verified |
| Dev Mock Confirm | `POST /api/payments/{id}/mock-complete` | Only when `PAYMENT_MOCK_COMPLETE_ENABLED=true` |
| AI Support | `POST /api/support/chat`, `POST /api/support/ask` | JWT (`503` when `LLM_ENABLED=false`) |
| Admin | `GET /api/admin/metrics`, `GET /api/admin/dispatch/jobs`, `GET /api/admin/riders` | `ADMIN` |
| Eval Actors | `POST /api/eval/actors` | Only when `EVAL_ACTORS_ENABLED=true` |

## Required Environment Variables

| Variable | Required | Default / Notes |
|---|---|---|
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` | Yes | Local compose defaults to `localhost:5433/tomato_live` |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_USERNAME`, `REDIS_PASSWORD`, `REDIS_SSL_ENABLED` | Yes | Local compose defaults to `localhost:6379` (no TLS); Upstash uses `REDIS_USERNAME=default`, `REDIS_SSL_ENABLED=true`, and your rotated token in `REDIS_PASSWORD` |
| `JWT_SECRET` | **Yes (no fallback)** | Base64-encoded 256-bit+ secret |
| `PAYMENT_WEBHOOK_SECRET` | **Yes (no fallback)** | HMAC-SHA256 webhook signing secret |
| `CORS_ALLOWED_ORIGINS` | No | `http://localhost:5173,http://127.0.0.1:5173` |
| `EVAL_ACTORS_ENABLED` | No | `false` (enable only in evaluator/demo mode) |
| `PAYMENT_MOCK_COMPLETE_ENABLED` | No | `false` (enable only in local demo mode) |
| `LLM_ENABLED`, `LLM_API_KEY`, `LLM_API_URL`, `LLM_MODEL` | No | `LLM_ENABLED=false` by default |
| `VITE_API_BASE_URL` | Frontend prod | Leave empty in local dev (Vite proxies `/api` → `localhost:8080`) |

## Local Quickstart

```bash
# 1. Start PostgreSQL 18 and Redis 8
docker compose up -d

# 2. Build API and independent worker images
docker build --target runtime -t tomato-live:local-verify .
docker build --target worker -t tomato-live-worker:local-verify .

# 3. Run API and worker on the compose network (set your own secrets)
docker run -d --name tomato-api --network tomato-live_default -p 8080:8080 \
  -e DB_HOST=postgres -e DB_PORT=5432 -e DB_NAME=tomato_live \
  -e DB_USERNAME=tomato -e DB_PASSWORD=tomato_dev_password \
  -e REDIS_HOST=redis -e REDIS_PORT=6379 \
  -e JWT_SECRET="<base64-256bit-secret>" \
  -e PAYMENT_WEBHOOK_SECRET="<hmac-secret>" \
  -e PAYMENT_MOCK_COMPLETE_ENABLED=true \
  -e EVAL_ACTORS_ENABLED=true \
  tomato-live:local-verify

docker run -d --name tomato-worker --network tomato-live_default \
  -e DB_HOST=postgres -e DB_PORT=5432 -e DB_NAME=tomato_live \
  -e DB_USERNAME=tomato -e DB_PASSWORD=tomato_dev_password \
  -e REDIS_HOST=redis -e REDIS_PORT=6379 \
  -e JWT_SECRET="<base64-256bit-secret>" \
  -e PAYMENT_WEBHOOK_SECRET="<hmac-secret>" \
  tomato-live-worker:local-verify

# 4. Run React frontend
cd frontend
npm install
npm run dev
```

Open:
- Frontend: `http://127.0.0.1:5173`
- API: `http://localhost:8080`
- API Docs: `http://localhost:8080/docs`

## Tests & Verification

```powershell
# Backend full suite (147 tests; DispatchLoadSimulatorTest is opt-in)
.\mvnw.cmd test

# Optional 100-rider / 300-order concurrency simulator
.\mvnw.cmd "-Dsimulator.enabled=true" "-Dtest=DispatchLoadSimulatorTest" test

# Frontend checks
npm --prefix frontend run typecheck
npm --prefix frontend run lint
npm --prefix frontend run test
npm --prefix frontend run build
```

Measured local simulator result (`100` riders, capacity `3`, `300` orders): `accepted=151`, `WAITING_OFFER=149` (still inside 30s offer window when 40 rounds ended at `19.16s`), `errors=0`, `doubleAssigned=0`, `duplicateActiveOffers=0`, `capacityViolations=0`, `unpaidRiderId=null`, `throughput=7.88 orders/sec`, `acceptP50=41ms`, `acceptP95=186ms`.

## Known Limitations

- **Mock payment gateway only** — real PSP integration is not wired; `payment.mock-complete.enabled` defaults to `false`.
- **AI support disabled by default** — returns `503` until `LLM_ENABLED=true` and `LLM_API_KEY` are configured.
- **No cloud deployment performed yet** — verified locally via Docker containers + Vite dev server.
