# Tomato Live — System Architecture

This document describes the **actual implemented architecture** of Tomato Live based on the source code in `tomato-live/` and `frontend/`. Where a capability is optional, unverified in automated tests, or planned, it is explicitly labeled.

---

## 1. System Architecture Diagram

```mermaid
flowchart TB
    subgraph Clients["Clients (Browser & Evaluators)"]
        CUST["Customer UI (Next.js)"]
        REST["Restaurant Portal (Next.js)"]
        RIDER["Rider Hub (Next.js)"]
        EVAL["Automated Evaluator / Payment Provider"]
    end

    subgraph Edge["Reverse Proxy (EC2)"]
        NGINX["Nginx TLS (:443)\nSSE buffering disabled"]
    end

    subgraph Web["Next.js 15 App Router (:3000)"]
        MW["middleware.ts\nRoute redirects & no-store"]
        BFF["BFF API Routes\n/api/auth/*, /api/backend/*, /api/dev/*\nHttpOnly cookie + loop breaker"]
    end

    subgraph API["Spring Boot 3.5.14 Modular Monolith (:8080)"]
        SEC["SecurityFilterChain\nRateLimitFilter -> JwtAuthenticationFilter"]
        CTRL["REST & SSE Controllers\nAuth, Eval, Restaurant, Order, Rider,\nLocation, Offer, Tracking, Payment, Support"]
        ORD["OrderService\nIdempotency & State Machine"]
        DISP["DispatchService\n& OfferTimeoutScheduler"]
        LOC["RiderLocationService\n& OfflineRiderCleanupJob"]
        TRACK["SseTrackingService\n& EtaService"]
        PAY["PaymentService\n& HmacSignatureVerifier"]
        SUP["SupportService\n& SupportToolService"]
    end

    subgraph Infra["Data & Messaging"]
        PG[("PostgreSQL 16\nSource of truth\nLocks & partial unique indexes")]
        REDIS[("Redis 7\nGEO + last_seen ZSET")]
        KAFKA["Apache Kafka 3.9\ntomato.order.dispatch\n+ DLQ (6 / 3 partitions)"]
    end

    CUST & REST & RIDER --> NGINX
    EVAL --> NGINX
    NGINX -->|"/, /api/auth/*, /api/backend/*, /api/dev/*"| MW --> BFF
    BFF -->|"API_BASE_URL (http://127.0.0.1:8080)\nBearer JWT"| SEC
    NGINX -->|"/api/* (direct), /docs, /actuator/*"| SEC
    SEC --> CTRL
    CTRL --> ORD & DISP & LOC & TRACK & PAY & SUP
    ORD --> PG
    PAY --> PG
    SUP --> PG
    ORD -. "AFTER_COMMIT OrderReadyEvent" .-> KAFKA
    KAFKA -. "DispatchConsumer (concurrency=3)" .-> DISP
    DISP --> PG
    DISP --> REDIS
    LOC --> REDIS
    LOC -->|"Conditional SQL update\n(no @Version bump)"| PG
    TRACK --> PG
    TRACK --> REDIS
```

> **Key deployment invariant (deployed in `8087f35`):** In single-host EC2 deployments behind Nginx, the Next.js service (`tomato-frontend`) **must** set `API_BASE_URL=http://127.0.0.1:8080` so BFF routes call Spring Boot directly instead of looping back through Nginx. All BFF routes also attach `x-tomato-bff-proxy: 1` and short-circuit same-origin loops with `503 BACKEND_UNAVAILABLE`.
>
> **Deployment verification note:** Commit `8087f35` is pushed and deployed to EC2 (`https://tomato-live-bille.duckdns.org`): the backend Docker image built and started (`/actuator/health` returned HTTP `200` with `{"status":"UP"}`), the frontend production build succeeded, and `https://tomato-live-bille.duckdns.org` returned HTTP `200`. A full live customer-to-delivery click-through on EC2 has not yet been executed.

---

## 2. Customer Order Creation Flow

1. Customer adds items from a backend-connected restaurant (`UUID` restaurant ID) on `/restaurants/[id]` and proceeds to `/cart`.
2. `cart/page.tsx` validates: authenticated `CUSTOMER` role, non-empty delivery address, positive item quantities/prices, and generates a payload-bound `Idempotency-Key` (reused on double-clicks for the same cart; regenerated when cart/address/total change).
3. Browser calls `POST /api/backend/orders` → Next.js BFF injects `Authorization: Bearer <token>` from the `HttpOnly` cookie and forwards `Idempotency-Key` to Spring Boot `POST /api/orders`.
4. `OrderService.createOrder`:
   - Enforces `CUSTOMER` (or internal `ADMIN`) role; always binds `customerId = user.userId()`.
   - Validates `Idempotency-Key` (non-blank, `<= 128` chars), restaurant existence, `restaurant.isOpen()`, and coordinate bounds (`GeoUtils.validateCoordinates`).
   - Recomputes total from `sum(quantity * unit_price)` and rejects mismatches (`400 TOTAL_MISMATCH`).
   - Computes SHA-256 `request_hash` over `(restaurantId, total, rounded coords, sorted items)`.
   - Checks `(customer_id, idempotency_key)` before inserting; if a concurrent request wins the unique constraint (`DataIntegrityViolationException`), replays the existing order (`200 OK`, header `Idempotent-Replay: true`) if `request_hash` matches, or returns `409 IDEMPOTENCY_KEY_CONFLICT` if payloads differ.
   - Persists `orders`, `order_items`, and initial `order_status_history` (`PLACED`) inside a `PROPAGATION_REQUIRES_NEW` transaction.
5. `cart/page.tsx` displays confirmation and, when `ENABLE_MOCK_PAYMENT=true`, lets the user trigger `POST /api/dev/confirm-payment`, which signs a `payment.succeeded` payload server-side with HMAC-SHA256 (`t=<unix>,v1=<hex>`) and sends it to `POST /api/payments/webhook`.

---

## 3. Restaurant Acceptance & READY Flow

1. Restaurant logs in on `/restaurant` and polls `GET /api/orders` (every 5s), strictly scoped to `restaurant_id = user.effectiveActorId()`.
2. Clicking **Accept Order** calls `POST /api/orders/{id}/status` with `{ "status": "ACCEPTED" }`.
3. `OrderService.updateStatus`:
   - Locks the order row FIRST (`findByIdForUpdate`, global lock order `Order -> Rider -> Offer`).
   - Runs `authorizeOrderActor(order, to, user)` **before** `OrderStateMachine.assertCanTransition(from, to)` so unauthorized callers always receive `403 Forbidden` without leaking order state.
   - Blocks `PLACED -> ACCEPTED` with `409 PAYMENT_REQUIRED` unless `order.paymentStatus == SUCCEEDED` (both `PENDING` and `FAILED` payments are blocked).
   - Writes `order_status_history` and publishes `OrderStatusChangedEvent` (`AFTER_COMMIT` → SSE).
4. Clicking **Mark Ready for Pickup** calls `POST /api/orders/{id}/status` (`READY`) or `POST /api/orders/{id}/ready`, persisting `ready_at` and publishing `OrderReadyEvent` (`AFTER_COMMIT`).

### Order State Machine (`OrderStateMachine.java`)

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> ACCEPTED: "RESTAURANT (payment=SUCCEEDED)"
    PLACED --> CANCELLED: "CUSTOMER or RESTAURANT"
    ACCEPTED --> READY: "RESTAURANT"
    ACCEPTED --> CANCELLED: "CUSTOMER or RESTAURANT"
    READY --> PICKED_UP: "Assigned RIDER"
    READY --> CANCELLED: "RESTAURANT"
    PICKED_UP --> DELIVERED: "Assigned RIDER"
    DELIVERED --> [*]
    CANCELLED --> [*]
```

---

## 4. Asynchronous Dispatch Flow

```mermaid
sequenceDiagram
    participant R as Restaurant
    participant OS as OrderService
    participant DB as PostgreSQL
    participant DP as DispatchProducer
    participant K as Kafka / Async Fallback
    participant DS as DispatchService
    participant LS as RedisLocationStore

    R->>OS: POST /api/orders/{id}/status (READY)
    OS->>DB: Lock Order, update status=READY, commit
    OS-->>DP: AFTER_COMMIT OrderReadyEvent
    DP->>K: Publish DispatchMessage (key=orderId)
    Note over DP,K: If Kafka disabled or publish fails,<br/>submits to dispatchExecutor pool
    K->>DS: dispatchOrder(orderId)
    DS->>DB: Lock Order (skip if assigned or fresh PENDING offer exists)
    DS->>LS: Search nearby online riders around restaurant (2 -> 5 -> 10 km)
    DS->>DB: Filter online & available & capacity, batch-load active orders
    DS->>DB: Insert DeliveryOffer (status=PENDING, expires_at=+30s)
```

- **Kafka reliability (`KafkaConfig.java`):** Topic `tomato.order.dispatch` (6 partitions, replication 1 in local Compose) and DLQ `tomato.order.dispatch.dlq` (3 partitions). `DefaultErrorHandler` retries 3 times with 1s fixed backoff before routing failed messages to the DLQ via `DeadLetterPublishingRecoverer`.
- **Consumer (`DispatchConsumer.java`):** `@KafkaListener` with `concurrency = "3"`, active when `tomato.dispatch.kafka-enabled=true`.
- **Safety net (`OfferTimeoutScheduler.java`):** Runs every `2000ms` to expire timed-out offers and re-enqueue unassigned `READY` orders without an active pending offer.
- **Post-commit rejection trigger:** `onOfferRejected` and `onOfferExpiredOnAccept` use `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)` so reassignment never races ahead of committing `REJECTED`/`EXPIRED`.

*(Note: A transactional outbox table is **not** currently implemented; Kafka publish failures fall back to `dispatchExecutor`, and `OfferTimeoutScheduler` acts as the periodic DB safety net.)*

---

## 5. Rider Location Update Flow

1. On `/rider`, riders can either:
   - Pick a shared area from `CITY_LOCATIONS` (`frontend/src/lib/catalog.ts`: Indiranagar, Koramangala, Whitefield, Marathahalli, HSR Layout, MG Road, Bandra West), which sends coordinates immediately and repeats every **5 seconds** while Online, **or**
   - Click **Use Live GPS** to stream browser Geolocation API pings every 5 seconds.
2. `POST /api/riders/{id}/location` (`RiderLocationService.updateLocation`):
   - Verifies rider ownership (`verifyRiderAccess`).
   - Validates lat/lng bounds and rejects timestamps `> 60s` in the future (`400 FUTURE_LOCATION_TIMESTAMP`).
   - Rejects out-of-order timestamps older than the latest stored point (`409 OUT_OF_ORDER_LOCATION`).
   - Suppresses identical coordinate + timestamp duplicates idempotently.
   - Flags suspicious GPS jumps (`distance >= 0.5 km` and implied speed `> 160 km/h`) with a warning log and response flag (does not block valid area switches).
   - Writes Redis GEO (`O(log N)`) and updates PostgreSQL via a **conditional, non-`@Version`-bumping SQL statement** (`WHERE id = ? AND (last_seen_at IS NULL OR last_seen_at <= ?)`).
   - Publishes `RiderLocationUpdatedEvent` to push real-time SSE `location` + recalculated ETA updates.
3. **Going offline:**
   - **Explicit:** Clicking **Go Offline** calls `DELETE /api/riders/{id}/location`, immediately removing the rider from Redis GEO and setting `online = false` in PostgreSQL.
   - **Implicit:** `OfflineRiderCleanupJob` runs every `15000ms` and evicts riders silent for `> 60s` from both Redis GEO and PostgreSQL.

---

## 6. Redis GEO & PostgreSQL Responsibilities

| Store | Responsibility | Keys / Guarantees |
|---|---|---|
| **Redis 7** | Low-latency spatial index & freshness tracking for hot-path 5s location writes and nearest-rider queries | `riders:geo` (`GEOADD` with `(lng, lat)` order, `GEORADIUS` ascending); `riders:last_seen` (`ZADD` epoch millis, scored cutoff check) |
| **PostgreSQL 16** | Authoritative durable system of record for users, restaurants, riders, orders, offers, payments, and history | Pessimistic row locks, `@Version` optimistic locking, unique constraints, partial unique indexes, `CHECK` constraints |

> Redis is **never** the sole guard against double assignment or capacity violations; PostgreSQL enforces every business invariant.

---

## 7. Nearest Eligible Rider Selection & Radius Expansion

Implemented in `DispatchService.selectBestRider` and `findBestInRadius`:

1. Anchor search on **restaurant pickup coordinates** `(restaurant.lat, restaurant.lng)` — **not** customer drop coordinates.
2. Validate restaurant coordinates; if invalid, record `INVALID_RESTAURANT_LOCATION` and stop.
3. Iterate progressively through `tomato.dispatch.search-radii-km` (`2.0 km`, `5.0 km`, `10.0 km` sorted ascending).
4. Within each radius, query Redis for up to `maxCandidatesPerWave` (`50`) fresh online riders (`last_seen >= now - 60s`).
5. Exclude riders who already have `REJECTED`, `EXPIRED`, `PENDING`, or `ACCEPTED` offers for the order (`findExcludedRiderIdsForOrder`).
6. Filter eligible riders in PostgreSQL: `available = true AND online = true AND activeOrderCount < capacity`.
7. Batch-load pending offer counts and active orders for busy riders (avoids N+1 queries).
8. Score each candidate:
   - Base score: `pickupDistanceKm + (pendingOfferCount * 1.5)` (balances concurrent waves).
   - If rider already has an active order: checks whether the new order's drop-off is within `batchRadiusKm` (`2.0 km`) of an active drop-off. Near-route orders get `batched = true` and a score bonus (`-1.2` under surge, `-0.4` normal); unrelated detours get a `+2.0` penalty.
   - **Deterministic tie-breaker:** lowest rider `UUID` ascending.
9. If no eligible rider exists across all radii, record failure reason on `orders.dispatch_failure_reason` (`NO_RIDERS_WITHIN_RADIUS`, `ALL_RIDERS_EXCLUDED`, or `ALL_RIDERS_FULL_CAPACITY_OR_UNAVAILABLE`), increment `dispatch_attempts`, and wait for the next sweep.

---

## 8. Offer Acceptance, Expiry, Rejection & Reassignment

- **Acceptance (`DispatchService.acceptOffer`):**
  - Verifies rider ownership (`verifyRiderAccess` + `offer.riderId == riderId`).
  - Acquires pessimistic locks in global order: **`Order` → `Rider` → `Offer`**.
  - Idempotent replay if already `ACCEPTED` by the same rider.
  - Rejects `EXPIRED`, `REJECTED`, `CANCELLED` offers (`409`).
  - If `now >= offer.expiresAt`, marks `EXPIRED`, **commits** that status, throws `409 OFFER_EXPIRED`, and triggers async reassignment.
  - If `order.status != READY`, cancels offer (`409 ORDER_NOT_READY`).
  - If `order.assignedRiderId != null`, cancels offer (`409 ORDER_ALREADY_ASSIGNED`).
  - If `!rider.isAvailable() || !rider.isOnline()`, cancels offer, records `RIDER_WENT_OFFLINE` / `RIDER_BECAME_UNAVAILABLE`, returns `409 RIDER_UNAVAILABLE`, and triggers immediate reassignment.
  - If `rider.activeOrderCount >= rider.capacity`, returns `409 RIDER_CAPACITY_EXCEEDED`.
  - Atomically sets `offer.status = ACCEPTED`, `order.assignedRiderId = rider.id`, increments `rider.activeOrderCount`, cancels all other pending offers for that order, and publishes `OrderAssignedEvent` (`AFTER_COMMIT`).
- **Rejection (`DispatchService.rejectOffer`):**
  - Locks offer, verifies ownership and `PENDING` status, transitions to `REJECTED`, and publishes `OfferRejectedEvent` (`AFTER_COMMIT` → `DispatchProducer`).
- **Order cancellation:**
  - `DispatchService.onOrderCancelled` cancels all pending offers for the order; `OrderService.updateStatus` decrements `rider.activeOrderCount` if a rider was assigned.
- **Offer timeout:**
  - `OfferTimeoutScheduler.expireTimedOutOffers()` runs every 2s, transitions expired `PENDING` offers to `EXPIRED`, and re-enqueues dispatch.

---

## 9. Concurrency Protection & Rider Capacity Management

1. **Consistent lock ordering:** `Order` → `Rider` → `Offer` eliminates circular deadlocks across status updates, dispatch, and acceptance.
2. **PostgreSQL constraints (`PostgresConstraintsInitializer.java`):**
   - `ux_delivery_offers_order_accepted`: unique `(order_id) WHERE status = 'ACCEPTED'` (at most one accepted offer per order).
   - `ux_delivery_offers_order_pending`: unique `(order_id) WHERE status = 'PENDING'` (at most one active pending offer per order).
   - `ux_delivery_offers_active_order_rider`: unique `(order_id, rider_id) WHERE status IN ('PENDING', 'ACCEPTED')`.
   - `ix_delivery_offers_pending_expiry` & `ix_orders_unassigned_ready`: partial indexes for fast 2s sweeps.
   - `chk_riders_capacity_bounds`: `CHECK (active_order_count >= 0 AND active_order_count <= capacity AND capacity > 0)`.
   - Idempotent column repair for legacy non-empty `orders` tables: `ADD COLUMN IF NOT EXISTS dispatch_failure_reason` and `dispatch_attempts INTEGER NOT NULL DEFAULT 0`.
3. **Capacity lifecycle:** Incremented atomically inside `acceptOffer` under the `Rider` lock; decremented (`Math.max(0, count - 1)`) atomically inside `OrderService.updateStatus` on `DELIVERED` or `CANCELLED`.
4. **Non-version-bumping location updates:** JDBC update on `riders` avoids optimistic-lock collisions with concurrent dispatch/acceptance.

---

## 10. SSE Live Tracking & ETA

- **Endpoint:** `GET /api/orders/{id}/track` (`text/event-stream`, 30-minute timeout per emitter, 25s keepalive comment heartbeat).
- **Authorization:** Customer owner, restaurant owner, assigned rider (or internal `ADMIN`). Browser uses the HttpOnly-cookie BFF proxy (`/api/backend/orders/{id}/track`), which streams with `X-Accel-Buffering: no`, `Cache-Control: no-cache, no-transform`, and no timeout abort.
- **Event types:**
  - `snapshot`: sent immediately on connect with current status, rider coordinates (if assigned & online), distance, and ETA.
  - `status`: emitted `AFTER_COMMIT` on order transitions; auto-completes emitters on `DELIVERED` or `CANCELLED`.
  - `rider_assigned`: emitted `AFTER_COMMIT` when a rider accepts an offer.
  - `location`: emitted when the assigned rider pings a new location.
- **Approximate ETA (`EtaService.java`):**
  - Isolated service so an external routing API can be plugged in later.
  - Formula: `estimatedRoadKm = HaversineKm * roadDistanceMultiplier (1.3)`, divided by `averageSpeedKmh (24.0)`, plus remaining prep time (`PLACED`: full `avgPrepMinutes`, `ACCEPTED`: `max(3, 0.6 * avgPrepMinutes)`, `READY`: `0`), `pickupBufferMinutes (3)`, and surge penalty (capped at `10` min when `pendingDemand > onlineRiders`).
  - `DELIVERED` returns `0`; `CANCELLED` or invalid coordinates return `null`.
  - **Limitation:** This is a straight-line multiplier estimate, **not** turn-by-turn road navigation.

---

## 11. Main Database Entities & Relationships

```mermaid
erDiagram
    USERS ||--o| RESTAURANTS : "owns (owner_user_id)"
    USERS ||--o| RIDERS : "profile (user_id)"
    USERS ||--o{ ORDERS : "places (customer_id)"
    RESTAURANTS ||--o{ ORDERS : "receives (restaurant_id)"
    RIDERS ||--o{ ORDERS : "delivers (assigned_rider_id)"
    ORDERS ||--|{ ORDER_ITEMS : "contains (element collection)"
    ORDERS ||--o{ ORDER_STATUS_HISTORY : "audit trail (order_id)"
    ORDERS ||--o{ DELIVERY_OFFERS : "dispatched via (order_id)"
    RIDERS ||--o{ DELIVERY_OFFERS : "receives (rider_id)"
    ORDERS ||--o{ PAYMENT_EVENTS : "paid via (order_id)"

    USERS {
        uuid id PK
        string name
        string email UK
        string password_hash
        string role
        uuid actor_id
    }
    RESTAURANTS {
        uuid id PK
        uuid owner_user_id FK
        string name
        double lat
        double lng
        string address
        int avg_prep_minutes
        boolean open
    }
    RIDERS {
        uuid id PK
        uuid user_id UK
        string name
        int capacity
        int active_order_count
        boolean online
        boolean available
        double last_lat
        double last_lng
        timestamp last_seen_at
        long version
    }
    ORDERS {
        uuid id PK
        uuid customer_id FK
        uuid restaurant_id FK
        uuid assigned_rider_id FK
        string idempotency_key
        string request_hash
        string status
        string payment_status
        decimal total
        double delivery_lat
        double delivery_lng
        string delivery_address
        int estimated_eta_minutes
        string dispatch_failure_reason
        int dispatch_attempts
        long version
    }
    ORDER_ITEMS {
        uuid order_id FK
        string item_name
        int quantity
        decimal unit_price
    }
    ORDER_STATUS_HISTORY {
        uuid id PK
        uuid order_id FK
        string from_status
        string to_status
        uuid changed_by_user_id
        string changed_by_role
        string reason
        timestamp changed_at
    }
    DELIVERY_OFFERS {
        uuid id PK
        uuid order_id FK
        uuid rider_id FK
        string status
        double distance_km
        boolean batched
        timestamp offered_at
        timestamp expires_at
        timestamp responded_at
        long version
    }
    PAYMENT_EVENTS {
        uuid id PK
        string event_id UK
        uuid order_id FK
        string event_type
        decimal amount
        string payload_hash
        timestamp processed_at
    }
```

> Relationships are enforced with UUID foreign key columns at the application/index level (no JPA `@ManyToOne` lazy-loading graphs, preventing N+1 surprises and keeping locking explicit). `orders` has a unique index on `(customer_id, idempotency_key)`.

---

## 12. API Design Principles

- **Consistent error envelope (`ErrorResponse`):** `timestamp`, `status`, `error`, `code`, `message`, `path`, optional `details` map for validation errors.
- **Idempotency:** `Idempotency-Key` + SHA-256 `request_hash` on `POST /api/orders`; unique `event_id` on `POST /api/payments/webhook`.
- **Evaluator compatibility:** Required contract paths preserved (`/api/orders`, `/api/orders/{id}/status`, `/api/riders/{id}/location`, `/api/riders/{id}/offers`, `/api/riders/{id}/offers/{offerId}/accept`, `/api/orders/{id}/track`, `/api/eval/actors`, `/api/payments/webhook`, `/api/support/ask`, `/docs`).
- **Additive enrichment:** `GET /api/riders/{id}/offers` adds optional restaurant/pickup/drop/ETA/total fields alongside the required `offer_id`/`order_id` contract.
- **No entity leakage:** Controllers accept and return dedicated DTO records only.
- **Rate limiting:** `RateLimitFilter` enforces configurable per-minute limits (`6000` req/min default).

---

## 13. Failure Handling & Trade-Offs

| Scenario | Current Handling | Trade-Off / Note |
|---|---|---|
| **Kafka unavailable / publish fails** | Falls back to bounded `dispatchExecutor` async pool; `OfferTimeoutScheduler` sweeps every 2s | Prioritizes availability over strict broker ordering; DB state remains consistent |
| **Duplicate Kafka message** | `dispatchOrder` locks order and exits if assigned or fresh `PENDING` offer exists | Safe under at-least-once delivery |
| **No rider in radius** | Progressive expansion `2 -> 5 -> 10 km`, records failure reason on order, retries on sweep | Never assigns arbitrarily distant riders |
| **Rider offline or busy after offer** | `acceptOffer` rejects (`409`), cancels offer, triggers immediate reassignment | Prevents ghost deliveries |
| **Forged / replayed payment webhook** | Constant-time `MessageDigest.isEqual` HMAC-SHA256 + 300s timestamp window + raw body check | Unverified or tampered events rejected with `401` |
| **Misconfigured frontend `API_BASE_URL`** | `x-tomato-bff-proxy: 1` loop breaker + 10s upstream timeout | Fails fast with `503` instead of hanging Node.js |
| **LLM unavailable in AI Support** | Grounded rule engine builds answers directly from live DB/tool snapshots | Never fabricates order status or ETA |
| **Rate limiter state** | In-memory filter (`RateLimitFilter`) | Single-node only; horizontal scaling needs Redis-backed limiter (planned) |
| **SSE emitter registry** | In-memory `ConcurrentHashMap` in `SseTrackingService` | Single-node only; multi-instance needs Redis Pub/Sub fan-out (planned) |
| **Menu catalog** | Static frontend presentation catalog layered on backend restaurants | Backend menu/item price source of truth is **planned**, not yet implemented |

---

## 14. Scaling Considerations for 50,000 Orders/Day

- **Traffic estimate:** 50,000 orders/day ≈ `0.6` orders/sec average, ~`3–5` orders/sec at lunch/dinner peak. With ~500 active riders pinging every 5s, location ingestion is ~`100` pings/sec.
- **What scales cleanly today:**
  - Redis GEO writes (`GEOADD` + `ZADD`) and searches (`GEORADIUS`) are `O(log N)`.
  - Conditional JDBC updates on `riders` avoid JPA `@Version` contention on location pings.
  - Batch loading in `DispatchService` (`findAllById`, `findActiveOrdersForRiders`, `countActivePendingOffersByRider`) eliminates N+1 queries.
  - Partial indexes keep 2s sweep queries tiny (`WHERE status = 'PENDING'` and `WHERE status = 'READY' AND assigned_rider_id IS NULL`).
  - Kafka topic has 6 partitions to support horizontal dispatch worker scaling.
- **Future bottlenecks if scaling beyond a single backend instance (planned, not yet implemented):**
  - **SSE fan-out:** Replace in-memory `emittersByOrder` with Redis Pub/Sub or Kafka fan-out across replicas.
  - **Rate limiting:** Move `RateLimitFilter` counters to Redis.
  - **Location write buffering:** Batch-flush PostgreSQL `riders` coordinates less frequently (e.g., every 15–30s) while keeping Redis GEO updated every 5s.
  - **Transactional outbox:** Persist dispatch events in an `outbox_events` table for strict crash-safe Kafka publishing.
  - **Schema migrations:** Replace `spring.jpa.hibernate.ddl-auto=update` with Flyway or Liquibase versioned migrations.
  - **Menu & pricing tables:** Persist restaurant menus server-side so order item prices are validated strictly against DB records rather than request payloads.
