"use client";

import Link from "next/link";
import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import {
  Activity,
  Bike,
  LayoutDashboard,
  Package,
  Search,
  Store,
  Users,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import type { OrderResponse, RiderResponse } from "@/lib/types";
import { formatCurrency, formatShortId, ORDER_STATUS_META } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { Badge, Card } from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

export default function AdminDashboardPage() {
  const { user, loading } = useAuth();
  const queryClient = useQueryClient();

  const [orderId, setOrderId] = useState("");
  const [inspectedOrder, setInspectedOrder] = useState<OrderResponse | null>(null);
  const [riderId, setRiderId] = useState("");
  const [inspectedRider, setInspectedRider] = useState<RiderResponse | null>(null);
  const [capacityInput, setCapacityInput] = useState("2");

  const restaurantsQuery = useQuery({
    queryKey: ["admin-restaurants"],
    enabled: Boolean(user && user.role === "ADMIN"),
    queryFn: () => api.restaurants.list(),
  });

  async function inspectOrder(e: React.FormEvent) {
    e.preventDefault();
    try {
      const order = await api.orders.getById(orderId.trim());
      setInspectedOrder(order);
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Order lookup failed.");
      setInspectedOrder(null);
    }
  }

  async function inspectRider(e: React.FormEvent) {
    e.preventDefault();
    try {
      const rider = await api.riders.getById(riderId.trim());
      setInspectedRider(rider);
      setCapacityInput(String(rider.capacity));
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Rider lookup failed.");
      setInspectedRider(null);
    }
  }

  async function updateRiderCapacity() {
    if (!inspectedRider) return;
    try {
      const updated = await api.riders.updateCapacity(inspectedRider.id, Number(capacityInput));
      setInspectedRider(updated);
      toast.success("Rider capacity updated.");
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Capacity update failed.");
    }
  }

  async function provisionEvalActors() {
    try {
      const res = await api.dev.createEvalActors({
        riders: 3,
        restaurants: 1,
        customers: 1,
        near: { lat: 12.9716, lng: 77.5946 },
        rider_capacity: 2,
      });
      toast.success(
        `Created ${res.riders.length} riders, ${res.restaurants.length} restaurant, ${res.customers.length} customer via /api/eval/actors`
      );
      void queryClient.invalidateQueries({ queryKey: ["admin-restaurants"] });
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Eval actors endpoint disabled or failed.");
    }
  }

  if (loading) return <div className="p-16 text-center text-sm text-neutral-400">Loading...</div>;

  if (!user || user.role !== "ADMIN") {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <LayoutDashboard className="mx-auto h-12 w-12 text-[#f04438]" />
        <h1 className="mt-4 font-display text-2xl font-extrabold text-[#171717]">
          Admin Console
        </h1>
        <p className="mt-2 text-sm text-neutral-500">
          This area requires an <strong>ADMIN</strong> JWT account. Public registration blocks
          ADMIN role self-assignment by design.
        </p>
        <div className="mt-6 flex justify-center gap-3">
          <Link href="/login?next=/admin">
            <Button>Sign In as Admin</Button>
          </Link>
          <Button variant="outline" onClick={() => void provisionEvalActors()}>
            Run Eval Actors Hook
          </Button>
        </div>
      </div>
    );
  }

  const restaurants = restaurantsQuery.data ?? [];

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <span className="text-xs font-bold uppercase tracking-wider text-[#f04438]">
            System Operations
          </span>
          <h1 className="mt-1 font-display text-3xl font-extrabold text-[#171717]">
            Admin Dashboard
          </h1>
        </div>
        <Button variant="outline" size="sm" onClick={() => void provisionEvalActors()}>
          <Users className="h-4 w-4" /> Provision Test Actors
        </Button>
      </div>

      {/* Live Metrics */}
      <div className="mt-8 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Registered Restaurants</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-[#171717]">
            <Store className="h-6 w-6 text-[#f04438]" /> {restaurants.length}
          </p>
          <p className="mt-1 text-[11px] text-emerald-600">Live from GET /api/restaurants</p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Total Orders</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-neutral-400">
            <Package className="h-6 w-6" /> N/A
          </p>
          <p className="mt-1 text-[11px] text-neutral-400">Requires list endpoint GET /api/orders</p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Available Riders</p>
          <p className="mt-2 flex items-center gap-2 font-display text-3xl font-extrabold text-neutral-400">
            <Bike className="h-6 w-6" /> N/A
          </p>
          <p className="mt-1 text-[11px] text-neutral-400">Requires list endpoint GET /api/riders</p>
        </Card>
        <Card className="p-5">
          <p className="text-xs font-semibold text-neutral-500">Dispatch Monitoring</p>
          <p className="mt-2 flex items-center gap-2 font-display text-xl font-bold text-[#16a34a]">
            <Activity className="h-5 w-5" /> Inspector Ready
          </p>
          <p className="mt-1 text-[11px] text-neutral-400">Use UUID lookup panels below</p>
        </Card>
      </div>

      {/* Inspectors */}
      <div className="mt-8 grid gap-6 lg:grid-cols-2">
        <Card className="p-6">
          <h2 className="font-display text-lg font-bold text-[#171717]">Order Inspector</h2>
          <form onSubmit={inspectOrder} className="mt-3 flex gap-2">
            <Input
              value={orderId}
              onChange={(e) => setOrderId(e.target.value)}
              placeholder="Order UUID..."
              className="font-mono text-xs"
            />
            <Button type="submit">
              <Search className="h-4 w-4" /> Lookup
            </Button>
          </form>
          {inspectedOrder && (
            <div className="mt-4 rounded-2xl bg-[#fafaf8] border border-neutral-100 p-4 text-xs space-y-1.5">
              <div className="flex items-center justify-between">
                <span className="font-mono font-bold">{formatShortId(inspectedOrder.id)}</span>
                <Badge className={ORDER_STATUS_META[inspectedOrder.status].badgeClass}>
                  {inspectedOrder.status}
                </Badge>
              </div>
              <p>Payment: <strong>{inspectedOrder.payment_status}</strong></p>
              <p>Total: <strong>{formatCurrency(inspectedOrder.total)}</strong></p>
              <p>Rider: <span className="font-mono">{inspectedOrder.assigned_rider_id || "Unassigned"}</span></p>
              <Link href={`/orders/${inspectedOrder.id}`} className="inline-block pt-1 font-semibold text-[#f04438] hover:underline">
                Open Live SSE Tracking →
              </Link>
            </div>
          )}
        </Card>

        <Card className="p-6">
          <h2 className="font-display text-lg font-bold text-[#171717]">Rider Capacity Manager</h2>
          <form onSubmit={inspectRider} className="mt-3 flex gap-2">
            <Input
              value={riderId}
              onChange={(e) => setRiderId(e.target.value)}
              placeholder="Rider UUID..."
              className="font-mono text-xs"
            />
            <Button type="submit">
              <Search className="h-4 w-4" /> Lookup
            </Button>
          </form>
          {inspectedRider && (
            <div className="mt-4 rounded-2xl bg-[#fafaf8] border border-neutral-100 p-4 text-xs space-y-3">
              <div className="flex items-center justify-between">
                <span className="font-bold text-[#171717]">{inspectedRider.name}</span>
                <Badge
                  className={
                    inspectedRider.online
                      ? "border-emerald-200 bg-emerald-50 text-emerald-700"
                      : "border-neutral-200 bg-neutral-100 text-neutral-600"
                  }
                >
                  {inspectedRider.online ? "Online" : "Offline"}
                </Badge>
              </div>
              <p>Load: <strong>{inspectedRider.activeOrderCount} / {inspectedRider.capacity}</strong></p>
              <div className="flex items-center gap-2">
                <Input
                  type="number"
                  min={1}
                  max={10}
                  value={capacityInput}
                  onChange={(e) => setCapacityInput(e.target.value)}
                  className="w-24 h-9"
                />
                <Button size="sm" onClick={() => void updateRiderCapacity()}>
                  Update Capacity
                </Button>
              </div>
            </div>
          )}
        </Card>
      </div>

      {/* Live Restaurant Table */}
      <Card className="mt-8 overflow-hidden">
        <div className="border-b border-neutral-100 px-6 py-4">
          <h2 className="font-display text-lg font-bold text-[#171717]">
            Restaurants Directory ({restaurants.length})
          </h2>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead className="bg-[#fafaf8] text-[11px] font-semibold uppercase tracking-wider text-neutral-500">
              <tr>
                <th className="px-6 py-3">Name</th>
                <th className="px-6 py-3">ID</th>
                <th className="px-6 py-3">Coordinates</th>
                <th className="px-6 py-3">Prep Time</th>
                <th className="px-6 py-3">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-neutral-100">
              {restaurants.map((r) => (
                <tr key={r.id} className="hover:bg-neutral-50">
                  <td className="px-6 py-3.5 font-semibold text-[#171717]">{r.name}</td>
                  <td className="px-6 py-3.5 font-mono text-neutral-500">{r.id}</td>
                  <td className="px-6 py-3.5 font-mono text-neutral-600">
                    {r.lat.toFixed(4)}, {r.lng.toFixed(4)}
                  </td>
                  <td className="px-6 py-3.5">{r.avgPrepMinutes} min</td>
                  <td className="px-6 py-3.5">
                    <Badge
                      className={
                        r.open
                          ? "border-emerald-200 bg-emerald-50 text-emerald-700"
                          : "border-neutral-200 bg-neutral-100 text-neutral-600"
                      }
                    >
                      {r.open ? "Open" : "Closed"}
                    </Badge>
                  </td>
                </tr>
              ))}
              {restaurants.length === 0 && (
                <tr>
                  <td colSpan={5} className="px-6 py-8 text-center text-neutral-400">
                    No restaurants returned from backend.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      </Card>
    </div>
  );
}
