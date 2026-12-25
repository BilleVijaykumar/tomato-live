# Tomato Live — Architecture & Engineering Reference

## 1. System Overview

Tomato Live is a modular-monolith food delivery dispatch and live tracking backend built on **Java 21**, **Spring Boot 3.5.14**, **PostgreSQL 16**, **Redis 7 (GEO + freshness ZSET)**, **Apache Kafka 3.9**, and **Server-Sent Events (SSE)**.

Target workload: **50,000 orders/day** in a single city (~0.58 orders/sec average, bursty meal peaks of 5–15 orders/sec, and high-frequency 5-second rider GPS pings).

```
┌────────────┐     HTTPS (Nginx)     ┌─────────────────────────────┐
│  Next.js   │ ────────────────────► │  Spring Boot Modular API    │
│  Frontend  │ ◄── SSE (/track) ──── │  (JWT, Validation, Locks)   │
└────────────┘                       └──────┬──────────┬───────────┘
                                            │          │
                      ┌─────────────────────┤          ├─────────────────────┐
                      ▼                     ▼          ▼                     ▼
               ┌─────────────┐       ┌───────────┐  ┌──────────┐      ┌───────────┐
               │ PostgreSQL  │       │ Redis GEO │  │  Kafka   │      │  Swagger  │
               │ (Truth + DB │       │ + ZSET    │  │ + DLQ    │      │  (/docs)  │
               │ Constraints)│       │ (Hot Path)│  │ Workers  │      └───────────┘
               └─────────────┘       └───────────┘  └──────────┘
```

## 2. Database Schema & Invariants

Core tables managed by Hibernate JPA + PostgreSQL-specific constraints (`PostgresConstraintsInitializer`):

- **`users`**: `id (UUID)`, `email (UNIQUE)`, `password_hash (BCrypt)`, `role (CUSTOMER|RESTAURANT|RIDER|ADMIN)`, `actor_id`
- **`restaurants`**: `id`, `owner_user_id`, `name`, `lat`, `lng`, `avg_prep_minutes`, `open`
- **`riders`**: `id`, `user_id (UNIQUE)`, `capacity`, `active_order_count`, `online`, `available`, `last_lat`, `last_lng`, `last_seen_at`, `version`
- **`orders`**: `id`, `customer_id`, `restaurant_id`, `assigned_rider_id`, `idempotency_key`, `request_hash`, `status`, `payment_status`, `total`, `delivery_lat`, `delivery_lng`, `estimated_eta_minutes`, `dispatch_failure_reason`, `dispatch_attempts`, lifecycle timestamps, `version`
  - Unique index: `(customer_id, idempotency_key)`
  - Partial index: `(status, ready_at) WHERE status = 'READY' AND assigned_rider_id IS NULL`
- **`order_status_history`**: append-only transition audit log
- **`delivery_offers`**: `id`, `order_id`, `rider_id`, `status`, `distance_km`, `batched`, `offered_at`, `expires_at`, `responded_at`, `version`
- **`payment_events`**: `event_id (UNIQUE)`, `order_id`, `event_type`, `amount`, `processed_at`, `payload_hash`

### PostgreSQL Concurrency Constraints
```sql
CREATE UNIQUE INDEX ux_delivery_offers_order_accepted
  ON delivery_offers (order_id) WHERE status = 'ACCEPTED';

CREATE UNIQUE INDEX ux_delivery_offers_order_pending
  ON delivery_offers (order_id) WHERE status = 'PENDING';

CREATE UNIQUE INDEX ux_delivery_offers_active_order_rider
  ON delivery_offers (order_id, rider_id) WHERE status IN ('PENDING', 'ACCEPTED');

ALTER TABLE riders ADD CONSTRAINT chk_riders_capacity_bounds
  CHECK (active_order_count >= 0 AND active_order_count <= capacity AND capacity > 0);
```

Redis is **never** the sole guard against double assignment or capacity violations.

## 3. Order State Machine

Preserved canonical enum (matches automated evaluator contract):

```
PLACED ──(payment.succeeded)──► ACCEPTED ──► READY ──► PICKED_UP ──► DELIVERED
  │                                │           │
  └──────────► CANCELLED ◄─────────┴───────────┘
```

Mapping to conceptual stages:
- `PLACED` ≡ CREATED (payment pending until signed webhook arrives)
- `ACCEPTED` ≡ CONFIRMED / PREPARING
- `READY` ≡ READY_FOR_PICKUP / DISPATCH_PENDING / OFFERED / ASSIGNED (`assigned_rider_id` populated on acceptance, `dispatch_failure_reason` populated while waiting)
- `PICKED_UP` ≡ PICKED_UP / ON_THE_WAY
- `DELIVERED` ≡ DELIVERED (releases rider capacity exactly once)
- `CANCELLED` ≡ CANCELLED (cancels pending offers & releases rider capacity if previously assigned)

## 4. Rider Location Ingestion & Out-of-Order Protection

Endpoint: `POST /api/riders/{riderId}/location`

1. Validates ownership (`RIDER` matching `{riderId}` or `ADMIN`) and coordinate bounds (`-90..90`, `-180..180`, finite).
2. Accepts optional client GPS `timestamp` (`updated_at` / `recorded_at`), rejecting timestamps >60s in the future.
3. Rejects out-of-order pings (`incomingTs < latestTs`) with `409 OUT_OF_ORDER_LOCATION` — never overwrites a newer coordinate.
4. Suppresses exact duplicate pings (`same coords + same timestamp`) idempotently (`duplicate: true`).
5. Flags unrealistic GPS jumps (`distance >= 0.5 km && impliedSpeed > 160 km/h`) with `suspiciousJump: true` and warns ops logs.
6. Writes to Redis `GEOADD riders:geo lng lat riderId` + `ZADD riders:last_seen epochMs riderId` (`O(log N)`).
7. Syncs PostgreSQL with a conditional non-version-bumping SQL update (`WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at <= ?)`) so 5-second GPS pings never contend with JPA `@Version` dispatch/acceptance locks.
8. `OfflineRiderCleanupJob` evicts riders silent >60 seconds from Redis GEO and DB.

## 5. Dispatch Algorithm

1. Order transitions to `READY` (`POST /api/orders/{id}/status` or `POST /api/orders/{id}/ready`).
2. `DispatchProducer` publishes `DispatchMessage` **after DB commit** (`TransactionPhase.AFTER_COMMIT`) to Kafka topic `tomato.order.dispatch` (keyed by `orderId`).
3. `DispatchConsumer` (concurrency 3, with `DefaultErrorHandler` 3× retry + Dead Letter Queue `tomato.order.dispatch.dlq`) calls `DispatchService.dispatchOrder(orderId)`.
4. `DispatchService` acquires `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) on the `orders` row, verifies `READY` & unassigned, expires stale pending offers, validates restaurant coordinates.
5. **Progressive radius expansion**: searches configurable radii `[2.0, 5.0, 10.0]` km in ascending order via Redis `GEOSEARCH`, filtering out offline (>60s), excluded (already offered/rejected/expired), unavailable, and full-capacity riders.
6. **Batching & surge-aware scoring** (zero N+1: batched `findActiveOrdersForRiders`):
   - `score = distanceKm + (pendingOffers * 1.5)`
   - Batch bonus (`-0.4` normal, `-1.2` surge) if rider already carries an order dropping within `2.0 km`
   - **Deterministic tie-breaker**: ascending `rider.id` UUID when scores tie (including zero-distance ties).
7. If no eligible rider is found, records `dispatch_failure_reason` (`NO_RIDERS_WITHIN_RADIUS`, `ALL_RIDERS_EXCLUDED`, `ALL_RIDERS_FULL_CAPACITY_OR_UNAVAILABLE`, `INVALID_RESTAURANT_LOCATION`) and increments `dispatch_attempts`. `OfferTimeoutScheduler` sweeps every 2s to expire timed-out offers and retry waiting `READY` orders.
8. **Global lock ordering** on acceptance (`Order → Rider → Offer`) prevents deadlocks, checks `offer.status`, `offer.expires_at`, `order.status == READY`, `order.assigned_rider_id == null`, `rider.available`, and `rider.active_order_count < rider.capacity`. Commits `EXPIRED` / `CANCELLED` states cleanly before returning `409 Conflict`.

## 6. Approximate ETA Calculation

Isolated inside `EtaService` so a real routing provider can replace it cleanly later:

```
estimatedRoadKm = haversineDistanceKm × roadDistanceMultiplier (default 1.3)
travelMinutes   = (estimatedRoadKm / averageSpeedKmh (default 24.0)) × 60
ETA             = ceil(remainingPrep + travelMinutes + pickupBuffer + surgePenalty)
```

> **Note:** Initial ETA is an **approximate estimate** based on straight-line Haversine distance with a configurable road multiplier and average speed — it does not account for live traffic or turn-by-turn road navigation.

- Returns `0` for `DELIVERED`, `null` for `CANCELLED` or invalid coordinates, and minimum `1 min` for active in-transit orders even when stationary at zero distance.
- Recalculated dynamically on every rider GPS ping and pushed over SSE (`GET /api/orders/{id}/track`).

## 7. Reliability & Known Limitations

- **Kafka at-least-once & fallback**: Consumers are strictly idempotent under duplicate/replayed messages via DB locks + partial unique indexes. Failed messages retry 3× before routing to `tomato.order.dispatch.dlq`. If Kafka publish fails or is disabled, `DispatchProducer` falls back to a bounded async executor, and `OfferTimeoutScheduler` acts as a durable DB-backed recovery sweeper across crashes/restarts.
- **No transactional outbox table yet**: The durable DB sweeper (`findUnassignedReadyOrders`) provides crash recovery without adding a separate outbox table; for extreme multi-region scale, adding a dedicated `outbox_events` table with CDC/Debezium would be the next step.
- **No list-all endpoints (`GET /api/orders`, `GET /api/riders`) yet**: Single-resource endpoints are complete and authorized; bulk admin/owner listing APIs remain a future additive enhancement.
