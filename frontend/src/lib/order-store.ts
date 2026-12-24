const STORAGE_KEY = "tomato_live_tracked_order_ids";
const RIDER_ORDERS_KEY_PREFIX = "tomato_live_rider_active_orders_";

export function getTrackedOrderIds(): string[] {
  if (typeof window === "undefined") return [];
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.filter((id): id is string => typeof id === "string") : [];
  } catch {
    return [];
  }
}

export function rememberOrderId(orderId: string): void {
  if (typeof window === "undefined" || !orderId) return;
  const existing = getTrackedOrderIds().filter((id) => id !== orderId);
  const next = [orderId, ...existing].slice(0, 50);
  try {
    window.localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
  } catch {
    // ignore storage errors
  }
}

export function getRiderActiveOrderIds(riderId: string): string[] {
  if (typeof window === "undefined" || !riderId) return [];
  try {
    const raw = window.localStorage.getItem(RIDER_ORDERS_KEY_PREFIX + riderId);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.filter((id): id is string => typeof id === "string") : [];
  } catch {
    return [];
  }
}

export function addRiderActiveOrderId(riderId: string, orderId: string): string[] {
  const existing = getRiderActiveOrderIds(riderId).filter((id) => id !== orderId);
  const next = [orderId, ...existing].slice(0, 20);
  try {
    window.localStorage.setItem(RIDER_ORDERS_KEY_PREFIX + riderId, JSON.stringify(next));
  } catch {
    // ignore
  }
  return next;
}

export function removeRiderActiveOrderId(riderId: string, orderId: string): string[] {
  const next = getRiderActiveOrderIds(riderId).filter((id) => id !== orderId);
  try {
    window.localStorage.setItem(RIDER_ORDERS_KEY_PREFIX + riderId, JSON.stringify(next));
  } catch {
    // ignore
  }
  return next;
}
