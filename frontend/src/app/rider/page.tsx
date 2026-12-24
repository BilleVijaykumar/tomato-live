"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import {
  Bike,
  Check,
  Clock,
  ExternalLink,
  Loader2,
  MapPin,
  Navigation,
  Power,
  RefreshCw,
  Search,
  X,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import {
  addRiderActiveOrderId,
  getRiderActiveOrderIds,
  rememberOrderId,
  removeRiderActiveOrderId,
} from "@/lib/order-store";
import type { OrderResponse } from "@/lib/types";
import { formatCurrency, formatShortId, ORDER_STATUS_META } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { Badge, Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export default function RiderDashboardPage() {
  const { user, loading } = useAuth();
  const queryClient = useQueryClient();
  const riderId = user?.actorId ?? "";

  const [streamingGps, setStreamingGps] = useState(false);
  const [lastCoords, setLastCoords] = useState<{ lat: number; lng: number; at: string } | null>(null);
  const [geoError, setGeoError] = useState<string | null>(null);
  const [activeOrderIds, setActiveOrderIds] = useState<string[]>([]);
  const [orderLookupId, setOrderLookupId] = useState("");
  const [busyId, setBusyId] = useState<string | null>(null);
  const intervalRef = useRef<ReturnType<typeof setInterval> | null>(null);

  useEffect(() => {
    if (riderId) {
      setActiveOrderIds(getRiderActiveOrderIds(riderId));
    }
  }, [riderId]);

  const riderQuery = useQuery({
    queryKey: ["rider-profile", riderId],
    enabled: Boolean(user && (user.role === "RIDER" || user.role === "ADMIN") && riderId),
    queryFn: () => api.riders.getById(riderId),
    refetchInterval: 5000,
  });

  const offersQuery = useQuery({
    queryKey: ["rider-offers", riderId],
    enabled: Boolean(user && (user.role === "RIDER" || user.role === "ADMIN") && riderId),
    queryFn: () => api.riders.getOffers(riderId),
    refetchInterval: 3000,
  });

  const activeOrdersQuery = useQuery<OrderResponse[]>({
    queryKey: ["rider-active-orders", riderId, activeOrderIds.join(",")],
    enabled: Boolean(user && riderId && activeOrderIds.length > 0),
    queryFn: async () => {
      const results = await Promise.allSettled(
        activeOrderIds.map((id) => api.orders.getById(id))
      );
      return results
        .filter((r): r is PromiseFulfilledResult<OrderResponse> => r.status === "fulfilled")
        .map((r) => r.value);
    },
    refetchInterval: 5000,
  });

  // Real browser Geolocation API pings every 5 seconds when online (zero fake prod coordinates!)
  useEffect(() => {
    if (!streamingGps || !riderId) {
      if (intervalRef.current) {
        clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
      return;
    }

    const sendPing = () => {
      if (!navigator.geolocation) {
        setGeoError("Geolocation API is not supported in this browser.");
        setStreamingGps(false);
        return;
      }
      navigator.geolocation.getCurrentPosition(
        async (pos) => {
          setGeoError(null);
          const { latitude: lat, longitude: lng, speed } = pos.coords;
          try {
            const res = await api.riders.updateLocation(riderId, {
              lat,
              lng,
              speed_kmh: speed ? Number((speed * 3.6).toFixed(1)) : undefined,
            });
            setLastCoords({ lat: res.lat, lng: res.lng, at: res.recordedAt });
            void queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] });
          } catch (err) {
            setGeoError(err instanceof ApiError ? err.message : "Failed to send GPS ping.");
          }
        },
        (err) => {
          setGeoError(`Location permission error: ${err.message}`);
          setStreamingGps(false);
        },
        { enableHighAccuracy: true, timeout: 10000, maximumAge: 2000 }
      );
    };

    sendPing();
    intervalRef.current = setInterval(sendPing, 5000);

    return () => {
      if (intervalRef.current) {
        clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
    };
  }, [streamingGps, riderId, queryClient]);

  async function toggleAvailability() {
    if (!riderQuery.data) return;
    const next = !riderQuery.data.available;
    try {
      await api.riders.updateAvailability(riderId, next);
      toast.success(next ? "Marked available for offers" : "Paused incoming offers");
      await queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not update availability.");
    }
  }

  async function handleAccept(offerId: string, orderId: string) {
    setBusyId(offerId);
    try {
      await api.riders.acceptOffer(riderId, offerId);
      rememberOrderId(orderId);
      setActiveOrderIds(addRiderActiveOrderId(riderId, orderId));
      toast.success("Offer accepted! Head to restaurant for pickup.");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-active-orders", riderId] }),
      ]);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not accept offer.");
      void queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] });
    } finally {
      setBusyId(null);
    }
  }

  async function handleReject(offerId: string) {
    setBusyId(offerId);
    try {
      await api.riders.rejectOffer(riderId, offerId);
      toast.info("Offer rejected; order reassigned.");
      await queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not reject offer.");
    } finally {
      setBusyId(null);
    }
  }

  async function handleLoadOrder(e: React.FormEvent) {
    e.preventDefault();
    const id = orderLookupId.trim();
    if (!id) return;
    try {
      const order = await api.orders.getById(id);
      rememberOrderId(order.id);
      setActiveOrderIds(addRiderActiveOrderId(riderId, order.id));
      setOrderLookupId("");
      toast.success(`Loaded assigned order ${formatShortId(order.id)}.`);
      await queryClient.invalidateQueries({ queryKey: ["rider-active-orders", riderId] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not load order.");
    }
  }

  async function updateDelivery(orderId: string, status: "PICKED_UP" | "DELIVERED") {
    setBusyId(orderId);
    try {
      await api.orders.updateStatus(orderId, status);
      toast.success(`Order marked ${status}`);
      if (status === "DELIVERED") {
        setActiveOrderIds(removeRiderActiveOrderId(riderId, orderId));
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-active-orders", riderId] }),
      ]);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Status update failed.");
    } finally {
      setBusyId(null);
    }
  }

  if (loading) return <div className="p-16 text-center text-sm text-neutral-400">Loading...</div>;

  if (!user || user.role !== "RIDER") {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <Bike className="mx-auto h-12 w-12 text-[#f04438]" />
        <h1 className="mt-4 font-display text-2xl font-extrabold text-[#171717]">Rider Hub</h1>
        <p className="mt-2 text-sm text-neutral-500">
          Sign in with a <strong>RIDER</strong> account to stream live GPS locations every 5
          seconds and accept delivery offers.
        </p>
        <Link href="/login?next=/rider" className="mt-6 inline-block">
          <Button>Sign In as Rider</Button>
        </Link>
      </div>
    );
  }

  const rider = riderQuery.data;
  const offers = offersQuery.data?.offers ?? [];
  const activeOrders = activeOrdersQuery.data ?? [];

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <span className="text-xs font-bold uppercase tracking-wider text-[#f04438]">
            Rider Operations
          </span>
          <h1 className="mt-1 font-display text-3xl font-extrabold text-[#171717]">
            {rider?.name || "Rider Hub"}
          </h1>
          <p className="mt-0.5 font-mono text-xs text-neutral-500">Rider ID: {riderId}</p>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button
            variant={streamingGps ? "fresh" : "dark"}
            onClick={() => setStreamingGps((s) => !s)}
          >
            <Navigation className={streamingGps ? "h-4 w-4 animate-pulse" : "h-4 w-4"} />
            {streamingGps ? "GPS Online (5s pings)" : "Go Online (Start GPS)"}
          </Button>
          <Button variant="outline" onClick={() => void toggleAvailability()}>
            <Power className="h-4 w-4" />
            {rider?.available ? "Available" : "Paused"}
          </Button>
        </div>
      </div>

      {geoError && (
        <div className="mt-4 rounded-2xl border border-red-200 bg-red-50 px-4 py-3 text-xs text-red-700">
          {geoError}
        </div>
      )}

      {/* Stats */}
      <div className="mt-6 grid gap-4 sm:grid-cols-3">
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Connection Status</p>
          <p className="mt-2 flex items-center gap-2 font-display text-2xl font-extrabold text-[#171717]">
            <span
              className={`h-3 w-3 rounded-full ${
                rider?.online || streamingGps ? "bg-[#16a34a] animate-pulse" : "bg-neutral-300"
              }`}
            />
            {rider?.online || streamingGps ? "Online" : "Offline"}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Active Carrying Load</p>
          <p className="mt-2 font-display text-2xl font-extrabold text-[#171717]">
            {rider ? `${rider.activeOrderCount} / ${rider.capacity}` : "—"}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Last Live GPS Ping</p>
          <p className="mt-2 flex items-center gap-1.5 font-mono text-xs font-semibold text-[#171717]">
            <MapPin className="h-4 w-4 text-[#f04438]" />
            {lastCoords
              ? `${lastCoords.lat.toFixed(5)}, ${lastCoords.lng.toFixed(5)}`
              : rider?.lat && rider?.lng
              ? `${rider.lat.toFixed(5)}, ${rider.lng.toFixed(5)}`
              : "No ping yet"}
          </p>
        </Card>
      </div>

      {/* Delivery Offers */}
      <section className="mt-8">
        <div className="flex items-center justify-between">
          <h2 className="font-display text-xl font-bold text-[#171717]">
            Available Delivery Offers ({offers.length})
          </h2>
          <Button size="sm" variant="ghost" onClick={() => void offersQuery.refetch()}>
            <RefreshCw className="h-4 w-4" /> Poll now
          </Button>
        </div>

        {offers.length === 0 ? (
          <Card className="mt-4 p-10 text-center">
            <Bike className="mx-auto h-10 w-10 text-neutral-300" />
            <p className="mt-3 text-sm font-semibold text-neutral-700">No pending offers</p>
            <p className="mt-1 text-xs text-neutral-500">
              Keep GPS online to be selected by the nearest-rider Kafka dispatch engine.
            </p>
          </Card>
        ) : (
          <div className="mt-4 grid gap-4 md:grid-cols-2">
            {offers.map((offer) => {
              const secsLeft = Math.max(
                0,
                Math.floor((new Date(offer.expires_at).getTime() - Date.now()) / 1000)
              );
              const busy = busyId === offer.offer_id;
              return (
                <Card key={offer.offer_id} className="border-[#f04438]/30 p-5 shadow-md">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <Badge className="border-[#fecdca] bg-[#fef3f2] text-[#d92d20]">
                        New Dispatch Offer
                      </Badge>
                      <h3 className="mt-2 font-mono text-sm font-bold text-[#171717]">
                        Order {formatShortId(offer.order_id)}
                      </h3>
                      <p className="mt-0.5 text-xs text-neutral-500">
                        {offer.distance_km.toFixed(2)} km away
                        {offer.batched ? " • Batched route" : ""}
                      </p>
                    </div>
                    <span className="inline-flex items-center gap-1 rounded-full bg-[#171717] px-2.5 py-1 text-xs font-bold text-white">
                      <Clock className="h-3 w-3 text-[#f04438]" />
                      {secsLeft}s left
                    </span>
                  </div>

                  <div className="mt-5 flex gap-2">
                    <Button
                      className="flex-1"
                      variant="fresh"
                      disabled={busy}
                      onClick={() => void handleAccept(offer.offer_id, offer.order_id)}
                    >
                      {busy ? <Loader2 className="h-4 w-4 animate-spin" /> : <Check className="h-4 w-4" />}
                      Accept
                    </Button>
                    <Button
                      variant="danger"
                      disabled={busy}
                      onClick={() => void handleReject(offer.offer_id)}
                    >
                      <X className="h-4 w-4" /> Reject
                    </Button>
                  </div>
                </Card>
              );
            })}
          </div>
        )}
      </section>

      {/* Active Deliveries */}
      <section className="mt-10">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="font-display text-xl font-bold text-[#171717]">
            Active Deliveries ({activeOrders.length})
          </h2>
          <form onSubmit={handleLoadOrder} className="flex gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-neutral-400" />
              <Input
                value={orderLookupId}
                onChange={(e) => setOrderLookupId(e.target.value)}
                placeholder="Load assigned Order UUID..."
                className="h-9 w-64 pl-8 font-mono text-xs"
              />
            </div>
            <Button type="submit" size="sm" variant="outline">
              Load
            </Button>
          </form>
        </div>

        {activeOrders.length === 0 ? (
          <Card className="mt-4 p-8 text-center text-xs text-neutral-500">
            No active assigned orders loaded. Accept a delivery offer above or paste an assigned
            Order UUID.
          </Card>
        ) : (
          <div className="mt-4 space-y-3">
            {activeOrders.map((order) => {
              const meta = ORDER_STATUS_META[order.status];
              return (
                <Card
                  key={order.id}
                  className="flex flex-col justify-between gap-4 p-5 md:flex-row md:items-center"
                >
                  <div className="space-y-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-mono text-sm font-bold text-[#171717]">
                        {formatShortId(order.id)}
                      </span>
                      <Badge className={meta.badgeClass}>{meta.label}</Badge>
                    </div>
                    <p className="text-xs text-neutral-600">
                      Total: <strong>{formatCurrency(order.total)}</strong> •{" "}
                      {order.delivery_address ||
                        `${order.delivery_lat.toFixed(4)}, ${order.delivery_lng.toFixed(4)}`}
                    </p>
                    {order.items?.length > 0 && (
                      <p className="text-[11px] text-neutral-500">
                        {order.items.map((i) => `${i.quantity}× ${i.name}`).join(", ")}
                      </p>
                    )}
                    <Link
                      href={`/orders/${order.id}`}
                      className="inline-flex items-center gap-1 text-xs font-semibold text-[#f04438] hover:underline"
                    >
                      <ExternalLink className="h-3 w-3" /> Open live tracking map
                    </Link>
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {order.status === "READY" && (
                      <Button
                        size="sm"
                        variant="dark"
                        disabled={busyId === order.id}
                        onClick={() => void updateDelivery(order.id, "PICKED_UP")}
                      >
                        Mark Picked Up
                      </Button>
                    )}
                    {order.status === "PICKED_UP" && (
                      <Button
                        size="sm"
                        variant="fresh"
                        disabled={busyId === order.id}
                        onClick={() => void updateDelivery(order.id, "DELIVERED")}
                      >
                        Mark Delivered
                      </Button>
                    )}
                  </div>
                </Card>
              );
            })}
          </div>
        )}
      </section>
    </div>
  );
}
