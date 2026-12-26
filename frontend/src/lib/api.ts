import type {
  AcceptOfferResponse,
  ApiErrorPayload,
  AuthSessionUser,
  CreateOrderRequest,
  EvalActorsResponse,
  LocationUpdateResponse,
  OrderHistoryResponse,
  OrderResponse,
  OrderStatus,
  RestaurantResponse,
  RiderOffersResponse,
  RiderResponse,
  Role,
  SupportAskResponse,
} from "./types";

export class ApiError extends Error {
  status: number;
  code: string;
  details?: Record<string, string>;

  constructor(status: number, code: string, message: string, details?: Record<string, string>) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

function toFriendlyMessage(
  status: number,
  code?: string,
  serverMessage?: string,
  details?: Record<string, string>,
  path?: string
): string {
  if (
    status === 0 ||
    status === 502 ||
    status === 503 ||
    status === 504 ||
    code === "NETWORK_ERROR" ||
    code === "BACKEND_UNAVAILABLE"
  ) {
    return "We are unable to connect right now. Please try again shortly.";
  }
  if (status >= 500) {
    return "Something went wrong on our end. Please try again shortly.";
  }
  if (status === 429 || code === "RATE_LIMIT_EXCEEDED") {
    return "Too many requests right now. Please wait a moment and try again.";
  }
  if (status === 401) {
    if (code === "INVALID_CREDENTIALS" || path === "/api/auth/login") {
      return "Invalid email or password.";
    }
    if (code === "TOKEN_EXPIRED" || code === "SESSION_EXPIRED") {
      return "Your session has expired. Please sign in again.";
    }
    return "Your session has expired or you are signed out. Please sign in again.";
  }
  if (code === "EMAIL_ALREADY_EXISTS") return "This email is already registered. Please sign in instead.";
  if (code === "ACCOUNT_NOT_FOUND") return "No account was found for that email address.";
  if (code === "ROLE_MISMATCH") return "This account does not have access to the selected role.";
  if (code === "ADMIN_REGISTRATION_FORBIDDEN") {
    return "That account type is not available for public registration.";
  }
  if (code === "VALIDATION_ERROR" && details && Object.keys(details).length > 0) {
    const first = Object.values(details).find((v) => typeof v === "string" && v.trim().length > 0);
    if (first) return first;
  }
  if (code === "PAYMENT_REQUIRED") {
    return "Payment must be completed before the restaurant can accept this order.";
  }
  if (code === "RESTAURANT_CLOSED") {
    return "This restaurant is currently closed and not accepting orders.";
  }
  if (code === "RESTAURANT_NOT_FOUND") {
    return "The selected restaurant is no longer available.";
  }
  if (code === "TOTAL_MISMATCH") {
    return "Your cart total changed. Please review your order and try again.";
  }
  if (code === "INVALID_ORDER") {
    return "Please check your order items and quantities and try again.";
  }
  if (code === "INVALID_COORDINATES") {
    return "Please select a valid delivery location.";
  }
  if (code === "MISSING_IDEMPOTENCY_KEY" || code === "INVALID_IDEMPOTENCY_KEY") {
    return "Could not submit your order safely. Please refresh and try again.";
  }
  if (code === "IDEMPOTENCY_KEY_CONFLICT") {
    return "Your cart changed since the last attempt. Please review and place your order again.";
  }
  if (code === "OFFER_EXPIRED") return "This delivery offer has expired.";
  if (code === "ORDER_ALREADY_ASSIGNED") return "This order has already been accepted by another rider.";
  if (code === "RIDER_UNAVAILABLE") return "You are currently unavailable to accept offers.";
  if (code === "RIDER_CAPACITY_EXCEEDED") return "You have reached your maximum active deliveries.";
  if (serverMessage && !/internal|exception|sql|stack|localhost|http:\/\/|https:\/\/|\/api\//i.test(serverMessage)) {
    return serverMessage;
  }
  if (status === 403) return "You do not have permission to perform this action.";
  if (status === 404) return "We couldn't find what you were looking for.";
  return "Unable to complete your request. Please try again.";
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      headers,
      credentials: "same-origin",
      cache: "no-store",
    });
  } catch {
    throw new ApiError(0, "NETWORK_ERROR", "We are unable to connect right now. Please try again shortly.");
  }

  const text = await response.text();
  let parsed: unknown = null;
  if (text) {
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = null;
    }
  }

  if (!response.ok) {
    const err = (parsed ?? {}) as ApiErrorPayload;
    throw new ApiError(
      response.status,
      err.code ?? "API_ERROR",
      toFriendlyMessage(response.status, err.code, err.message, err.details, path),
      err.details
    );
  }

  return parsed as T;
}

export const api = {
  // Auth (via HttpOnly cookie BFF routes)
  auth: {
    session: () => request<{ authenticated: boolean; user: AuthSessionUser | null }>("/api/auth/session"),
    login: (payload: { email: string; password: string }) =>
      request<{ user: AuthSessionUser }>("/api/auth/login", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
    register: (payload: {
      name: string;
      email: string;
      password: string;
      role: Exclude<Role, "ADMIN">;
      restaurantName?: string;
      lat?: number;
      lng?: number;
      capacity?: number;
    }) =>
      request<{ user: AuthSessionUser }>("/api/auth/register", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
    logout: () => request<{ ok: boolean }>("/api/auth/logout", { method: "POST" }),
  },

  // Restaurants
  restaurants: {
    list: () => request<RestaurantResponse[]>("/api/backend/restaurants"),
    getById: (id: string) => request<RestaurantResponse>(`/api/backend/restaurants/${id}`),
    create: (payload: { name: string; lat: number; lng: number; address?: string; avgPrepMinutes?: number }) =>
      request<RestaurantResponse>("/api/backend/restaurants", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
  },

  // Orders
  orders: {
    list: () => request<OrderResponse[]>("/api/backend/orders"),
    create: (payload: CreateOrderRequest, idempotencyKey: string) =>
      request<OrderResponse>("/api/backend/orders", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: JSON.stringify(payload),
      }),
    getById: (id: string) => request<OrderResponse>(`/api/backend/orders/${id}`),
    getHistory: (id: string) => request<OrderHistoryResponse[]>(`/api/backend/orders/${id}/history`),
    updateStatus: (id: string, status: OrderStatus, reason?: string) =>
      request<OrderResponse>(`/api/backend/orders/${id}/status`, {
        method: "POST",
        body: JSON.stringify({ status, reason }),
      }),
    trackUrl: (id: string) => `/api/backend/orders/${encodeURIComponent(id)}/track`,
  },

  // Riders & Dispatch
  riders: {
    getById: (id: string) => request<RiderResponse>(`/api/backend/riders/${id}`),
    updateAvailability: (id: string, available: boolean) =>
      request<RiderResponse>(`/api/backend/riders/${id}/availability`, {
        method: "PATCH",
        body: JSON.stringify({ available }),
      }),
    updateCapacity: (id: string, capacity: number) =>
      request<RiderResponse>(`/api/backend/riders/${id}/capacity`, {
        method: "PATCH",
        body: JSON.stringify({ capacity }),
      }),
    updateLocation: (id: string, payload: { lat: number; lng: number; speed_kmh?: number; heading?: number }) =>
      request<LocationUpdateResponse>(`/api/backend/riders/${id}/location`, {
        method: "POST",
        body: JSON.stringify(payload),
      }),
    goOffline: (id: string) =>
      request<{ rider_id: string; online: boolean }>(`/api/backend/riders/${id}/location`, {
        method: "DELETE",
      }),
    getOffers: (id: string) => request<RiderOffersResponse>(`/api/backend/riders/${id}/offers`),
    acceptOffer: (riderId: string, offerId: string) =>
      request<AcceptOfferResponse>(`/api/backend/riders/${riderId}/offers/${offerId}/accept`, {
        method: "POST",
      }),
    rejectOffer: (riderId: string, offerId: string) =>
      request<{ offer_id: string; status: string }>(`/api/backend/riders/${riderId}/offers/${offerId}/reject`, {
        method: "POST",
      }),
  },

  // AI Customer Support
  support: {
    ask: (payload: { order_id?: string | null; question: string }) =>
      request<SupportAskResponse>("/api/backend/support/ask", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
  },

  // Dev-only clearly labelled server-signed mock payment webhook relay
  dev: {
    confirmMockPayment: (payload: { order_id: string; amount: number }) =>
      request<{ status: string; payment_status: string; event_id: string }>("/api/dev/confirm-payment", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
    createEvalActors: (payload: {
      riders: number;
      restaurants: number;
      customers: number;
      near: { lat: number; lng: number };
      rider_capacity: number;
    }) =>
      request<EvalActorsResponse>("/api/backend/eval/actors", {
        method: "POST",
        body: JSON.stringify(payload),
      }),
  },
};
