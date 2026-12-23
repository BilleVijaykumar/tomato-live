"use client";

import dynamic from "next/dynamic";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useEffect, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import {
  AlertCircle,
  ArrowLeft,
  Bike,
  Check,
  ChefHat,
  Clock,
  CreditCard,
  Loader2,
  MapPin,
  PackageCheck,
  Radio,
  ShoppingBag,
  Store,
  XCircle,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import { rememberOrderId } from "@/lib/order-store";
import type { OrderResponse, OrderStatus, RestaurantResponse, TrackingEvent } from "@/lib/types";
import { cn, formatCurrency, formatShortId, formatTimeAgo, ORDER_STATUS_META } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { Badge, Card, Skeleton } from "@/components/ui/card";
import { Button } from "@/components/ui/button";

const LiveMap = dynamic(() => import("@/components/tracking/live-map"), {
  ssr: false,
  loading: () => <Skeleton className="h-[380px] w-full rounded-2xl sm:h-[440px]" />,
});

const TIMELINE_STEPS: Array<{
  key: string;
  label: string;
  sublabel: string;
  icon: React.ComponentType<{ className?: string }>;
  matchRank: number;
}> = [
  { key: "PLACED", label: "Order Placed", sublabel: "Received by Tomato Live", icon: ShoppingBag, matchRank: 0 },
  { key: "ACCEPTED", label: "Restaurant Accepted", sublabel: "Order confirmed", icon: Check, matchRank: 1 },
  { key: "PREPARING", label: "Preparing Food", sublabel: "Kitchen in progress", icon: ChefHat, matchRank: 1 },
  { key: "READY", label: "Ready for Pickup", sublabel: "Dispatching nearest rider", icon: Store, matchRank: 2 },
  { key: "PICKED_UP", label: "Rider Picked Up", sublabel: "Live on the way", icon: Bike, matchRank: 3 },
  { key: "DELIVERED", label: "Delivered", sublabel: "Enjoy your meal", icon: PackageCheck, matchRank: 4 },
];

function statusRank(status: OrderStatus): number {
  switch (status) {
    case "PLACED":
      return 0;
    case "ACCEPTED":
      return 1;
    case "READY":
      return 2;
    case "PICKED_UP":
      return 3;
    case "DELIVERED":
      return 4;
    default:
      return -1;
  }
}

export default function OrderTrackingPage() {
  const { id } = useParams<{ id: string }>();
  const { user, loading: authLoading } = useAuth();
  const queryClient = useQueryClient();

  const [sseState, setSseState] = useState<"connecting" | "live" | "closed" | "error">("connecting");
  const [liveStatus, setLiveStatus] = useState<OrderStatus | null>(null);
  const [liveRiderId, setLiveRiderId] = useState<string | null>(null);
  const [liveRiderPos, setLiveRiderPos] = useState<{ lat: number; lng: number } | null>(null);
  const [liveEta, setLiveEta] = useState<number | null>(null);
  const [liveDistanceKm, setLiveDistanceKm] = useState<number | null>(null);
  const [events, setEvents] = useState<TrackingEvent[]>([]);
  const [cancelling, setCancelling] = useState(false);
  const [paying, setPaying] = useState(false);

  useEffect(() => {
    if (id) rememberOrderId(id);
  }, [id]);

  const orderQuery = useQuery<OrderResponse>({
    queryKey: ["order", id],
    enabled: Boolean(user && id),
    queryFn: () => api.orders.getById(id),
  });

  const restaurantQuery = useQuery<RestaurantResponse>({
    queryKey: ["restaurant", orderQuery.data?.restaurant_id],
    enabled: Boolean(user && orderQuery.data?.restaurant_id),
    queryFn: () => api.restaurants.getById(orderQuery.data!.restaurant_id),
  });

  // Subscribe to real backend SSE stream via HttpOnly cookie BFF proxy
  useEffect(() => {
    if (!user || !id) return;

    setSseState("connecting");
    const es = new EventSource(api.orders.trackUrl(id));

    const handleEvent = (raw: MessageEvent<string>) => {
      try {
        const parsed = JSON.parse(raw.data) as TrackingEvent;
        setSseState("live");
        setLiveStatus(parsed.status);
        if (parsed.rider_id) setLiveRiderId(parsed.rider_id);
        if (typeof parsed.lat === "number" && typeof parsed.lng === "number") {
          setLiveRiderPos({ lat: parsed.lat, lng: parsed.lng });
        }
        if (typeof parsed.eta_minutes === "number") setLiveEta(parsed.eta_minutes);
        if (typeof parsed.distance_km === "number") setLiveDistanceKm(parsed.distance_km);

        setEvents((prev) => [parsed, ...prev].slice(0, 25));
        if (parsed.status === "DELIVERED" || parsed.status === "CANCELLED") {
          setSseState("closed");
          void queryClient.invalidateQueries({ queryKey: ["order", id] });
        }
      } catch {
        // ignore keepalive/malformed
      }
    };

    es.addEventListener("snapshot", handleEvent);
    es.addEventListener("status", handleEvent);
    es.addEventListener("rider_assigned", handleEvent);
    es.addEventListener("location", handleEvent);
    es.onopen = () => setSseState("live");
    es.onerror = () => {
      setSseState((prev) => (prev === "closed" ? "closed" : "error"));
    };

    return () => {
      es.close();
    };
  }, [user, id, queryClient]);

  async function handleCancel() {
    setCancelling(true);
    try {
      await api.orders.updateStatus(id, "CANCELLED", "Cancelled from live tracking page");
      toast.success("Order cancelled.");
      await queryClient.invalidateQueries({ queryKey: ["order", id] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not cancel order.");
    } finally {
      setCancelling(false);
    }
  }

  async function handleMockPayment() {
    if (!orderQuery.data) return;
    setPaying(true);
    try {
      await api.dev.confirmMockPayment({
        order_id: orderQuery.data.id,
        amount: Number(orderQuery.data.total),
      });
      toast.success("Mock payment webhook processed!");
      await queryClient.invalidateQueries({ queryKey: ["order", id] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Mock payment failed.");
    } finally {
      setPaying(false);
    }
  }

  if (authLoading || orderQuery.isLoading) {
    return (
      <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6 space-y-6">
        <Skeleton className="h-24 w-full rounded-3xl" />
        <Skeleton className="h-[440px] w-full rounded-3xl" />
      </div>
    );
  }

  if (!user) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <AlertCircle className="mx-auto h-10 w-10 text-[#f04438]" />
        <h1 className="mt-4 font-display text-2xl font-bold text-[#171717]">
          Sign in required
        </h1>
        <p className="mt-2 text-sm text-neutral-500">
          Live tracking streams are authorized per customer, restaurant, rider, or admin.
        </p>
        <Link href={`/login?next=/orders/${id}`} className="mt-6 inline-block">
          <Button>Sign In to Track</Button>
        </Link>
      </div>
    );
  }

  if (orderQuery.isError || !orderQuery.data) {
    const err = orderQuery.error as ApiError | undefined;
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <AlertCircle className="mx-auto h-10 w-10 text-[#f04438]" />
        <h1 className="mt-4 font-display text-2xl font-bold text-[#171717]">
          Unable to load order
        </h1>
        <p className="mt-2 text-sm text-neutral-500">
          {err?.message ?? "Order not found or you don't have permission to view it."}
        </p>
        <Link href="/orders" className="mt-6 inline-block">
          <Button variant="dark">Back to Orders</Button>
        </Link>
      </div>
    );
  }

  const order = orderQuery.data;
  const currentStatus = liveStatus ?? order.status;
  const statusMeta = ORDER_STATUS_META[currentStatus];
  const rank = statusRank(currentStatus);
  const etaMinutes = liveEta ?? order.estimated_eta_minutes ?? null;
  const riderId = liveRiderId ?? order.assigned_rider_id ?? null;
  const canCancel =
    (currentStatus === "PLACED" || currentStatus === "ACCEPTED") &&
    (user.role === "CUSTOMER" || user.role === "RESTAURANT" || user.role === "ADMIN");

  return (
    <div className="mx-auto max-w-7xl px-4 py-8 sm:px-6">
      <div className="flex flex-wrap items-center justify-between gap-3 mb-5">
        <Link
          href="/orders"
          className="inline-flex items-center gap-1.5 text-sm font-semibold text-neutral-600 hover:text-[#171717]"
        >
          <ArrowLeft className="h-4 w-4" /> All orders
        </Link>

        {/* Live SSE Connection Pill */}
        <span
          className={cn(
            "inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs font-semibold",
            sseState === "live"
              ? "border-emerald-200 bg-emerald-50 text-emerald-700"
              : sseState === "connecting"
              ? "border-amber-200 bg-amber-50 text-amber-700"
              : sseState === "closed"
              ? "border-neutral-200 bg-neutral-100 text-neutral-600"
              : "border-red-200 bg-red-50 text-red-700"
          )}
        >
          <Radio className={cn("h-3.5 w-3.5", sseState === "live" && "animate-pulse")} />
          {sseState === "live"
            ? "SSE Live Connected"
            : sseState === "connecting"
            ? "Connecting to stream..."
            : sseState === "closed"
            ? "Stream completed"
            : "Stream disconnected (retrying)"}
        </span>
      </div>

      {/* Top Hero Banner */}
      <Card className="overflow-hidden bg-[#171717] p-6 text-white sm:p-8">
        <div className="flex flex-col justify-between gap-6 md:flex-row md:items-center">
          <div>
            <div className="flex flex-wrap items-center gap-2.5">
              <Badge className={cn("border", statusMeta.badgeClass)}>
                <span className={`h-1.5 w-1.5 rounded-full ${statusMeta.dotClass}`} />
                {statusMeta.label}
              </Badge>
              <span className="font-mono text-xs text-neutral-400">
                Order {formatShortId(order.id)}
              </span>
            </div>
            <h1 className="mt-3 font-display text-2xl font-extrabold sm:text-3xl">
              {statusMeta.description}
            </h1>
            <p className="mt-1.5 text-xs text-neutral-400 font-mono">{order.id}</p>
          </div>

          <div className="flex items-center gap-5 rounded-2xl bg-white/10 px-6 py-4 backdrop-blur-md shrink-0">
            <div>
              <p className="text-[11px] font-semibold uppercase tracking-wider text-neutral-300">
                Est. Arrival
              </p>
              <p className="mt-0.5 flex items-center gap-1.5 font-display text-3xl font-extrabold text-white">
                <Clock className="h-6 w-6 text-[#f04438]" />
                {currentStatus === "DELIVERED"
                  ? "Arrived"
                  : currentStatus === "CANCELLED"
                  ? "—"
                  : etaMinutes !== null
                  ? `${etaMinutes}m`
                  : "Calc..."}
              </p>
            </div>
            {liveDistanceKm !== null && currentStatus !== "DELIVERED" && (
              <>
                <div className="h-10 w-px bg-white/15" />
                <div>
                  <p className="text-[11px] font-semibold uppercase tracking-wider text-neutral-300">
                    Distance
                  </p>
                  <p className="mt-0.5 font-display text-2xl font-bold text-emerald-300">
                    {liveDistanceKm.toFixed(2)} km
                  </p>
                </div>
              </>
            )}
          </div>
        </div>
      </Card>

      {/* Unpaid Payment Callout */}
      {order.payment_status !== "SUCCEEDED" && currentStatus === "PLACED" && (
        <div className="mt-5 flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-amber-200 bg-amber-50 px-5 py-4">
          <div className="text-xs text-amber-900">
            <p className="font-bold">Payment Status: {order.payment_status}</p>
            <p className="mt-0.5">
              Restaurant acceptance is blocked until the signed payment webhook confirms{" "}
              <strong>{formatCurrency(order.total)}</strong>.
            </p>
          </div>
          <Button size="sm" variant="fresh" onClick={handleMockPayment} disabled={paying}>
            {paying ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <CreditCard className="h-3.5 w-3.5" />}
            Confirm Mock Payment (Dev)
          </Button>
        </div>
      )}

      {/* Main Split Grid */}
      <div className="mt-6 grid gap-6 lg:grid-cols-3">
        {/* Map + Timeline */}
        <div className="space-y-6 lg:col-span-2">
          <Card className="p-3">
            <LiveMap
              restaurant={
                restaurantQuery.data
                  ? { lat: restaurantQuery.data.lat, lng: restaurantQuery.data.lng }
                  : null
              }
              restaurantName={restaurantQuery.data?.name}
              customer={{ lat: order.delivery_lat, lng: order.delivery_lng }}
              rider={liveRiderPos}
            />
            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 px-2 text-xs text-neutral-500">
              <div className="flex flex-wrap items-center gap-4">
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-3 rounded-sm bg-[#171717]" /> Restaurant
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-3 rounded-full bg-[#f04438]" /> Live Rider
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-3 w-3 rounded-full bg-[#16a34a]" /> Delivery Point
                </span>
              </div>
              {liveRiderPos ? (
                <span className="font-mono text-[11px]">
                  Rider GPS: {liveRiderPos.lat.toFixed(5)}, {liveRiderPos.lng.toFixed(5)}
                </span>
              ) : (
                <span className="text-[11px]">Awaiting live rider GPS ping</span>
              )}
            </div>
          </Card>

          {/* 6-Step Progress Timeline */}
          <Card className="p-6">
            <h2 className="font-display text-base font-bold text-[#171717]">Delivery Progress</h2>
            {currentStatus === "CANCELLED" ? (
              <div className="mt-4 flex items-center gap-3 rounded-2xl bg-neutral-100 p-4 text-sm text-neutral-700">
                <XCircle className="h-5 w-5 text-red-500 shrink-0" />
                <div>
                  <p className="font-bold">Order Cancelled</p>
                  <p className="text-xs text-neutral-500">
                    {order.cancellation_reason || "No cancellation reason provided."}
                  </p>
                </div>
              </div>
            ) : (
              <div className="mt-5 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                {TIMELINE_STEPS.map((step) => {
                  const done = rank > step.matchRank || (currentStatus === "DELIVERED" && step.key === "DELIVERED");
                  const active =
                    rank === step.matchRank &&
                    currentStatus !== "DELIVERED" &&
                    !(step.key === "PREPARING" && rank < 1);
                  return (
                    <div
                      key={step.key}
                      className={cn(
                        "flex items-start gap-3 rounded-2xl border p-3.5 transition",
                        done
                          ? "border-emerald-200 bg-emerald-50/70"
                          : active
                          ? "border-[#f04438]/40 bg-[#fef3f2]"
                          : "border-neutral-100 bg-[#fafaf8]"
                      )}
                    >
                      <span
                        className={cn(
                          "flex h-9 w-9 shrink-0 items-center justify-center rounded-xl",
                          done
                            ? "bg-[#16a34a] text-white"
                            : active
                            ? "bg-[#f04438] text-white"
                            : "bg-neutral-200/70 text-neutral-500"
                        )}
                      >
                        <step.icon className="h-4 w-4" />
                      </span>
                      <div className="min-w-0">
                        <p className="text-xs font-bold text-[#171717]">{step.label}</p>
                        <p className="mt-0.5 text-[11px] text-neutral-500">{step.sublabel}</p>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </Card>
        </div>

        {/* Right Info Rail */}
        <div className="space-y-6">
          {/* Rider Info (Strictly Real API Data) */}
          <Card className="p-5">
            <h3 className="flex items-center gap-2 font-display text-sm font-bold text-[#171717]">
              <Bike className="h-4 w-4 text-[#f04438]" /> Assigned Rider
            </h3>
            {riderId ? (
              <div className="mt-3 space-y-2 text-xs">
                <p className="font-mono font-semibold text-[#171717] break-all">{riderId}</p>
                <p className="text-neutral-500">
                  Rider name & phone are not exposed to customers by the current backend API. Live
                  coordinates stream over SSE when the rider is online.
                </p>
              </div>
            ) : (
              <p className="mt-3 text-xs text-neutral-500">
                No rider assigned yet. Automatic Kafka dispatch starts as soon as the restaurant
                marks the order <strong>READY</strong>.
              </p>
            )}
          </Card>

          {/* Restaurant & Items */}
          <Card className="p-5">
            <h3 className="flex items-center gap-2 font-display text-sm font-bold text-[#171717]">
              <Store className="h-4 w-4 text-[#171717]" /> Order Details
            </h3>
            <p className="mt-2 text-xs font-semibold text-[#171717]">
              {restaurantQuery.data?.name ?? `Restaurant ${formatShortId(order.restaurant_id)}`}
            </p>
            <p className="mt-1 flex items-center gap-1 text-[11px] text-neutral-500">
              <MapPin className="h-3.5 w-3.5 text-[#f04438]" />
              {order.delivery_address || `${order.delivery_lat.toFixed(4)}, ${order.delivery_lng.toFixed(4)}`}
            </p>

            {order.items && order.items.length > 0 && (
              <div className="mt-4 space-y-2 border-t border-neutral-100 pt-3 text-xs">
                {order.items.map((item, idx) => (
                  <div key={idx} className="flex justify-between">
                    <span className="text-neutral-700">
                      {item.quantity}× {item.name}
                    </span>
                    <span className="font-semibold text-[#171717]">
                      {formatCurrency(item.unitPrice * item.quantity)}
                    </span>
                  </div>
                ))}
              </div>
            )}

            <div className="mt-4 flex justify-between border-t border-neutral-100 pt-3 text-sm font-extrabold text-[#171717]">
              <span>Total</span>
              <span>{formatCurrency(order.total)}</span>
            </div>

            {canCancel && (
              <Button
                variant="danger"
                size="sm"
                onClick={handleCancel}
                disabled={cancelling}
                className="mt-4 w-full"
              >
                {cancelling && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                Cancel Order
              </Button>
            )}
          </Card>

          {/* Live SSE Event Log */}
          <Card className="p-5">
            <h3 className="font-display text-sm font-bold text-[#171717]">
              Live SSE Stream ({events.length})
            </h3>
            <div className="mt-3 max-h-64 space-y-2 overflow-y-auto pr-1">
              {events.length === 0 ? (
                <p className="text-xs text-neutral-400">Waiting for events from backend stream...</p>
              ) : (
                events.map((ev, idx) => (
                  <div
                    key={`${ev.timestamp}-${idx}`}
                    className="rounded-xl bg-[#fafaf8] border border-neutral-100 px-3 py-2 text-[11px]"
                  >
                    <div className="flex items-center justify-between font-semibold text-[#171717]">
                      <span className="uppercase tracking-wide text-[#f04438]">{ev.event_type}</span>
                      <span className="text-neutral-400 font-normal">
                        {formatTimeAgo(ev.timestamp)}
                      </span>
                    </div>
                    <p className="mt-0.5 text-neutral-600">
                      {ev.message || `Status: ${ev.status}`}
                      {typeof ev.eta_minutes === "number" ? ` • ETA ${ev.eta_minutes}m` : ""}
                    </p>
                  </div>
                ))
              )}
            </div>
          </Card>
        </div>
      </div>
    </div>
  );
}
