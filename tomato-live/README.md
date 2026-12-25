# Tomato Live — Order Dispatch & Live Tracking Backend

Production-grade Spring Boot 3.x (Java 21) backend .

Handles high-frequency rider GPS ingestion (Redis GEO), asynchronous order dispatch (Apache Kafka + background worker), concurrency-safe rider offer acceptance (zero double assignment, strict capacity bounds), real-time customer tracking with dynamic ETA (Server-Sent Events), HMAC-SHA256 payment webhook verification, and tool-grounded AI customer support.

---

## Architecture

Modular monolith organized into clear domain packages under `com.tomato.live`:

| Package | Responsibility |
| --- | --- |
| `config` | App properties, OpenAPI/Swagger (`/docs`), Redis, Kafka, CORS, async pool, PostgreSQL partial unique indexes |
| `security` | Stateless JWT auth (`HS256`), BCrypt, SSE `?token=` query support, rate limiting filter, consistent 401/403 JSON errors |
| `common` | `ApiException`, `ErrorResponse`, `GlobalExceptionHandler`, `GeoUtils` (Haversine), `BaseEntity` |
| `user` | Registration/login (`CUSTOMER`, `RESTAURANT`, `RIDER`, blocks public `ADMIN` signup), `/api/eval/actors` hook |
| `restaurant` | Restaurant entities, lookup, and management |
| `rider` | Rider profile, capacity (`active_order_count <= capacity`), online & availability management |
| `order` | Idempotent order creation (`Idempotency-Key` + SHA-256 request hash), strict state machine, status history |
| `location` | Redis GEO (`GEOADD`/`GEOSEARCH`) + freshness ZSET for 5s pings and 60s offline detection |
| `dispatch` | Kafka async producer/consumer, batching & surge-aware candidate scoring, 30s offer timeout sweeper, atomic locking |
| `tracking` | SSE stream (`GET /api/orders/{id}/track`), real-time status/location pushes, dynamic ETA |
| `payment` | Raw-body HMAC-SHA256 `X-Signature` verification, anti-replay timestamp check, idempotent `payment_events` log |
| `support` | Grounded AI support (`POST /api/support/ask`) via real DB/Redis tool calls + ops delay classifier + optional LLM |

### How Concurrency & Zero Double Assignment Work

1. **Asynchronous Dispatch (never in HTTP request)**: Transitioning an order to `READY` publishes `OrderReadyEvent` *after DB commit* to Kafka topic `tomato.order.dispatch`. A pool of Kafka consumers processes dispatch jobs asynchronously, backed by a 2-second timeout/retry sweeper.
2. **Global Lock Ordering**: All mutating acceptance/status paths lock rows in the exact order **`Order → Rider → Offer`** using `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`), eliminating deadlocks.
3. **Database-Level Invariants (PostgreSQL)**: `PostgresConstraintsInitializer` installs:
   - `UNIQUE (order_id) WHERE status = 'ACCEPTED'` (mathematically impossible for two riders to win the same order)
   - `UNIQUE (order_id) WHERE status = 'PENDING'` (at most one active pending offer per order)
   - `UNIQUE (order_id, rider_id) WHERE status IN ('PENDING', 'ACCEPTED')`
   - `CHECK (active_order_count >= 0 AND active_order_count <= capacity AND capacity > 0)`
4. **Accepting After Timeout**: When a rider calls `/accept` past `expires_at`, the service commits `offer.status = EXPIRED` *before* returning `409 Conflict (OFFER_EXPIRED)`, and immediately enqueues reassignment to the next eligible rider.
5. **High-Frequency Location Scaling**: Pings every 5 seconds hit Redis `GEOADD` + `ZADD` (`O(log N)`). The DB coordinate sync uses a lightweight direct SQL `UPDATE` that intentionally skips JPA `@Version`, preventing optimistic lock contention with dispatch/acceptance transactions.

---

## Tech Stack

- **Java 21**, **Spring Boot 3.5.14**, **Maven**
- **Spring Security** + **JJWT 0.12.6** (HS256) + **BCrypt**
- **Spring Data JPA / Hibernate** + **PostgreSQL 16**
- **Redis 7** (`GEOADD` / `GEOSEARCH` / freshness `ZSET`)
- **Apache Kafka 3.9** (KRaft single-node in Docker Compose)
- **Server-Sent Events (SSE)** for real-time tracking
- **springdoc-openapi 2.8.6** (Swagger UI at `/docs`)
- **JUnit 5**, **MockMvc**, **H2** (PostgreSQL mode) for fast self-contained integration & race tests

---

## Quick Start (Docker Compose)

```bash
cp .env.example .env
docker compose up --build
```

Services started:
- **App**: `http://localhost:8080`
- **Swagger UI**: `http://localhost:8080/docs`
- **OpenAPI JSON**: `http://localhost:8080/v3/api-docs`
- **Health**: `http://localhost:8080/actuator/health`
- **PostgreSQL**: `localhost:5432`
- **Redis**: `localhost:6379`
- **Kafka**: `localhost:9092`

Docker Compose pre-sets:
- `PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test`
- `EVAL_ENABLED=true`

---

## Running Locally Without Docker

Start PostgreSQL, Redis, and Kafka locally, then:

```bash
export DB_URL=jdbc:postgresql://127.0.0.1:5432/tomato_live
export DB_USERNAME=tomato
export DB_PASSWORD=tomato123
export REDIS_HOST=localhost
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
export PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test
export EVAL_ENABLED=true

./mvnw spring-boot:run
```

---

## API Contracts

### Exact Evaluator Endpoints

| Method | Path | Auth | Notes |
| --- | --- | --- | --- |
| `POST` | `/api/eval/actors` | Public (gated by `EVAL_ENABLED=true`) | Creates `riders`, `restaurants`, `customers` with JWTs & `capacity` |
| `POST` | `/api/orders` | `CUSTOMER` / `ADMIN` + `Idempotency-Key` | Returns `{id, status, total, ...}`; replays return `200` + `Idempotent-Replay: true` |
| `GET` | `/api/orders/{id}` | Owner customer / restaurant / assigned rider / admin | Includes `id`, `status`, `total` |
| `POST` | `/api/orders/{id}/status` | Role-checked per transition | `PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` (+ cancellation rules) |
| `GET` | `/api/orders/{id}/track` | Bearer JWT or `?token=<jwt>` | SSE events: `snapshot`, `status`, `rider_assigned`, `location` with dynamic `eta_minutes` |
| `POST` | `/api/riders/{id}/location` | Matching `RIDER` / `ADMIN` | Validates lat/lng, writes Redis GEO + freshness ZSET |
| `GET` | `/api/riders/{id}/offers` | Matching `RIDER` / `ADMIN` | Returns `{"offers": [{"offer_id", "order_id", ...}]}` |
| `POST` | `/api/riders/{id}/offers/{offerId}/accept` | Matching `RIDER` / `ADMIN` | Atomic, deadlock-free, timeout-checked acceptance |
| `POST` | `/api/riders/{id}/offers/{offerId}/reject` | Matching `RIDER` / `ADMIN` | Rejects offer and immediately re-dispatches |
| `POST` | `/api/payments/webhook` | `X-Signature: t=<unix>,v1=<hmac>` | Validates raw body HMAC-SHA256, ±300s anti-replay, idempotent `event_id`, exact amount |
| `POST` | `/api/support/ask` | Authenticated | Tool-grounded answer with `delay_reason` classification |

### Auth & Auxiliary Endpoints

- `POST /api/auth/register` — Public registration (`CUSTOMER`, `RESTAURANT`, `RIDER`; `ADMIN` blocked with `403`)
- `POST /api/auth/login` — Email/password login returning JWT
- `GET /api/auth/me` — Current authenticated principal
- `GET /api/orders/{id}/history` — Status transition audit log
- `GET /api/orders/{id}/status` — Status & dispatch diagnostics (`dispatch_failure_reason`, `dispatch_attempts`)
- `POST /api/orders/{id}/ready` — Compatible alias transitioning `ACCEPTED → READY` and triggering async dispatch
- `POST /api/offers/{offerId}/accept`, `POST /api/offers/{offerId}/reject` — Compatible aliases for rider offer acceptance/rejection
- `GET /api/restaurants`, `POST /api/restaurants`, `GET /api/restaurants/{id}`
- `GET /api/riders/{id}`, `PATCH /api/riders/{id}/availability`, `PATCH /api/riders/{id}/capacity`

See [ARCHITECTURE.md](ARCHITECTURE.md) for full database constraints, Haversine progressive radius expansion (`2 → 5 → 10 km`), deterministic tie-breaking, approximate ETA formula (`roadDistanceMultiplier`), Kafka DLQ retry strategy, and out-of-order GPS validation.

### Example Calls

**1. Provision Evaluation Actors**
```bash
curl -X POST http://localhost:8080/api/eval/actors \
  -H "Content-Type: application/json" \
  -d '{"riders":5,"restaurants":2,"customers":2,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}'
```

**2. Create Order (Idempotent)**
```bash
curl -X POST http://localhost:8080/api/orders \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Idempotency-Key: order-key-001" \
  -H "Content-Type: application/json" \
  -d '{"restaurant_id":"'$REST_ID'","items":[{"name":"Biryani","quantity":1,"price":250.00}],"delivery_lat":12.98,"delivery_lng":77.60}'
```

**3. Signed Payment Webhook**
```bash
BODY='{"id":"evt_001","type":"payment.succeeded","data":{"order_id":"'$ORDER_ID'","amount":250.00}}'
TS=$(date +%s)
SIG=$(printf "%s.%s" "$TS" "$BODY" | openssl dgst -sha256 -hmac "whsec_aiopen_r2_test" -hex | awk '{print $2}')

curl -X POST http://localhost:8080/api/payments/webhook \
  -H "Content-Type: application/json" \
  -H "X-Signature: t=$TS,v1=$SIG" \
  -d "$BODY"
```

**4. Live Tracking (SSE)**
```bash
curl -N "http://localhost:8080/api/orders/$ORDER_ID/track?token=$CUSTOMER_TOKEN"
```

**5. Grounded AI Support**
```bash
curl -X POST http://localhost:8080/api/support/ask \
  -H "Authorization: Bearer $CUSTOMER_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"order_id":"'$ORDER_ID'","question":"Why is my order late?"}'
```

---

## Order State Machine

```
PLACED ──(payment.succeeded)──► ACCEPTED ──► READY ──► PICKED_UP ──► DELIVERED
  │                                │           │
  └──────────► CANCELLED ◄─────────┴───────────┘
```

- `PLACED → ACCEPTED` requires `payment_status == SUCCEEDED` (otherwise `409 PAYMENT_REQUIRED`).
- Customers may cancel only in `PLACED` or `ACCEPTED`; restaurants/admin may also cancel in `READY` (releasing rider capacity and cancelling pending offers).
- `PICKED_UP → DELIVERED` releases rider `active_order_count`.

---

## Testing & Simulator

### Run Automated Tests (Unit + Integration + Dispatch Race Concurrency)
```bash
./mvnw test
```
Tests run against an in-memory H2 database (PostgreSQL compatibility mode) and an in-memory `LocationStore`, so no external services are required.

### Run 100-Rider / 200-Order Load Simulator
With the server running (`docker compose up --build`):
```bash
python3 scripts/simulate.py --base-url http://localhost:8080 --riders 100 --orders 200
```

---

## Environment Variables

| Variable | Default | Description |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP server port |
| `DB_URL` | `jdbc:postgresql://127.0.0.1:5432/tomato_live` | PostgreSQL JDBC URL |
| `DB_USERNAME` / `DB_PASSWORD` | `tomato` / `tomato123` | DB credentials |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis GEO endpoint |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka bootstrap broker |
| `DISPATCH_KAFKA_ENABLED` | `true` | Enable Kafka dispatch worker |
| `JWT_SECRET` | dev fallback | HS256 signing key (≥32 bytes in prod) |
| `PAYMENT_WEBHOOK_SECRET` | *(empty in default, `whsec_aiopen_r2_test` in compose)* | HMAC-SHA256 webhook secret |
| `PAYMENT_WEBHOOK_TOLERANCE_SECONDS` | `300` | Anti-replay timestamp tolerance |
| `EVAL_ENABLED` | `false` (`true` in compose) | Enables `POST /api/eval/actors` |
| `DISPATCH_SEARCH_RADII_KM` | `2.0,5.0,10.0` | Progressive radius expansion steps (km) |
| `DISPATCH_RADIUS_KM` | `5.0` | Legacy/fallback initial search radius |
| `DISPATCH_MAX_RADIUS_KM` | `10.0` | Maximum search radius |
| `DISPATCH_BATCH_RADIUS_KM` | `2.0` | Drop-off proximity for order batching bonus |
| `DISPATCH_OFFER_TIMEOUT_SECONDS` | `30` | Rider acceptance window |
| `DISPATCH_KAFKA_DLQ_TOPIC` | `tomato.order.dispatch.dlq` | Dead-letter topic after 3 consumer retries |
| `LOCATION_OFFLINE_THRESHOLD_SECONDS` | `60` | Silence duration before rider goes offline |
| `LOCATION_MAX_REALISTIC_SPEED_KMH` | `160.0` | Threshold to flag suspicious GPS jumps |
| `ETA_ROAD_MULTIPLIER` | `1.3` | Straight-line to approximate road multiplier |
| `RATE_LIMIT_ENABLED` | `true` | Enable per-IP fixed-window rate limiter |
| `RATE_LIMIT_PER_MINUTE` | `6000` | Requests per IP per minute |
| `LLM_API_URL` / `LLM_API_KEY` / `LLM_MODEL` | *(optional)* | Optional OpenAI-compatible LLM for support |

---

## Bonus Features Included

- **Order batching**: Riders with `capacity > 1` carrying an order whose drop-off is within `DISPATCH_BATCH_RADIUS_KM` receive a dispatch score bonus (stronger during surge).
- **Surge-aware assignment & ETA**: Dispatch load-balances pending offers across riders and `EtaService` adds a bounded surge delay penalty when demand exceeds online riders.
- **Rate limiting**: Fixed-window per-client filter exposing `X-RateLimit-Limit` and `X-RateLimit-Remaining`.
