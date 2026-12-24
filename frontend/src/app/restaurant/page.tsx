"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import {
  CheckCircle2,
  ChefHat,
  Clock,
  ExternalLink,
  IndianRupee,
  Loader2,
  RefreshCw,
  Search,
  Store,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import { getTrackedOrderIds, rememberOrderId } from "@/lib/order-store";
import type { OrderResponse, OrderStatus, RestaurantResponse } from "@/lib/types";
import {
  formatCurrency,
  formatShortId,
  formatTimeAgo,
  isUuid,
  ORDER_STATUS_META,
} from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { Badge, Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export default function RestaurantDashboardPage() {
  const { user, loading } = useAuth();
  const queryClient = useQueryClient();
  const [orderLookupId, setOrderLookupId] = useState("");
  const [trackedIds, setTrackedIds] = useState<string[]>([]);
  const [busyOrderId, setBusyOrderId] = useState<string | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);

  useEffect(() => {
    setTrackedIds(getTrackedOrderIds());
  }, []);

  const restaurantProfileQuery = useQuery<RestaurantResponse>({
    queryKey: ["my-restaurant", user?.actorId],
    enabled: Boolean(user && user.role === "RESTAURANT" && isUuid(user.actorId)),
    queryFn: () => api.restaurants.getById(user!.actorId),
  });

  const ordersQuery = useQuery<OrderResponse[]>({
    queryKey: ["restaurant-orders", trackedIds.join(","), user?.userId],
    enabled: Boolean(user && (user.role === "RESTAURANT" || user.role === "ADMIN") && trackedIds.length > 0),
    queryFn: async () => {
      const results = await Promise.allSettled(trackedIds.map((id) => api.orders.getById(id)));
      return results
        .filter((r): r is PromiseFulfilledResult<OrderResponse> => r.status === "fulfilled")
        .map((r) => r.value);
    },
    refetchInterval: 5000,
  });

  const allLoadedOrders = ordersQuery.data ?? [];
  const orders = useMemo(() => {
    if (!user) return [];
    if (user.role === "ADMIN") return allLoadedOrders;
    return allLoadedOrders.filter((o) => o.restaurant_id === user.actorId);
  }, [allLoadedOrders, user]);

  const stats = useMemo(() => {
    const incoming = orders.filter((o) => o.status === "PLACED").length;
    const preparing = orders.filter((o) => o.status === "ACCEPTED").length;
    const ready = orders.filter((o) => o.status === "READY").length;
    const revenue = orders
      .filter((o) => o.status !== "CANCELLED" && o.payment_status === "SUCCEEDED")
      .reduce((sum, o) => sum + Number(o.total), 0);
    return { incoming, preparing, ready, revenue };
  }, [orders]);

  async function handleAddOrder(e: React.FormEvent) {
    e.preventDefault();
    setActionError(null);
    const id = orderLookupId.trim();
    if (!id) return;
    try {
      const fetched = await api.orders.getById(id);
      rememberOrderId(fetched.id);
      setTrackedIds(getTrackedOrderIds());
      setOrderLookupId("");
      if (user?.role === "RESTAURANT" && fetched.restaurant_id !== user.actorId) {
        toast.warning("This order belongs to a different restaurant ID.");
      } else {
        toast.success(`Loaded order ${formatShortId(fetched.id)} (${fetched.status}).`);
      }
      await queryClient.invalidateQueries({ queryKey: ["restaurant-orders"] });
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : "Could not load order.";
      setActionError(msg);
      toast.error(msg);
    }
  }

  async function transition(orderId: string, status: OrderStatus) {
    setBusyOrderId(orderId);
    setActionError(null);
    try {
      await api.orders.updateStatus(orderId, status);
      toast.success(`Order moved to ${status}`);
      await queryClient.invalidateQueries({ queryKey: ["restaurant-orders"] });
    } catch (err) {
      const apiErr = err instanceof ApiError ? err : null;
      const msg =
        apiErr?.code === "PAYMENT_REQUIRED"
          ? "Payment has not succeeded yet. The backend requires a verified payment.succeeded webhook before accepting this order."
          : apiErr?.message ?? "Transition failed.";
      setActionError(msg);
      toast.error(msg);
    } finally {
      setBusyOrderId(null);
    }
  }

  if (loading) return <div className="p-16 text-center text-sm text-neutral-400">Loading...</div>;

  if (!user || (user.role !== "RESTAURANT" && user.role !== "ADMIN")) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <Store className="mx-auto h-12 w-12 text-[#f04438]" />
        <h1 className="mt-4 font-display text-2xl font-extrabold text-[#171717]">
          Restaurant Console
        </h1>
        <p className="mt-2 text-sm text-neutral-500">
          Sign in with a <strong>RESTAURANT</strong> or <strong>ADMIN</strong> account to accept
          orders and mark them READY for dispatch.
        </p>
        <Link href="/login?next=/restaurant" className="mt-6 inline-block">
          <Button>Sign In as Restaurant</Button>
        </Link>
      </div>
    );
  }

  const profile = restaurantProfileQuery.data;

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <span className="text-xs font-bold uppercase tracking-wider text-[#f04438]">
            Kitchen Operations
          </span>
          <h1 className="mt-1 font-display text-3xl font-extrabold text-[#171717]">
            {profile?.name || "Restaurant Dashboard"}
          </h1>
          <p className="mt-1 text-xs font-mono text-neutral-500">
            Restaurant ID: {user.actorId}
            {profile ? ` • Avg prep: ${profile.avgPrepMinutes} min • ${profile.open ? "Open" : "Closed"}` : ""}
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void ordersQuery.refetch()}>
          <RefreshCw className="h-4 w-4" /> Refresh
        </Button>
      </div>

      {/* KPIs */}
      <div className="mt-8 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Incoming (PLACED)</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-[#171717]">
            <Clock className="h-6 w-6 text-amber-500" /> {stats.incoming}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Preparing (ACCEPTED)</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-[#171717]">
            <ChefHat className="h-6 w-6 text-sky-500" /> {stats.preparing}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Ready for Dispatch</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-[#171717]">
            <CheckCircle2 className="h-6 w-6 text-[#16a34a]" /> {stats.ready}
          </p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Paid Revenue (Loaded)</p>
          <p className="mt-2 flex items-center gap-1 font-display text-3xl font-extrabold text-[#171717]">
            <IndianRupee className="h-6 w-6 text-[#f04438]" />
            {stats.revenue.toLocaleString("en-IN")}
          </p>
        </Card>
      </div>

      {actionError && (
        <div className="mt-5 rounded-2xl border border-red-200 bg-red-50 px-4 py-3 text-xs text-red-800">
          {actionError}
        </div>
      )}

      {/* Order Loader */}
      <Card className="mt-6 p-5">
        <form onSubmit={handleAddOrder} className="flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-400" />
            <Input
              value={orderLookupId}
              onChange={(e) => setOrderLookupId(e.target.value)}
              placeholder="Load incoming order UUID via GET /api/orders/{id}..."
              className="pl-10 font-mono text-xs"
            />
          </div>
          <Button type="submit">Load Order</Button>
        </form>
        <p className="mt-2.5 text-[11px] text-neutral-400">
          Backend note: <code>GET /api/orders</code> (list-by-restaurant) is not exposed yet, so
          this console automatically tracks orders belonging to your restaurant ID created or loaded
          in this browser.
        </p>
      </Card>

      {/* Orders List */}
      <div className="mt-6 space-y-3">
        {orders.length === 0 ? (
          <Card className="p-12 text-center">
            <ChefHat className="mx-auto h-10 w-10 text-neutral-300" />
            <p className="mt-3 text-sm font-semibold text-neutral-700">
              No orders loaded for this restaurant yet
            </p>
            <p className="mt-1 text-xs text-neutral-500">
              Paste an order UUID above or place an order targeting restaurant ID{" "}
              <code className="rounded bg-neutral-100 px-1">{user.actorId}</code>.
            </p>
          </Card>
        ) : (
          orders.map((order) => {
            const meta = ORDER_STATUS_META[order.status];
            const busy = busyOrderId === order.id;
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
                    <Badge
                      className={
                        order.payment_status === "SUCCEEDED"
                          ? "border-emerald-200 bg-emerald-50 text-emerald-700"
                          : "border-amber-200 bg-amber-50 text-amber-700"
                      }
                    >
                      Payment: {order.payment_status}
                    </Badge>
                  </div>
                  <p className="text-xs text-neutral-500">
                    {formatTimeAgo(order.created_at)} • Total:{" "}
                    <strong className="text-[#171717]">{formatCurrency(order.total)}</strong>
                    {order.items?.length > 0 &&
                      ` • ${order.items.map((i) => `${i.quantity}× ${i.name}`).join(", ")}`}
                  </p>
                  {order.assigned_rider_id && (
                    <p className="font-mono text-[11px] text-neutral-500">
                      Assigned Rider: {order.assigned_rider_id}
                    </p>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {order.status === "PLACED" && (
                    <Button
                      size="sm"
                      disabled={busy}
                      onClick={() => void transition(order.id, "ACCEPTED")}
                    >
                      {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                      Accept Order
                    </Button>
                  )}
                  {order.status === "ACCEPTED" && (
                    <Button
                      size="sm"
                      variant="fresh"
                      disabled={busy}
                      onClick={() => void transition(order.id, "READY")}
                    >
                      {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                      Mark READY (Dispatch)
                    </Button>
                  )}
                  {(order.status === "PLACED" ||
                    order.status === "ACCEPTED" ||
                    order.status === "READY") && (
                    <Button
                      size="sm"
                      variant="danger"
                      disabled={busy}
                      onClick={() => void transition(order.id, "CANCELLED")}
                    >
                      Cancel
                    </Button>
                  )}
                  <Link href={`/orders/${order.id}`}>
                    <Button size="sm" variant="outline">
                      <ExternalLink className="h-3.5 w-3.5" /> Track
                    </Button>
                  </Link>
                </div>
              </Card>
            );
          })
        )}
      </div>
    </div>
  );
}
