import { clsx, type ClassValue } from "clsx";
import { twMerge } from "tailwind-merge";
import type { OrderStatus } from "./types";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isUuid(value: string | undefined | null): boolean {
  return typeof value === "string" && UUID_REGEX.test(value.trim());
}

export function isDemoId(value: string | undefined | null): boolean {
  return typeof value === "string" && value.startsWith("demo-");
}

export function formatCurrency(amount: number | string | undefined | null): string {
  const num = Number(amount ?? 0);
  if (Number.isNaN(num)) return "₹0.00";
  return new Intl.NumberFormat("en-IN", {
    style: "currency",
    currency: "INR",
    minimumFractionDigits: num % 1 === 0 ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(num);
}

export function formatShortId(id: string | undefined | null): string {
  if (!id) return "—";
  return id.length > 10 ? `#${id.slice(0, 8).toUpperCase()}` : `#${id.toUpperCase()}`;
}

export function formatTimeAgo(iso: string | undefined | null): string {
  if (!iso) return "—";
  const diffMs = Date.now() - new Date(iso).getTime();
  const seconds = Math.max(0, Math.floor(diffMs / 1000));
  if (seconds < 5) return "just now";
  if (seconds < 60) return `${seconds}s ago`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  return new Date(iso).toLocaleDateString("en-IN", { day: "numeric", month: "short" });
}

export function generateIdempotencyKey(prefix = "web"): string {
  if (typeof crypto !== "undefined" && "randomUUID" in crypto) {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export const ORDER_STATUS_META: Record<
  OrderStatus,
  { label: string; badgeClass: string; dotClass: string; description: string }
> = {
  PLACED: {
    label: "Order Placed",
    badgeClass: "bg-amber-50 text-amber-700 border-amber-200",
    dotClass: "bg-amber-500",
    description: "Waiting for payment confirmation and restaurant acceptance.",
  },
  ACCEPTED: {
    label: "Accepted & Preparing",
    badgeClass: "bg-sky-50 text-sky-700 border-sky-200",
    dotClass: "bg-sky-500",
    description: "The kitchen has accepted your order and is preparing your food.",
  },
  READY: {
    label: "Ready for Pickup",
    badgeClass: "bg-violet-50 text-violet-700 border-violet-200",
    dotClass: "bg-violet-500",
    description: "Food is packed and ready. Dispatching the nearest rider.",
  },
  PICKED_UP: {
    label: "Out for Delivery",
    badgeClass: "bg-[#fef3f2] text-[#d92d20] border-[#fecdca]",
    dotClass: "bg-[#f04438]",
    description: "Your rider has picked up the order and is heading to you.",
  },
  DELIVERED: {
    label: "Delivered",
    badgeClass: "bg-[#f0fdf4] text-[#15803d] border-[#bbf7d0]",
    dotClass: "bg-[#16a34a]",
    description: "Order delivered. Enjoy your meal!",
  },
  CANCELLED: {
    label: "Cancelled",
    badgeClass: "bg-neutral-100 text-neutral-600 border-neutral-200",
    dotClass: "bg-neutral-400",
    description: "This order has been cancelled.",
  },
};

export function formatDelayReason(reason: string | undefined | null): string {
  if (!reason) return "None";
  return reason
    .toLowerCase()
    .split("_")
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(" ");
}
