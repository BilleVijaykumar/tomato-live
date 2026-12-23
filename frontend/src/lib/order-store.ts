const STORAGE_KEY = "tomato_live_tracked_order_ids";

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
