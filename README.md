# Tomato Live

Asynchronous food-delivery backend and role-based web application built with **Java 21**, **Spring Boot 4.2.1**, **PostgreSQL 18**, **Redis 8**, **React 19**, **Vite 7**, and **TypeScript**.

See [ARCHITECTURE.md](ARCHITECTURE.md) for the system diagram, data model, and engineering trade-offs.

## Feature Status

| Feature | Status | Notes |
|---|---|---|
| JWT Auth & RBAC (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`) | ✅ Complete & tested | Stateless Nimbus HS256 JWT, BCrypt hashing, JSON 401/403 handlers |
| Idempotent Orders & State Machine | ✅ Complete & tested | `pg_advisory_xact_lock`, `@Version` optimistic locking, strict ownership checks |
| Restaurant & Menu Catalog (`V5`) | ✅ Complete & tested | Seeded with 3 open restaurants and 12 menu items |
| Redis GEO Rider Location & Freshness | ✅ Complete & tested | Atomic Lua scripts, 60s offline threshold, optional `available` preservation |
| Async Dispatch Worker & 30s Offers | ✅ Complete & tested | Transactional outbox, `FOR UPDATE SKIP LOCKED`, graceful SIGTERM shutdown |
| Live SSE Tracking & Coordinate Map | ✅ Complete & tested | Authenticated `fetch()` + `ReadableStream`, heartbeat, reconnect & snapshot recovery |
| Payments & HMAC Webhook | ✅ Complete (mock gateway) | Raw-body HMAC-SHA256 verification, replay protection, amount check; no real PSP wired |
| Dev Mock Payment Completion | ✅ Complete (opt-in flag) | `POST /api/payments/{id}/mock-complete`, disabled unless `PAYMENT_MOCK_COMPLETE_ENABLED=true` |
| AI Customer Support (`/chat`, `/ask`) | ⚠️ Needs external key | Grounded tool-calling flow built; returns `503` until `LLM_ENABLED=true` & `LLM_API_KEY` set |
| Admin Metrics, Dispatch & Rider Inspector | ✅ Complete & tested | Real PostgreSQL counts via `/api/admin/*` |
| OpenAPI 3.1 Spec & Docs UI | ✅ Complete & tested | Available at `/docs` and `/api/openapi.json` |
| Cloud Deployment (Render + Neon + Upstash) | 🔧 Configured & DB/Redis verified | Neon `V1`–`V5` applied, Upstash TLS tested, `render.yaml` ready; Vercel frontend pending API URL |

## Environment Setup (`.env.example`)

- Backend template: [.env.example](.env.example) (copy to `.env` for local runs — never commit `.env` or real secrets).
- Frontend template: [frontend/.env.example](frontend/.env.example) (set `VITE_API_BASE_URL` for production; leave empty locally so Vite proxies `/api` → `http://localhost:8080`).

Key variables:
- `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`, `DB_SSL_MODE` (PostgreSQL 18; Neon uses `DB_PORT=5432`, `DB_SSL_MODE=require`, and the unpooled host)
- `REDIS_HOST`, `REDIS_PORT`, `REDIS_USERNAME`, `REDIS_PASSWORD`, `REDIS_SSL_ENABLED` (Upstash uses `REDIS_USERNAME=default`, `REDIS_SSL_ENABLED=true`, `REDIS_CONNECT_TIMEOUT=10s`, `REDIS_TIMEOUT=10s`)
- `JWT_SECRET` (Base64-encoded 256-bit+ key, **no fallback**)
- `PAYMENT_WEBHOOK_SECRET` (strong random string, **no fallback**, dev/test default rejected outside `default` profile)
- `CORS_ALLOWED_ORIGINS` (explicit comma-separated origins, e.g. `https://<app>.vercel.app`)
- `SPRING_PROFILES_ACTIVE` (`prod,render` runs API + single dispatch worker in one 512 MB Render Free container)
- `EVAL_ACTORS_ENABLED=false` / `PAYMENT_MOCK_COMPLETE_ENABLED=false` (production defaults)

## Local Quickstart

```bash
# 1. Start PostgreSQL 18 and Redis 8
docker compose up -d

# 2. Build API and independent worker images
docker build --target runtime -t tomato-live:local-verify .
docker build --target worker -t tomato-live-worker:local-verify .

# 3. Run API and worker on the compose network (supply your own secrets)
docker run -d --name tomato-api --network tomato-live_default -p 8080:8080 \
  -e DB_HOST=postgres -e DB_PORT=5432 -e DB_NAME=tomato_live \
  -e DB_USERNAME=tomato -e DB_PASSWORD=tomato_dev_password \
  -e REDIS_HOST=redis -e REDIS_PORT=6379 \
  -e JWT_SECRET="<base64-256bit-secret>" \
  -e PAYMENT_WEBHOOK_SECRET="<strong-hmac-secret>" \
  -e PAYMENT_MOCK_COMPLETE_ENABLED=true \
  -e EVAL_ACTORS_ENABLED=true \
  tomato-live:local-verify

docker run -d --name tomato-worker --network tomato-live_default \
  -e DB_HOST=postgres -e DB_PORT=5432 -e DB_NAME=tomato_live \
  -e DB_USERNAME=tomato -e DB_PASSWORD=tomato_dev_password \
  -e REDIS_HOST=redis -e REDIS_PORT=6379 \
  -e JWT_SECRET="<base64-256bit-secret>" \
  -e PAYMENT_WEBHOOK_SECRET="<strong-hmac-secret>" \
  tomato-live-worker:local-verify

# 4. Run React frontend
cd frontend
npm install
npm run dev
```

Local URLs:
- Frontend: `http://127.0.0.1:5173`
- API: `http://localhost:8080`
- Health: `http://localhost:8080/actuator/health/readiness`
- API Docs: `http://localhost:8080/docs`

## Test Logins & Actor Provisioning

No hardcoded privileged production passwords are stored in this repository.

- **Customer:** Register any new account at `/register` (`POST /api/auth/register` always assigns `CUSTOMER`).
- **Restaurant / Rider / Customer (demo & evaluator mode):** Start the API with `EVAL_ACTORS_ENABLED=true` and call:
  ```bash
  curl -X POST http://localhost:8080/api/eval/actors \
    -H "Content-Type: application/json" \
    -d '{"riders":2,"restaurants":1,"customers":1,"rider_capacity":2,"near":{"lat":28.6279,"lng":77.3649}}'
  ```
  Returns generated user IDs, emails, roles, coordinates, and ready-to-use Bearer JWT tokens.
- **Admin:** Provisioned directly via database role assignment (`UPDATE users SET role = 'ADMIN' WHERE email = '...';`). Public registration rejects/ignores client-supplied roles.

## Tests & Verification

```powershell
# Full backend suite (149 tests; DispatchLoadSimulatorTest is opt-in)
.\mvnw.cmd clean test

# Optional 100-rider / 300-order concurrency simulator
.\mvnw.cmd "-Dsimulator.enabled=true" "-Dtest=DispatchLoadSimulatorTest" test

# Frontend checks
npm --prefix frontend run typecheck
npm --prefix frontend run lint
npm --prefix frontend run test
npm --prefix frontend run build
```

Latest verified results:
- Backend: **149 run, 0 failures, 0 errors, 1 skipped** (`DispatchLoadSimulatorTest` opt-in).
- Simulator (`100` riders, capacity `3`, `300` orders): `accepted=151`, `WAITING_OFFER=149` (within 30s offer window when 40 rounds ended at `19.16s`), `errors=0`, `doubleAssigned=0`, `duplicateActiveOffers=0`, `capacityViolations=0`, `unpaidRiderId=null`, `throughput=7.88 orders/sec`, `acceptP50=41ms`, `acceptP95=186ms`.
- Frontend: `typecheck` 0 errors, `lint` 0 errors, `vitest` **19/19 passed**, `vite build` succeeded.

## AI Usage Log

This project was developed with AI-assisted pair programming (Antigravity / Gemini) under human architectural direction and review:

| Area | How AI Was Used | Verification Performed |
|---|---|---|
| Architecture & Milestones (M1–M7) | Drafted plans for JWT auth, order hardening, Redis GEO Lua scripts, transactional outbox dispatch, SSE tracking, HMAC webhooks, and AI support tools | Reviewed decisions manually; approved before implementing each milestone |
| Backend Implementation | Generated controllers, services, repositories, DTOs, `V1`–`V5` SQL migrations, OpenAPI controller, and resilient Redis Pub/Sub listener recovery | Verified via `.\mvnw.cmd clean test` (149 tests), live PostgreSQL 18 + Redis 8 integration tests, and concurrency simulator |
| Frontend (`frontend/`) | Scaffolded React + Vite + Tailwind CSS v4 monochrome workspace and implemented Customer, Restaurant, Rider, and Admin workflows | Verified via `tsc`, `eslint`, `vitest` (19/19), `vite build`, and live browser E2E walkthrough |
| Cloud Config & Debugging | Prepared `Dockerfile` multi-target setup, `render.yaml`, `application-render.yml`, Upstash TLS config (`REDIS_USERNAME`), and caught the Render `3s` Redis listener startup timeout | Verified live TLS connection to Upstash, `V1`–`V5` schema + `JPA_DDL_AUTO=validate` on Neon, and Docker builds for both `runtime` and `worker` targets |
| Security & Secrets | Audited `.gitignore`, diffs, and staged files before every commit | Confirmed zero `.env`, `.env.local`, `.neon`, or credentials committed |

All generated code, test outputs, migrations, and deployment configurations were inspected against real runtime execution (local Docker, Neon PostgreSQL, Upstash Redis, and browser tests).
