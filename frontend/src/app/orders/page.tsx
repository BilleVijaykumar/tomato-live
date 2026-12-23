"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, Clock, Package, Search } from "lucide-react";
import { api } from "@/lib/api";
import { getTrackedOrderIds, rememberOrderId } from "@/lib/order-store";
import { formatCurrency, formatShortId, formatTimeAgo, ORDER_STATUS_META } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import type { OrderResponse } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Badge, Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";

export default function OrdersIndexPage() {
  const router = useRouter();
  const { user } = useAuth();
  const [lookupId, setLookupId] = useState("");
  const [trackedIds, setTrackedIds] = useState<string[]>([]);

  useEffect(() => {
    setTrackedIds(getTrackedOrderIds());
  }, []);

  const ordersQuery = useQuery<OrderResponse[]>({
    queryKey: ["tracked-orders", trackedIds.join(","), user?.userId],
    enabled: Boolean(user && trackedIds.length > 0),
    queryFn: async () => {
      const results = await Promise.allSettled(trackedIds.slice(0, 12).map((id) => api.orders.getById(id)));
      return results
        .filter((r): r is PromiseFulfilledResult<OrderResponse> => r.status === "fulfilled")
        .map((r) => r.value);
    },
  });

  function handleLookup(e: React.FormEvent) {
    e.preventDefault();
    const trimmed = lookupId.trim();
    if (!trimmed) return;
    rememberOrderId(trimmed);
    router.push(`/orders/${encodeURIComponent(trimmed)}`);
  }

  return (
    <div className="mx-auto max-w-4xl px-4 py-10 sm:px-6">
      <h1 className="font-display text-3xl font-extrabold text-[#171717]">Track Your Order</h1>
      <p className="mt-1 text-sm text-neutral-500">
        Enter any order UUID to subscribe to live Server-Sent Events tracking.
      </p>

      <Card className="mt-6 p-5">
        <form onSubmit={handleLookup} className="flex flex-col gap-3 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-400" />
            <Input
              value={lookupId}
              onChange={(e) => setLookupId(e.target.value)}
              placeholder="Paste Order UUID (e.g. 550e8400-e29b-41d4-...)"
              className="pl-10 font-mono text-xs"
            />
          </div>
          <Button type="submit" size="md">
            Track Live <ArrowRight className="h-4 w-4" />
          </Button>
        </form>
        <p className="mt-3 text-[11px] text-neutral-400">
          Note: The backend currently provides <code>GET /api/orders/&#123;id&#125;</code> without a
          list-all endpoint, so recent orders shown below are hydrated live from IDs created or
          opened in this browser.
        </p>
      </Card>

      {!user ? (
        <Card className="mt-8 p-10 text-center">
          <Package className="mx-auto h-10 w-10 text-neutral-300" />
          <h2 className="mt-4 font-display text-lg font-bold text-[#171717]">
            Sign in to view your orders
          </h2>
          <p className="mt-1 text-sm text-neutral-500">
            Order details and live SSE tracking streams require JWT authentication.
          </p>
          <Link href="/login?next=/orders" className="mt-5 inline-block">
            <Button>Sign In</Button>
          </Link>
        </Card>
      ) : ordersQuery.data && ordersQuery.data.length > 0 ? (
        <div className="mt-8 space-y-3">
          <h2 className="font-display text-lg font-bold text-[#171717]">Recent Orders</h2>
          {ordersQuery.data.map((order) => {
            const meta = ORDER_STATUS_META[order.status];
            return (
              <Link key={order.id} href={`/orders/${order.id}`}>
                <Card className="flex flex-wrap items-center justify-between gap-4 p-5 transition hover:-translate-y-0.5 hover:shadow-md mb-3">
                  <div>
                    <div className="flex items-center gap-2.5">
                      <span className="font-mono text-sm font-bold text-[#171717]">
                        {formatShortId(order.id)}
                      </span>
                      <Badge className={meta.badgeClass}>
                        <span className={`h-1.5 w-1.5 rounded-full ${meta.dotClass}`} />
                        {meta.label}
                      </Badge>
                    </div>
                    <p className="mt-1 flex items-center gap-2 text-xs text-neutral-500">
                      <Clock className="h-3.5 w-3.5" />
                      {formatTimeAgo(order.created_at)} • Payment: {order.payment_status}
                    </p>
                  </div>
                  <div className="flex items-center gap-4">
                    <span className="text-base font-extrabold text-[#171717]">
                      {formatCurrency(order.total)}
                    </span>
                    <span className="rounded-xl bg-[#fef3f2] px-3 py-1.5 text-xs font-bold text-[#f04438]">
                      Open Live Map →
                    </span>
                  </div>
                </Card>
              </Link>
            );
          })}
        </div>
      ) : (
        <Card className="mt-8 p-12 text-center">
          <Package className="mx-auto h-10 w-10 text-neutral-300" />
          <h3 className="mt-4 font-display text-base font-bold text-[#171717]">
            No orders tracked in this browser yet
          </h3>
          <p className="mt-1 text-sm text-neutral-500">
            Place an order or paste an Order UUID above to open real-time tracking.
          </p>
        </Card>
      )}
    </div>
  );
}
