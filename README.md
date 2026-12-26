# Tomato Live

A full-stack food delivery order dispatch and live tracking platform designed for high-concurrency city-scale delivery workflows (~50,000 orders/day).

- **Live Deployment:** https://tomato-live-bille.duckdns.org
- **OpenAPI / Swagger UI:** https://tomato-live-bille.duckdns.org/docs
- **Architecture Documentation:** [ARCHITECTURE.md](./ARCHITECTURE.md)
- **Backend Module Docs:** [tomato-live/README.md](./tomato-live/README.md) | [tomato-live/ARCHITECTURE.md](./tomato-live/ARCHITECTURE.md)

---

## 1. Project Overview & Problem Statement

Tomato Live solves real-time food delivery dispatch and tracking under concurrency:

- Restaurants mark orders `READY` for pickup, triggering **asynchronous** nearby-rider dispatch (never inside the HTTP request thread).
- Riders ping GPS locations every ~5 seconds (or select a shared demo area on the Rider Dashboard) and go offline after 60 seconds of silence (or immediately on explicit offline action).
- **Zero double assignment:** No order can be assigned to two riders simultaneously.
- **Strict capacity enforcement:** No rider can exceed their configured carrying capacity (`active_order_count <= capacity`).
- **Real-time tracking & ETA:** Customers subscribe to their order via Server-Sent Events (SSE) to receive live rider coordinates, status changes, and dynamic ETA estimates on an interactive Leaflet / OpenStreetMap map.
- **Signed, idempotent payments:** Orders cannot be accepted by restaurants until a verified HMAC-SHA256 payment webhook marks payment as `SUCCEEDED`.
- **Grounded AI support:** Support queries retrieve real database state via tool methods and never invent order statuses or ETAs.

---

## 2. Technology Stack

| Layer | Technologies (verified from `pom.xml`, `package.json`, `docker-compose.yml`) |
|---|---|
| **Backend** | Java 21, Spring Boot 3.5.14, Maven Wrapper (`mvnw` / `mvnw.cmd`), Spring Security, JWT (`jjwt` 0.12.6), Spring Data JPA / Hibernate, Bean Validation, Spring Actuator, Springdoc OpenAPI 2.8.6 (`/docs`), Lombok |
| **Data & Messaging** | PostgreSQL 16 (`postgres:16-alpine`), Redis 7 GEO (`redis:7-alpine`), Apache Kafka 3.9.0 (`apache/kafka:3.9.0`, KRaft mode) |
| **Frontend** | Next.js 15.5.31 (App Router), React 19.1.0, TypeScript 5.8.3, Tailwind CSS 4.1.6, TanStack React Query 5.76.0, React Hook Form + Zod, Leaflet 1.9.4 (OpenStreetMap tiles), Framer Motion, Lucide React, Sonner |
| **Infrastructure** | Docker, Docker Compose, Nginx reverse proxy with HTTPS ([deploy/https/](./deploy/https/)) |
| **Testing** | JUnit 5, Spring Boot Test / MockMvc, H2 in-memory DB (test profile), `TestLocationStoreConfig` in-memory location store, TypeScript `tsc --noEmit`, Next.js production build |

---

## 3. Main Features & Supported User Roles

The normal user-facing application enforces **three roles**:

| Role | Dashboard / Primary Pages | Key Capabilities |
|---|---|---|
| **CUSTOMER** | `/`, `/restaurants`, `/restaurants/[id]`, `/cart`, `/orders`, `/orders/[id]`, `/profile` | Browse restaurants, add items to cart, place idempotent orders, complete test payment (when enabled), view order history (`GET /api/orders`), live SSE tracking & map, cancel in `PLACED`/`ACCEPTED`, ask grounded Tomato AI Assistant |
| **RESTAURANT** | `/restaurant`, `/orders/[id]`, `/profile` | View incoming & historical orders (`GET /api/orders`, auto-polling every 5s), accept paid orders (`ACCEPTED`), mark `READY` to trigger async dispatch, cancel orders, view order tracking |
| **RIDER** | `/rider`, `/orders/[id]`, `/profile` | Select shared area location (`CITY_LOCATIONS`: Indiranagar, Koramangala, Whitefield, Marathahalli, HSR Layout, MG Road, Bandra West) or use live browser GPS, send 5s location updates, go Online/Offline immediately, toggle Available/Busy, inspect enriched pending offers with live countdown, accept/reject offers, mark `PICKED_UP` and `DELIVERED` |

> **Note on `ADMIN`:** The Admin dashboard UI (`/admin`) and public Admin registration have been removed. `Role.ADMIN` remains internally in backend Java code solely for internal operations (such as `PATCH /api/riders/{id}/capacity`) and automated integration tests. Public registration with `"role": "ADMIN"` is rejected with `403 ADMIN_REGISTRATION_FORBIDDEN`.

---

## 4. Repository Layout

```text
tomato-live/
├── README.md                 # Root overview & setup guide (this file)
├── ARCHITECTURE.md           # System design, flows, DB schema & scaling notes
├── deploy/https/             # Nginx reverse proxy configs & Certbot helper scripts
├── frontend/                 # Next.js 15 App Router frontend + HttpOnly cookie BFF
│   ├── .env.example          # Frontend environment template
│   └── src/
│       ├── app/              # Pages & BFF routes (/api/auth/*, /api/backend/*, /api/dev/*)
│       ├── components/       # UI, layout, RoleGuard, LiveMap, AI widget
│       ├── hooks/            # React Query hooks
│       └── lib/              # api.ts, server-env.ts, catalog.ts, types.ts, utils.ts
└── tomato-live/              # Spring Boot 3.5.14 modular monolith backend
    ├── .env.example          # Backend environment template
    ├── docker-compose.yml    # PostgreSQL, Redis, Kafka, and Spring Boot app
    ├── Dockerfile
    ├── pom.xml
    ├── scripts/simulate.py   # Load simulation script (exists; not executed here)
    └── src/
        ├── main/java/com/tomato/live/
        │   ├── config/       # AppProperties, KafkaConfig, OpenApiConfig, PostgresConstraintsInitializer, WebConfig
        │   ├── security/     # SecurityConfig, JwtService, JwtAuthenticationFilter, RateLimitFilter
        │   ├── common/       # BaseEntity, ApiException, GlobalExceptionHandler, GeoUtils
        │   ├── user/         # AuthController/Service, EvalController/Service, User, Role
        │   ├── restaurant/   # RestaurantController/Service/Entity
        │   ├── rider/        # RiderController/Service/Entity
        │   ├── order/        # OrderController/Service/StateMachine/Entity/History
        │   ├── location/     # LocationController, RiderLocationService, RedisLocationStore, OfflineRiderCleanupJob
        │   ├── dispatch/     # DispatchService, DispatchProducer/Consumer, OfferController/AliasController, OfferTimeoutScheduler
        │   ├── tracking/     # TrackingController, SseTrackingService, EtaService
        │   ├── payment/      # PaymentWebhookController, PaymentService, HmacSignatureVerifier, PaymentEvent
        │   └── support/      # SupportController, SupportService, SupportToolService
        └── test/java/com/tomato/live/
```

---

## 5. Local Setup & Service Startup

### Prerequisites

- Java 21 (JDK)
- Node.js 20+ and npm
- Docker Desktop (or Docker Engine with Compose v2)

### A. Start Database, Redis, Kafka (and optionally the Backend)

Copy the backend environment template (do not commit real secrets):

```bash
cd tomato-live
cp .env.example .env
# Edit .env with your own local values for DB_PASSWORD, JWT_SECRET, PAYMENT_WEBHOOK_SECRET
```

**Option 1 — Full backend stack in Docker Compose:**

```bash
cd tomato-live
docker compose up -d --build
```

**Option 2 — Only infrastructure in Docker, backend run locally via Maven:**

```bash
cd tomato-live
docker compose up -d postgres redis kafka
# Windows PowerShell
.\mvnw.cmd spring-boot:run
# Linux / macOS
./mvnw spring-boot:run
```

> **Kafka listener note:** In [tomato-live/docker-compose.yml](./tomato-live/docker-compose.yml), Kafka advertises `PLAINTEXT://kafka:9092` for container-to-container networking inside Docker. When running Spring Boot **on the host** outside Docker, ensure `kafka` resolves or adjust `KAFKA_ADVERTISED_LISTENERS` / set `DISPATCH_KAFKA_ENABLED=false` (which uses the bounded in-process async dispatch executor fallback).

Verify health and docs:

- Health: `http://localhost:8080/actuator/health`
- Swagger UI: `http://localhost:8080/docs`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

### B. Start the Frontend

```bash
cd frontend
cp .env.example .env.local
# Ensure API_BASE_URL points directly to Spring Boot (http://127.0.0.1:8080)
npm install
npm run dev
```

Open `http://localhost:3000`.

---

## 6. Environment Configuration

Reference templates:
- Backend: [tomato-live/.env.example](./tomato-live/.env.example)
- Frontend: [frontend/.env.example](./frontend/.env.example)

### Backend Variables (selected from `.env.example` and `application.properties`)

| Variable | Purpose | Default / Source |
|---|---|---|
| `SERVER_PORT` | HTTP server port | `8080` |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL JDBC connection | See `.env.example` |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis GEO connection | `localhost`, `6379`, empty |
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka broker address | `localhost:9092` (`kafka:9092` in Compose) |
| `DISPATCH_KAFKA_ENABLED` | Enable Kafka dispatch listener/producer | `true` |
| `JWT_SECRET` | HMAC signing key for JWTs (32+ bytes) | Set securely in production |
| `JWT_EXPIRATION_SECONDS` | JWT lifetime in seconds | `86400` |
| `PAYMENT_WEBHOOK_SECRET` | Secret for `X-Signature` HMAC-SHA256 | Set securely in environment |
| `PAYMENT_WEBHOOK_TOLERANCE_SECONDS` | Anti-replay timestamp window | `300` |
| `EVAL_ENABLED` | Enables `POST /api/eval/actors` | `false` in `application.properties` (`true` in Compose/`.env.example`) |
| `DISPATCH_SEARCH_RADII_KM` | Progressive search radii | `2.0,5.0,10.0` |
| `DISPATCH_RADIUS_KM` / `DISPATCH_MAX_RADIUS_KM` | Default / max search radius (km) | `5.0` / `10.0` (`application.properties`) |
| `DISPATCH_BATCH_RADIUS_KM` | Route-batching drop proximity (km) | `2.0` |
| `DISPATCH_OFFER_TIMEOUT_SECONDS` | Rider offer acceptance window | `30` |
| `LOCATION_OFFLINE_THRESHOLD_SECONDS` | Silence before rider goes offline | `60` |
| `LOCATION_MAX_REALISTIC_SPEED_KMH` | Suspicious GPS jump warning threshold | `160.0` |
| `ETA_AVG_SPEED_KMH` / `ETA_ROAD_MULTIPLIER` | Approximate ETA model parameters | `24.0` / `1.3` |
| `RATE_LIMIT_ENABLED` / `RATE_LIMIT_PER_MINUTE` | In-memory request rate limiting | `true` / `6000` |
| `LLM_API_URL`, `LLM_API_KEY`, `LLM_MODEL` | Optional LLM for `/api/support/ask` (rule-based fallback when empty) | empty / empty / `gpt-4o-mini` |

### Frontend Variables (from `frontend/.env.example`)

| Variable | Purpose |
|---|---|
| `API_BASE_URL` | **Server-only** Spring Boot URL called by Next.js API routes (`/api/auth/*`, `/api/backend/*`, `/api/dev/*`). On EC2 behind Nginx, **must** be `http://127.0.0.1:8080` — never the public domain, which would cause an infinite `/api/auth/*` loop. |
| `NEXT_PUBLIC_API_BASE_URL` | Public site/API origin reference. |
| `COOKIE_SECURE` | Optional override (`true` / `false`). By default, `isSecureRequest()` matches the incoming request protocol (`x-forwarded-proto` or URL scheme). |
| `ENABLE_MOCK_PAYMENT` | Enables server-side dev/demo mock payment webhook relay at `POST /api/dev/confirm-payment`. |
| `PAYMENT_WEBHOOK_SECRET` | **Server-only** secret matching backend webhook verification for `POST /api/dev/confirm-payment` (never exposed to browser JS). |

---

## 7. Build & Test Commands

### Backend

```bash
cd tomato-live
# Windows PowerShell
.\mvnw.cmd test
.\mvnw.cmd -o test   # offline when Maven cache is populated
.\mvnw.cmd package -DskipTests
```

```bash
# Linux / macOS
./mvnw test
./mvnw package -DskipTests
```

### Frontend

```bash
cd frontend
npm run typecheck   # tsc --noEmit
npm run build       # next build
npm run start       # next start --port 3000
```

> Note: `package.json` defines `"lint": "eslint ."`, but `eslint` is not currently installed in `devDependencies`.

---

## 8. API Endpoints (Verified from Controllers)

### Backend Spring Boot REST API (`/api/...`)

| Domain | Method & Path | Auth / Role | Purpose |
|---|---|---|---|
| **Auth** | `POST /api/auth/register` | Public | Register `CUSTOMER`, `RESTAURANT`, or `RIDER` (`ADMIN` forbidden with `403`) |
| **Auth** | `POST /api/auth/login` | Public | Authenticate and return JWT + user profile |
| **Auth** | `GET /api/auth/me` | Authenticated | Return current user profile (`userId`, `actorId`, `name`, `email`, `role`) |
| **Eval** | `POST /api/eval/actors` | Flag-gated (`EVAL_ENABLED=true`) | Create test riders, restaurants, and customers with tokens |
| **Restaurants** | `POST /api/restaurants` | `RESTAURANT` (or `ADMIN`) | Create restaurant with validated coordinates |
| **Restaurants** | `GET /api/restaurants` | Authenticated | List restaurants |
| **Restaurants** | `GET /api/restaurants/{id}` | Authenticated | Get restaurant by ID |
| **Orders** | `POST /api/orders` | `CUSTOMER` (or `ADMIN`) | Idempotent order creation (requires `Idempotency-Key` header) |
| **Orders** | `GET /api/orders` | Authenticated | List orders strictly scoped to caller (`CUSTOMER` own, `RESTAURANT` own, `RIDER` assigned, `ADMIN` top 100) |
| **Orders** | `GET /api/orders/{id}` | Owner / Assigned / `ADMIN` | Get full order details (`id`, `status`, `total`, items, timestamps) |
| **Orders** | `GET /api/orders/{id}/status` | Owner / Assigned / `ADMIN` | Get compact status & dispatch diagnostics |
| **Orders** | `GET /api/orders/{id}/history` | Owner / Assigned / `ADMIN` | Get persisted status transition history |
| **Orders** | `POST /api/orders/{id}/status` | Role- & owner-checked | Execute legal order state transition |
| **Orders** | `POST /api/orders/{id}/ready` | Owning `RESTAURANT` (or `ADMIN`) | Alias to transition `ACCEPTED` → `READY` |
| **Riders** | `GET /api/riders/{id}` | Matching `RIDER` (or `ADMIN`) | Get rider profile, online/available status, load, capacity |
| **Riders** | `PATCH /api/riders/{id}/availability` | Matching `RIDER` (or `ADMIN`) | Toggle rider Available / Busy |
| **Riders** | `PATCH /api/riders/{id}/capacity` | `ADMIN` only | Update carrying capacity (cannot drop below active load) |
| **Location** | `POST /api/riders/{id}/location` | Matching `RIDER` (or `ADMIN`) | Ingest GPS/area ping; rejects out-of-order & invalid coords |
| **Location** | `GET /api/riders/{id}/location` | Matching `RIDER` (or `ADMIN`) | Get rider's current online location |
| **Location** | `DELETE /api/riders/{id}/location` | Matching `RIDER` (or `ADMIN`) | Immediately mark rider offline and remove from Redis GEO |
| **Offers** | `GET /api/riders/{id}/offers` | Matching `RIDER` (or `ADMIN`) | List active pending offers (enriched with restaurant, pickup/drop, ETA, total) |
| **Offers** | `POST /api/riders/{id}/offers/{offerId}/accept` | Matching `RIDER` (or `ADMIN`) | Atomically accept pending offer (race-safe) |
| **Offers** | `POST /api/riders/{id}/offers/{offerId}/reject` | Matching `RIDER` (or `ADMIN`) | Reject offer and trigger reassignment `AFTER_COMMIT` |
| **Offers Alias** | `POST /api/offers/{offerId}/accept` | Authenticated `RIDER` | Alias delegating to `DispatchService.acceptOffer` |
| **Offers Alias** | `POST /api/offers/{offerId}/reject` | Authenticated `RIDER` | Alias delegating to `DispatchService.rejectOffer` |
| **Tracking** | `GET /api/orders/{id}/track` | Owner / Assigned / `ADMIN` | Server-Sent Events (`text/event-stream`) live tracking & ETA |
| **Payments** | `POST /api/payments/webhook` | Public + `X-Signature` HMAC | Verify `t=<unix>,v1=<hex HMAC-SHA256>` raw body, validate amount & process idempotently |
| **Support** | `POST /api/support/ask` | Owner / Assigned / `ADMIN` (for existing orders) | Grounded answers & delay reason classification |
| **Docs & Ops** | `GET /docs`, `GET /v3/api-docs`, `GET /actuator/health`, `GET /actuator/info` | Public | OpenAPI docs & health probes |

### Next.js BFF API Routes (`frontend/src/app/api/`)

| Method & Path | Purpose |
|---|---|
| `POST /api/auth/login` | Calls backend `/api/auth/login` and stores JWT in an `HttpOnly`, `SameSite=Lax` cookie (`tomato_token`) |
| `POST /api/auth/register` | Calls backend `/api/auth/register` and sets `tomato_token` cookie |
| `POST /api/auth/logout` | Clears `tomato_token` cookie |
| `GET /api/auth/session` | Validates cookie against backend `/api/auth/me` and returns `{ authenticated, user }` |
| `GET/POST/PUT/PATCH/DELETE /api/backend/[...path]` | Proxies requests to backend `/api/...` with `Authorization: Bearer <token>`, forwards `Idempotency-Key`, streams SSE, and breaks self-proxy loops |
| `POST /api/dev/confirm-payment` | Server-side HMAC-signed test payment webhook relay (controlled by `ENABLE_MOCK_PAYMENT`) |

---

## 9. Authentication & Role-Based Access

- **Password storage:** BCrypt (`BCryptPasswordEncoder`).
- **Session transport (Web UI):** JWT stored in an `HttpOnly`, `SameSite=Lax` cookie (`tomato_token`) set by Next.js BFF routes; `Secure` flag automatically follows HTTPS (`x-forwarded-proto` / URL protocol).
- **Direct API access:** `Authorization: Bearer <jwt>` header (and `?token=<jwt>` query parameter exclusively on `*/track` for native `EventSource` clients).
- **Defense in depth:**
  - Frontend `middleware.ts` blocks `/admin*`, redirects legacy `/restaurant/dashboard` and `/rider/dashboard`, sets `Cache-Control: no-store, must-revalidate` on private pages, and redirects unauthenticated users from `/restaurant`, `/rider`, `/profile`.
  - `RoleGuard` and `resolveSafeNextPath()` enforce role-specific routing and reject cross-role `?next=` redirects.
  - Backend `SecurityConfig`, `OrderService.authorizeOrderActor` / `authorizeOrderRead`, `RiderService.verifyRiderAccess`, and `DispatchService` enforce `401` / `403` independently of the UI.
- **Note on multi-role browser testing:** Because `tomato_token` is a single browser-wide `HttpOnly` cookie, test Customer, Restaurant, and Rider simultaneously using separate browser profiles or incognito windows.

---

## 10. Test Results (Actual vs Existing)

### Executed and Passed in This Session

| Suite | File | Tests Run | Result |
|---|---|---:|---|
| Unit | `tomato-live/src/test/java/com/tomato/live/common/GeoUtilsTest.java` | 2 | **PASS** (2/2) |
| Unit | `tomato-live/src/test/java/com/tomato/live/order/OrderStateMachineTest.java` | 3 | **PASS** (3/3) |
| Unit | `tomato-live/src/test/java/com/tomato/live/payment/HmacSignatureVerifierTest.java` | 5 | **PASS** (5/5) |
| Unit | `tomato-live/src/test/java/com/tomato/live/tracking/EtaServiceTest.java` | 2 | **PASS** (2/2) |
| Context | `tomato-live/src/test/java/com/tomato/live/TomatoLiveApplicationTests.java` | 1 | **PASS** (1/1) |
| Integration | `tomato-live/src/test/java/com/tomato/live/TomatoLiveIntegrationTest.java` | 13 | **PASS** (13/13) |
| Integration | `tomato-live/src/test/java/com/tomato/live/DispatchEdgeCasesIntegrationTest.java` | 7 | **PASS** (7/7) |
| **Backend Total** | | **33** | **33 Passed, 0 Failed** |

- `DispatchEdgeCasesIntegrationTest` includes the `indiranagarKoramangalaOfflineMatchingAndGoOfflineReassigns` test verifying Rider A (Indiranagar, online) gets the first offer with enriched fields, Rider C (Indiranagar, offline) is excluded, Rider A going offline rejects acceptance (`409 RIDER_UNAVAILABLE`), and dispatch reassigns to Rider B (Koramangala) through delivery and capacity release.
- **Frontend `npm run typecheck` (`tsc --noEmit`):** **PASS** (exit code `0`).
- **Frontend `npm run build` (`next build`):** **PASS** (exit code `0`, all 14 static/dynamic routes and middleware compiled).
- **Live read-only probes (`https://tomato-live-bille.duckdns.org`, commit `8087f35` deployed):**
  - Backend health (`https://tomato-live-bille.duckdns.org/actuator/health`): HTTP `200` with `{"status":"UP"}`.
  - Frontend (`https://tomato-live-bille.duckdns.org`): HTTP `200`.
  - Production build & container deployment: frontend production build succeeded; backend Docker image built and application container started on EC2.
  - Session & auth checks: `/api/auth/session` returned `{"authenticated":false,"user":null}`; unauthenticated `/api/orders` and `/api/backend/orders` returned `401`.

### Files Present But NOT Executed in This Session

- `tomato-live/scripts/simulate.py` (Python load simulator) — exists in the repository; **not executed** in this session.
- `npm run lint` — script exists in `frontend/package.json`, **not executed** because `eslint` is not installed in `devDependencies`.
- **Complete live customer-to-delivery workflow on EC2:** **Not yet tested end-to-end** against `https://tomato-live-bille.duckdns.org` with live Customer, Restaurant, and Rider accounts (the end-to-end workflow *was* tested and passed in isolated Maven/MockMvc integration tests against H2 + `InMemoryLocationStore`).

---

## 11. Demo Login Instructions

No hardcoded default passwords or pre-seeded demo credentials are published in this repository.

- **Via the UI:** Open `/register`, choose **Customer**, **Restaurant**, or **Rider**, and create your own account.
- **Automated integration tests:** Tests dynamically provision isolated users via `POST /api/auth/register` and `POST /api/eval/actors` (gated by `EVAL_ENABLED=true`).
- **Recommended multi-role test:** Use separate browser windows/profiles (or incognito) for Customer, Restaurant, and Rider, select the same area (e.g., `Indiranagar, Bengaluru`) on the Rider Dashboard, and click **Go Online**.

---

## 12. Feature Status

| Feature | Status | Notes |
|---|---|---|
| JWT Auth & BCrypt (3 UI roles) | **Implemented & Tested** | `CUSTOMER`, `RESTAURANT`, `RIDER`; `ADMIN` blocked from public signup & removed from UI |
| Idempotent Order Creation & State Machine | **Implemented & Tested** | `Idempotency-Key`, request hash check, legal transitions, history persisted |
| Role-Scoped Order Listing (`GET /api/orders`) | **Implemented & Tested (Deployed in `8087f35`)** | Verified in integration tests; live authenticated UI flow not yet tested end-to-end |
| Schema Auto-Repair for `orders.dispatch_attempts` | **Implemented & Deployed in `8087f35`** | Startup migration runs automatically on backend container boot; live PostgreSQL order placement not yet tested end-to-end |
| Redis GEO Location & 60s Offline Sweep | **Implemented (Redis code exists; tests use `InMemoryLocationStore`)** | Live Redis GEO verified separately on deployment; `DELETE /api/riders/{id}/location` added |
| Async Kafka Dispatch + DLQ + Timeout Sweep | **Implemented (Tests use async fallback; Kafka broker not run in Maven tests)** | `AFTER_COMMIT` events + retry + DLQ configured in `KafkaConfig` |
| Shared Area Selector & Rich Rider Offers | **Implemented & Tested** | `CITY_LOCATIONS` reused; enriched offer DTOs verified in tests |
| Concurrency-Safe Acceptance & Capacity Bounds | **Implemented & Tested** | Pessimistic locks (`Order -> Rider -> Offer`) + PostgreSQL partial unique indexes |
| SSE Live Tracking & Approximate ETA | **Implemented & Tested** | OpenStreetMap/Leaflet tiles; approximate Haversine × road multiplier ETA (not turn-by-turn routing) |
| Signed Payment Webhook (HMAC-SHA256) | **Implemented & Tested** | Replay window, raw body HMAC, amount match, idempotent `payment_events` |
| AI Support (`POST /api/support/ask`) | **Implemented & Tested (Rule-based fallback)** | Optional external LLM integration implemented; not verified against a live LLM key |
| Backend Menu CRUD | **Not Implemented** | Frontend currently displays curated menu catalog items layered onto real backend restaurants |
| HTTPS / DuckDNS Deployment | **Deployed & Smoke-Checked (`8087f35`)** | Backend Docker image built & started; `/actuator/health` returned HTTP `200` `{"status":"UP"}`; frontend returned HTTP `200`; frontend production build succeeded. Full live customer-to-delivery workflow has **not** yet been tested end-to-end |
| ESLint & Python Load Simulator | **Not Verified** | `eslint` not installed; `scripts/simulate.py` not executed in this session |

---

## 13. AI Usage Log

This project used AI coding assistance transparently during development, debugging, testing, and documentation:

- **Architecture & implementation support:** Assisted in scaffolding and iterating on Spring Boot modules, Next.js App Router pages, `HttpOnly` cookie BFF proxy routes, and role-based access guards.
- **Debugging & root-cause analysis:** Helped diagnose production issues including the `NEXT_PUBLIC_API_BASE_URL` / `API_BASE_URL` self-recursive Nginx proxy loop, the `OrderService` authorization-vs-state-machine status ordering bug (`409` vs `403`), the `orders.dispatch_attempts` `NOT NULL` schema migration gap on existing PostgreSQL tables, the premature `OfferTimeoutScheduler.onOfferRejected` transaction event race, and the rider offline/location UX gaps.
- **Testing & QA:** Assisted in adding JUnit/MockMvc integration tests (`TomatoLiveIntegrationTest`, `DispatchEdgeCasesIntegrationTest`), verifying builds (`mvn test`, `tsc --noEmit`, `next build`), and running read-only live HTTP health/auth probes.
- **Documentation:** Assisted in drafting and verifying this root `README.md` and `ARCHITECTURE.md` against the repository's actual source files.

All reported test outcomes and live probe results reflect actual command outputs; unexecuted tools and unverified production steps are explicitly marked above.
