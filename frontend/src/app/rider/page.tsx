"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import {
  Bike,
  Check,
  Clock,
  Crosshair,
  ExternalLink,
  Loader2,
  MapPin,
  Navigation,
  Power,
  RefreshCw,
  Search,
  Store,
  X,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import { CITY_LOCATIONS } from "@/lib/catalog";
import { rememberOrderId } from "@/lib/order-store";
import type { OrderResponse } from "@/lib/types";
import { formatCurrency, formatShortId, ORDER_STATUS_META } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { RoleGuard } from "@/components/auth/role-guard";
import { Badge, Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

const RIDER_LOC_KEY_PREFIX = "tomato_live_rider_area_";

function findNearestDemoLocationLabel(lat?: number | null, lng?: number | null): string | null {
  if (typeof lat !== "number" || typeof lng !== "number") return null;
  let bestLabel: string | null = null;
  let bestDist = Infinity;
  for (const loc of CITY_LOCATIONS) {
    const dLat = loc.lat - lat;
    const dLng = loc.lng - lng;
    const distSq = dLat * dLat + dLng * dLng;
    if (distSq < bestDist) {
      bestDist = distSq;
      bestLabel = loc.label;
    }
  }
  return bestDist < 0.0025 ? bestLabel : null; // ~5 km tolerance
}

function RiderDashboardContent() {
  const { user, loading } = useAuth();
  const queryClient = useQueryClient();
  const riderId = user?.actorId ?? "";

  const [selectedAreaLabel, setSelectedAreaLabel] = useState<string>(CITY_LOCATIONS[0].label);
  const [locationMode, setLocationMode] = useState<"area" | "gps">("area");
  const [isOnlineActive, setIsOnlineActive] = useState(false);
  const [savingLocation, setSavingLocation] = useState(false);
  const [togglingOnline, setTogglingOnline] = useState(false);
  const [lastCoords, setLastCoords] = useState<{ lat: number; lng: number; at: string; label?: string } | null>(null);
  const [geoError, setGeoError] = useState<string | null>(null);
  const [orderLookupId, setOrderLookupId] = useState("");
  const [busyId, setBusyId] = useState<string | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const intervalRef = useRef<ReturnType<typeof setInterval> | null>(null);

  const selectedArea = useMemo(
    () => CITY_LOCATIONS.find((l) => l.label === selectedAreaLabel) ?? CITY_LOCATIONS[0],
    [selectedAreaLabel]
  );

  // Restore last selected area for this rider from localStorage
  useEffect(() => {
    if (!riderId) return;
    try {
      const saved = window.localStorage.getItem(RIDER_LOC_KEY_PREFIX + riderId);
      if (saved && CITY_LOCATIONS.some((l) => l.label === saved)) {
        setSelectedAreaLabel(saved);
      }
    } catch {
      // ignore storage errors
    }
  }, [riderId]);

  // 1-second ticker so offer countdown timers stay accurate
  useEffect(() => {
    const timer = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);

  const riderQuery = useQuery({
    queryKey: ["rider-profile", riderId],
    enabled: Boolean(user && user.role === "RIDER" && riderId),
    queryFn: () => api.riders.getById(riderId),
    refetchInterval: 5000,
  });

  const offersQuery = useQuery({
    queryKey: ["rider-offers", riderId],
    enabled: Boolean(user && user.role === "RIDER" && riderId),
    queryFn: () => api.riders.getOffers(riderId),
    refetchInterval: 3000,
  });

  const activeOrdersQuery = useQuery<OrderResponse[]>({
    queryKey: ["rider-active-orders", riderId],
    enabled: Boolean(user && user.role === "RIDER" && riderId),
    queryFn: () => api.orders.list(),
    refetchInterval: 5000,
  });

  // Sync local online indicator with backend state on initial load
  useEffect(() => {
    if (riderQuery.data?.online && !isOnlineActive && !togglingOnline) {
      setIsOnlineActive(true);
    }
  }, [riderQuery.data?.online, isOnlineActive, togglingOnline]);

  const sendAreaPing = useCallback(
    async (area: { label: string; lat: number; lng: number }, silent = false) => {
      if (!riderId) return;
      if (!silent) setSavingLocation(true);
      try {
        setGeoError(null);
        const res = await api.riders.updateLocation(riderId, {
          lat: area.lat,
          lng: area.lng,
        });
        setLastCoords({ lat: res.lat, lng: res.lng, at: res.recordedAt, label: area.label });
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
          queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] }),
        ]);
        if (!silent) toast.success(`Location updated to ${area.label}`);
      } catch (err) {
        const msg = err instanceof ApiError ? err.message : "Could not update location.";
        setGeoError(msg);
        if (!silent) toast.error(msg);
      } finally {
        if (!silent) setSavingLocation(false);
      }
    },
    [riderId, queryClient]
  );

  const sendBrowserGpsPing = useCallback(() => {
    if (!riderId) return;
    if (!navigator.geolocation) {
      setGeoError("Location access is not supported in this browser. Select your area above instead.");
      setIsOnlineActive(false);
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
          setLastCoords({ lat: res.lat, lng: res.lng, at: res.recordedAt, label: "Live GPS" });
          void queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] });
        } catch (err) {
          setGeoError(err instanceof ApiError ? err.message : "Failed to update live location.");
        }
      },
      (err) => {
        setGeoError(`Location permission error: ${err.message}. You can select your area above instead.`);
        setLocationMode("area");
      },
      { enableHighAccuracy: true, timeout: 10000, maximumAge: 2000 }
    );
  }, [riderId, queryClient]);

  // Keep backend Redis GEO fresh with a 5-second ping whenever the rider is Online
  useEffect(() => {
    if (intervalRef.current) {
      clearInterval(intervalRef.current);
      intervalRef.current = null;
    }
    if (!isOnlineActive || !riderId) return;

    if (locationMode === "gps") {
      sendBrowserGpsPing();
      intervalRef.current = setInterval(sendBrowserGpsPing, 5000);
    } else {
      void sendAreaPing(selectedArea, true);
      intervalRef.current = setInterval(() => {
        void sendAreaPing(selectedArea, true);
      }, 5000);
    }

    return () => {
      if (intervalRef.current) {
        clearInterval(intervalRef.current);
        intervalRef.current = null;
      }
    };
  }, [isOnlineActive, locationMode, selectedArea, riderId, sendAreaPing, sendBrowserGpsPing]);

  async function handleAreaSelect(label: string) {
    setSelectedAreaLabel(label);
    setLocationMode("area");
    try {
      window.localStorage.setItem(RIDER_LOC_KEY_PREFIX + riderId, label);
    } catch {
      // ignore
    }
    const chosen = CITY_LOCATIONS.find((l) => l.label === label);
    if (chosen) {
      setIsOnlineActive(true);
      await sendAreaPing(chosen, false);
    }
  }

  async function handleToggleOnline() {
    if (!riderId) return;
    setTogglingOnline(true);
    try {
      if (isOnlineActive) {
        setIsOnlineActive(false);
        await api.riders.goOffline(riderId);
        toast.info("You are now offline and will not receive new offers.");
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
          queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] }),
        ]);
      } else {
        setIsOnlineActive(true);
        if (locationMode === "gps") {
          sendBrowserGpsPing();
        } else {
          await sendAreaPing(selectedArea, false);
        }
      }
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not change online status.");
    } finally {
      setTogglingOnline(false);
    }
  }

  async function toggleAvailability() {
    if (!riderQuery.data) return;
    const next = !riderQuery.data.available;
    try {
      await api.riders.updateAvailability(riderId, next);
      toast.success(next ? "Marked available for delivery offers" : "Marked busy — paused new offers");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] }),
      ]);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not update availability.");
    }
  }

  async function handleAccept(offerId: string, orderId: string) {
    setBusyId(offerId);
    try {
      await api.riders.acceptOffer(riderId, offerId);
      rememberOrderId(orderId);
      toast.success("Offer accepted! Head to the restaurant for pickup.");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] }),
        queryClient.invalidateQueries({ queryKey: ["rider-active-orders", riderId] }),
      ]);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Could not accept offer.");
      void queryClient.invalidateQueries({ queryKey: ["rider-offers", riderId] });
      void queryClient.invalidateQueries({ queryKey: ["rider-profile", riderId] });
    } finally {
      setBusyId(null);
    }
  }

  async function handleReject(offerId: string) {
    setBusyId(offerId);
    try {
      await api.riders.rejectOffer(riderId, offerId);
      toast.info("Offer rejected. Finding the next nearby delivery partner.");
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
      toast.success(status === "PICKED_UP" ? "Order picked up!" : "Order delivered successfully!");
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
  if (!user || user.role !== "RIDER") return null;

  const rider = riderQuery.data;
  const isOnline = Boolean(rider?.online || isOnlineActive);
  const offers = offersQuery.data?.offers ?? [];
  const allAssignedOrders = activeOrdersQuery.data ?? [];
  const activeOrders = allAssignedOrders.filter(
    (o) => o.status === "READY" || o.status === "PICKED_UP"
  );

  const displayLat = lastCoords?.lat ?? rider?.lat ?? null;
  const displayLng = lastCoords?.lng ?? rider?.lng ?? null;
  const currentLocationLabel =
    lastCoords?.label ??
    findNearestDemoLocationLabel(displayLat, displayLng) ??
    (displayLat != null && displayLng != null ? "Saved location" : "Not set");

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <span className="text-xs font-bold uppercase tracking-wider text-[#f04438]">
            Delivery Partner
          </span>
          <h1 className="mt-1 font-display text-3xl font-extrabold text-[#171717]">
            {rider?.name || "Delivery Partner Hub"}
          </h1>
          <p className="mt-0.5 text-xs text-neutral-500">
            Partner {formatShortId(riderId)}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button
            variant={isOnline ? "fresh" : "dark"}
            disabled={togglingOnline}
            onClick={() => void handleToggleOnline()}
          >
            <Navigation className={isOnline ? "h-4 w-4 animate-pulse" : "h-4 w-4"} />
            {isOnline ? "Online — Go Offline" : "Go Online"}
          </Button>
          <Button variant="outline" onClick={() => void toggleAvailability()}>
            <Power className="h-4 w-4" />
            {rider?.available === false ? "Busy (Paused)" : "Available"}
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
          <p className="text-xs font-semibold text-neutral-500">Status</p>
          <p className="mt-2 flex items-center gap-2 font-display text-2xl font-extrabold text-[#171717]">
            <span
              className={`h-3 w-3 rounded-full ${
                isOnline && rider?.available !== false
                  ? "bg-[#16a34a] animate-pulse"
                  : isOnline
                  ? "bg-amber-500"
                  : "bg-neutral-300"
              }`}
            />
            {isOnline ? (rider?.available === false ? "Busy" : "Online & Available") : "Offline"}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Active Deliveries</p>
          <p className="mt-2 font-display text-2xl font-extrabold text-[#171717]">
            {rider ? `${rider.activeOrderCount} / ${rider.capacity}` : "—"}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Current Location</p>
          <p className="mt-2 flex items-center gap-1.5 text-sm font-bold text-[#171717]">
            <MapPin className="h-4 w-4 shrink-0 text-[#f04438]" />
            <span className="truncate">{currentLocationLabel}</span>
          </p>
          {displayLat != null && displayLng != null && (
            <p className="mt-0.5 text-[11px] font-mono text-neutral-400">
              {displayLat.toFixed(4)}, {displayLng.toFixed(4)}
            </p>
          )}
        </Card>
      </div>

      {/* Shared Demo Area Location Selector */}
      <Card className="mt-6 p-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="flex items-center gap-2 font-display text-base font-bold text-[#171717]">
              <MapPin className="h-4 w-4 text-[#f04438]" /> Your Delivery Area
            </h2>
            <p className="mt-0.5 text-xs text-neutral-500">
              Select your current area to receive nearby delivery offers, or use live browser GPS.
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <select
              value={selectedAreaLabel}
              onChange={(e) => void handleAreaSelect(e.target.value)}
              disabled={savingLocation}
              aria-label="Select rider location"
              className="h-10 rounded-xl border border-neutral-200 bg-white px-3 text-sm font-medium text-[#171717] focus:border-[#f04438] focus:outline-none focus:ring-2 focus:ring-[#f04438]/15"
            >
              {CITY_LOCATIONS.map((loc) => (
                <option key={loc.label} value={loc.label}>
                  {loc.label}
                </option>
              ))}
            </select>
            <Button
              size="sm"
              variant="dark"
              disabled={savingLocation}
              onClick={() => {
                setLocationMode("area");
                setIsOnlineActive(true);
                void sendAreaPing(selectedArea, false);
              }}
            >
              {savingLocation ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Check className="h-3.5 w-3.5" />}
              Update Location
            </Button>
            <Button
              size="sm"
              variant={locationMode === "gps" && isOnline ? "fresh" : "outline"}
              onClick={() => {
                setLocationMode("gps");
                setIsOnlineActive(true);
                sendBrowserGpsPing();
              }}
            >
              <Crosshair className="h-3.5 w-3.5" />
              Use Live GPS
            </Button>
          </div>
        </div>
      </Card>

      {/* Delivery Offers */}
      <section id="offers" className="mt-8 scroll-mt-24">
        <div className="flex items-center justify-between">
          <h2 className="font-display text-xl font-bold text-[#171717]">
            Available Delivery Offers ({offers.length})
          </h2>
          <Button size="sm" variant="ghost" onClick={() => void offersQuery.refetch()}>
            <RefreshCw className="h-4 w-4" /> Refresh
          </Button>
        </div>

        {offers.length === 0 ? (
          <Card className="mt-4 p-10 text-center">
            <Bike className="mx-auto h-10 w-10 text-neutral-300" />
            <p className="mt-3 text-sm font-semibold text-neutral-700">No pending offers</p>
            <p className="mt-1 text-xs text-neutral-500">
              {isOnline
                ? rider?.available === false
                  ? "You are marked Busy. Switch to Available to receive delivery offers."
                  : `Stay online in ${currentLocationLabel} to receive nearby pickup requests automatically.`
                : "Select your area and click Go Online to start receiving delivery offers."}
            </p>
          </Card>
        ) : (
          <div className="mt-4 grid gap-4 md:grid-cols-2">
            {offers.map((offer) => {
              const secsLeft = Math.max(
                0,
                Math.floor((new Date(offer.expires_at).getTime() - nowMs) / 1000)
              );
              const busy = busyId === offer.offer_id;
              return (
                <Card key={offer.offer_id} className="border-[#f04438]/30 p-5 shadow-md">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <Badge className="border-[#fecdca] bg-[#fef3f2] text-[#d92d20]">
                        New Delivery Request
                      </Badge>
                      <h3 className="mt-2 font-display text-base font-bold text-[#171717]">
                        {offer.restaurant_name || `Order ${formatShortId(offer.order_id)}`}
                      </h3>
                      <p className="font-mono text-[11px] text-neutral-400">
                        Order {formatShortId(offer.order_id)}
                        {offer.batched ? " • Batched route" : ""}
                      </p>
                    </div>
                    <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-[#171717] px-2.5 py-1 text-xs font-bold text-white">
                      <Clock className="h-3 w-3 text-[#f04438]" />
                      {secsLeft}s left
                    </span>
                  </div>

                  <div className="mt-4 space-y-2 rounded-xl bg-[#fafaf8] p-3 text-xs">
                    <div className="flex items-start gap-2 text-neutral-700">
                      <Store className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#f04438]" />
                      <span>
                        <strong>Pickup:</strong>{" "}
                        {offer.pickup_address ||
                          findNearestDemoLocationLabel(offer.pickup_lat, offer.pickup_lng) ||
                          "Restaurant location"}
                        <span className="ml-1 text-neutral-500">
                          ({offer.distance_km.toFixed(2)} km away)
                        </span>
                      </span>
                    </div>
                    <div className="flex items-start gap-2 text-neutral-700">
                      <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#16a34a]" />
                      <span>
                        <strong>Drop:</strong>{" "}
                        {offer.delivery_address ||
                          findNearestDemoLocationLabel(offer.delivery_lat, offer.delivery_lng) ||
                          "Customer address"}
                        {typeof offer.delivery_distance_km === "number" && (
                          <span className="ml-1 text-neutral-500">
                            ({offer.delivery_distance_km.toFixed(2)} km trip)
                          </span>
                        )}
                      </span>
                    </div>
                    <div className="flex flex-wrap items-center gap-4 border-t border-neutral-200/70 pt-2 text-[11px] font-semibold text-neutral-700">
                      {typeof offer.order_total === "number" && (
                        <span>Order total: {formatCurrency(offer.order_total)}</span>
                      )}
                      {typeof offer.estimated_eta_minutes === "number" && (
                        <span>Est. {offer.estimated_eta_minutes} min</span>
                      )}
                    </div>
                  </div>

                  <div className="mt-4 flex gap-2">
                    <Button
                      className="flex-1"
                      variant="fresh"
                      disabled={busy || secsLeft === 0}
                      onClick={() => void handleAccept(offer.offer_id, offer.order_id)}
                    >
                      {busy ? <Loader2 className="h-4 w-4 animate-spin" /> : <Check className="h-4 w-4" />}
                      Accept Order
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
      <section id="active" className="mt-10 scroll-mt-24">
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
                placeholder="Find assigned order ID..."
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
            No active deliveries right now. Accept an offer above to get started.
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

export default function RiderDashboardPage() {
  return (
    <RoleGuard allowedRoles={["RIDER"]}>
      <RiderDashboardContent />
    </RoleGuard>
  );
}
