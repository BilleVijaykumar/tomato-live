# Tomato Live — Frontend

Modern, production-quality food delivery web application built with **Next.js (App Router)**, **TypeScript**, **Tailwind CSS v4**, **Framer Motion**, **TanStack React Query**, **React Hook Form + Zod**, and **Leaflet**.

Designed as a separate app integrated cleanly with the existing **Tomato Live** Spring Boot backend (`../tomato-live`).

---

## Architecture & Security Highlights

- **HttpOnly Cookie BFF Proxy (`/api/auth/*`, `/api/backend/[...path]`)**:
  - JWT access tokens from Spring Boot are stored exclusively inside **`HttpOnly; SameSite=Lax`** cookies — never in `localStorage`.
  - Next.js server routes forward `Authorization: Bearer <token>` to `${NEXT_PUBLIC_API_BASE_URL}/api/...`.
  - **Transparent SSE Streaming**: `GET /api/backend/orders/{id}/track` streams `text/event-stream` straight from Spring Boot with zero buffering, so native `EventSource` works securely with HttpOnly cookies.
- **Server-Side Mock Payment Relay (`/api/dev/confirm-payment`)**:
  - Signs HMAC-SHA256 `X-Signature` payment webhooks strictly server-side using `PAYMENT_WEBHOOK_SECRET` (gated by `ENABLE_MOCK_PAYMENT=true`). Zero secrets are ever bundled into browser JavaScript.

---

## Quick Start

```bash
cp .env.example .env.local
npm install
npm run dev
```

Open `http://localhost:3000`.

### Environment Variables

| Variable | Description |
| --- | --- |
| `NEXT_PUBLIC_API_BASE_URL` | Spring Boot backend URL (e.g. `http://localhost:8080`) |
| `ENABLE_MOCK_PAYMENT` | Server-only toggle for dev/demo mock payment confirmation (`true`/`false`) |
| `PAYMENT_WEBHOOK_SECRET` | Server-only HMAC secret matching backend `PAYMENT_WEBHOOK_SECRET` |

---

## Pages Built

- **`/`** — Hero, search bar, circular food categories, featured restaurants, popular dishes, launch offers
- **`/restaurants`** — Search, cuisine filters, rating/ETA/open-now filters, sorting
- **`/restaurants/[id]`** — Banner, category tabs, item cards with Add/`-`/`+`, sticky cart summary
- **`/cart`** — Cart management, transparent price breakdown matching backend `sum(qty * unit_price)`, idempotent `POST /api/orders` checkout, and clearly labelled mock payment confirmation
- **`/orders` & `/orders/[id]`** — Live SSE tracking (`snapshot`, `status`, `rider_assigned`, `location`), interactive Leaflet OpenStreetMap with animated rider marker & polyline route, 6-step delivery progress timeline, dynamic ETA, live SSE event feed, cancel action
- **`/restaurant`** — Restaurant console: KPI cards, order UUID lookup, accept order, mark `READY` (triggers Kafka dispatch), cancel
- **`/rider`** — Rider hub: real browser Geolocation 5s GPS streaming toggle, availability toggle, live offers polling (`3s`) with countdown timer, accept/reject, mark `PICKED_UP` / `DELIVERED`
- **`/admin`** — Admin console: live restaurants table, Order UUID inspector, Rider capacity manager, eval actor helper
- **`/login` & `/register`** — React Hook Form + Zod validated auth flows (`CUSTOMER`, `RESTAURANT`, `RIDER`)
- **Floating `Tomato AI Assistant`** — Connected live to `POST /api/support/ask` showing grounded badges, status, ETA, delay reason classification, and backend tool trace.

---

## Honest Backend Contract Notes

To avoid fabricating data where the Spring Boot backend does not expose a list endpoint:
- **No `GET /api/orders` list-all endpoint**: Dashboards refresh real live data from `GET /api/orders/{id}` for orders created/opened in this browser or looked up by UUID.
- **No `GET /api/riders` list-all endpoint**: Admin dashboard shows `N/A` for fleet totals and provides a live Rider UUID inspector (`GET /api/riders/{id}`, `PATCH /api/riders/{id}/capacity`).
- **No `/menu` endpoint**: Menu items come from a curated catalog mapped to real backend `restaurant.id`s and are sent accurately as `items` to `POST /api/orders`.
- **No rider name/phone on customer order view**: Tracking page displays the real `assigned_rider_id` and live SSE coordinates without inventing fake contact details.
