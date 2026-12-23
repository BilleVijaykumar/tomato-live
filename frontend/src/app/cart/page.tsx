"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { toast } from "sonner";
import {
  ArrowRight,
  CheckCircle2,
  CreditCard,
  Loader2,
  MapPin,
  Minus,
  Plus,
  ShieldCheck,
  ShoppingBag,
  Trash2,
} from "lucide-react";
import { api, ApiError } from "@/lib/api";
import { rememberOrderId } from "@/lib/order-store";
import { formatCurrency, generateIdempotencyKey } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { useCart } from "@/components/providers/cart-provider";
import type { OrderResponse } from "@/lib/types";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Input } from "@/components/ui/input";

export default function CartPage() {
  const router = useRouter();
  const { user } = useAuth();
  const {
    cart,
    location,
    subtotal,
    deliveryFee,
    taxes,
    grandTotal,
    updateQuantity,
    removeItem,
    clearCart,
  } = useCart();

  const [address, setAddress] = useState(location.label);
  const [placing, setPlacing] = useState(false);
  const [paying, setPaying] = useState(false);
  const [createdOrder, setCreatedOrder] = useState<OrderResponse | null>(null);
  const [idemKey] = useState(() => generateIdempotencyKey("checkout"));

  async function handlePlaceOrder() {
    if (!user) {
      toast.error("Please sign in as a CUSTOMER to place an order.");
      router.push("/login?next=/cart");
      return;
    }
    if (!cart.restaurantId || cart.items.length === 0) return;
    if (cart.restaurantIsShowcase) {
      toast.error(
        "This item is from a preview showcase kitchen. Sign in with a real backend restaurant (or create one via /restaurant) to submit live orders."
      );
      return;
    }

    setPlacing(true);
    try {
      const order = await api.orders.create(
        {
          restaurant_id: cart.restaurantId,
          items: cart.items.map((i) => ({
            name: i.name,
            quantity: i.quantity,
            unit_price: i.price,
          })),
          total: grandTotal,
          delivery_lat: location.lat + 0.008,
          delivery_lng: location.lng + 0.008,
          delivery_address: address.trim() || location.label,
        },
        idemKey
      );
      rememberOrderId(order.id);
      setCreatedOrder(order);
      clearCart();
      toast.success("Order placed! Complete mock payment to unlock restaurant acceptance.");
    } catch (err) {
      toast.error(err instanceof ApiError ? err.message : "Failed to place order.");
    } finally {
      setPlacing(false);
    }
  }

  async function handleMockPayment() {
    if (!createdOrder) return;
    setPaying(true);
    try {
      await api.dev.confirmMockPayment({
        order_id: createdOrder.id,
        amount: Number(createdOrder.total),
      });
      toast.success("Mock payment webhook verified! Redirecting to live tracking...");
      router.push(`/orders/${createdOrder.id}`);
    } catch (err) {
      toast.error(
        err instanceof ApiError
          ? err.message
          : "Mock payment failed. You can still track the order and sign the webhook directly."
      );
    } finally {
      setPaying(false);
    }
  }

  if (createdOrder) {
    return (
      <div className="mx-auto max-w-xl px-4 py-16 sm:px-6">
        <Card className="p-8 text-center">
          <span className="mx-auto flex h-14 w-14 items-center justify-center rounded-full bg-[#f0fdf4] text-[#16a34a]">
            <CheckCircle2 className="h-8 w-8" />
          </span>
          <h1 className="mt-5 font-display text-2xl font-extrabold text-[#171717]">
            Order Placed Successfully
          </h1>
          <p className="mt-2 text-sm text-neutral-500">
            Order ID: <code className="rounded bg-neutral-100 px-2 py-0.5 font-mono text-xs">{createdOrder.id}</code>
          </p>
          <p className="mt-1 text-lg font-extrabold text-[#171717]">
            Total: {formatCurrency(createdOrder.total)}
          </p>

          <div className="mt-6 rounded-2xl border border-amber-200 bg-amber-50 p-4 text-left text-xs text-amber-800">
            <p className="font-bold">Mock Payment Step (Dev / Demo Flow)</p>
            <p className="mt-1 leading-relaxed">
              The backend rejects <code className="font-semibold">PLACED → ACCEPTED</code> until a
              signed HMAC-SHA256 <code className="font-semibold">payment.succeeded</code> webhook
              arrives. Clicking below triggers our server-side relay so the webhook secret stays
              private.
            </p>
          </div>

          <div className="mt-6 flex flex-col gap-3 sm:flex-row">
            <Button
              onClick={handleMockPayment}
              disabled={paying}
              variant="fresh"
              size="lg"
              className="flex-1"
            >
              {paying ? <Loader2 className="h-4 w-4 animate-spin" /> : <CreditCard className="h-4 w-4" />}
              Confirm Mock Payment
            </Button>
            <Link href={`/orders/${createdOrder.id}`} className="flex-1">
              <Button variant="outline" size="lg" className="w-full">
                Track Order <ArrowRight className="h-4 w-4" />
              </Button>
            </Link>
          </div>
        </Card>
      </div>
    );
  }

  if (cart.items.length === 0) {
    return (
      <div className="mx-auto max-w-lg px-4 py-20 text-center">
        <div className="mx-auto flex h-20 w-20 items-center justify-center rounded-full bg-neutral-100">
          <ShoppingBag className="h-9 w-9 text-neutral-400" />
        </div>
        <h1 className="mt-5 font-display text-2xl font-extrabold text-[#171717]">
          Your cart is empty
        </h1>
        <p className="mt-2 text-sm text-neutral-500">
          Explore restaurants near {location.label} and add something delicious.
        </p>
        <Link href="/restaurants" className="mt-6 inline-block">
          <Button size="lg">Browse Restaurants</Button>
        </Link>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-6xl px-4 py-10 sm:px-6">
      <h1 className="font-display text-3xl font-extrabold text-[#171717]">Checkout</h1>
      <p className="mt-1 text-sm text-neutral-500">
        Ordering from <span className="font-bold text-[#171717]">{cart.restaurantName}</span>
      </p>

      {cart.restaurantIsShowcase && (
        <div className="mt-4 rounded-2xl border border-amber-200 bg-amber-50 px-4 py-3 text-xs text-amber-800">
          <strong>Preview kitchen selected:</strong> Sign in to fetch live restaurants from{" "}
          <code>GET /api/restaurants</code> before submitting a real order.
        </div>
      )}

      <div className="mt-8 grid gap-8 lg:grid-cols-3">
        {/* Items & Address */}
        <div className="space-y-6 lg:col-span-2">
          <Card className="p-5">
            <h2 className="font-display text-base font-bold text-[#171717]">Order Items</h2>
            <div className="mt-4 divide-y divide-neutral-100">
              {cart.items.map((item) => (
                <div key={item.id} className="flex items-center gap-4 py-4 first:pt-0 last:pb-0">
                  <img
                    src={item.image}
                    alt={item.name}
                    className="h-16 w-16 rounded-xl object-cover bg-neutral-100 shrink-0"
                  />
                  <div className="min-w-0 flex-1">
                    <h3 className="truncate text-sm font-bold text-[#171717]">{item.name}</h3>
                    <p className="mt-0.5 text-xs text-neutral-500">
                      {formatCurrency(item.price)} each
                    </p>
                  </div>
                  <div className="flex items-center gap-2 rounded-xl border border-neutral-200 bg-[#fafaf8] px-1.5 py-1">
                    <button
                      type="button"
                      onClick={() => updateQuantity(item.id, -1)}
                      className="rounded-lg p-1 hover:bg-neutral-200 cursor-pointer"
                    >
                      <Minus className="h-3.5 w-3.5" />
                    </button>
                    <span className="min-w-[18px] text-center text-xs font-bold">{item.quantity}</span>
                    <button
                      type="button"
                      onClick={() => updateQuantity(item.id, 1)}
                      className="rounded-lg p-1 hover:bg-neutral-200 cursor-pointer"
                    >
                      <Plus className="h-3.5 w-3.5" />
                    </button>
                  </div>
                  <span className="w-20 text-right text-sm font-bold text-[#171717]">
                    {formatCurrency(item.price * item.quantity)}
                  </span>
                  <button
                    type="button"
                    onClick={() => removeItem(item.id)}
                    className="text-neutral-400 hover:text-red-600 cursor-pointer"
                    aria-label="Remove item"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                </div>
              ))}
            </div>
          </Card>

          <Card className="p-5">
            <h2 className="flex items-center gap-2 font-display text-base font-bold text-[#171717]">
              <MapPin className="h-4 w-4 text-[#f04438]" /> Delivery Address
            </h2>
            <div className="mt-3 space-y-2">
              <Input
                value={address}
                onChange={(e) => setAddress(e.target.value)}
                placeholder="Flat / Street / Landmark"
              />
              <p className="text-[11px] text-neutral-400">
                Drop-off coordinates: {(location.lat + 0.008).toFixed(4)},{" "}
                {(location.lng + 0.008).toFixed(4)}
              </p>
            </div>
          </Card>
        </div>

        {/* Summary */}
        <div>
          <Card className="sticky top-24 p-5">
            <h2 className="font-display text-base font-bold text-[#171717]">Bill Summary</h2>
            <div className="mt-4 space-y-2.5 text-sm">
              <div className="flex justify-between text-neutral-600">
                <span>Item subtotal</span>
                <span className="font-medium text-[#171717]">{formatCurrency(subtotal)}</span>
              </div>
              <div className="flex justify-between text-neutral-600">
                <span>Delivery fee</span>
                <span className="font-semibold text-[#16a34a]">
                  {deliveryFee === 0 ? "FREE" : formatCurrency(deliveryFee)}
                </span>
              </div>
              <div className="flex justify-between text-neutral-600">
                <span>Taxes (incl.)</span>
                <span className="font-medium text-[#171717]">{formatCurrency(taxes)}</span>
              </div>
              <div className="flex justify-between border-t border-neutral-100 pt-3 text-base font-extrabold text-[#171717]">
                <span>To Pay</span>
                <span>{formatCurrency(grandTotal)}</span>
              </div>
            </div>

            <div className="mt-4 rounded-xl bg-[#f0fdf4] p-3 text-[11px] text-[#15803d] flex items-start gap-2">
              <ShieldCheck className="h-4 w-4 shrink-0 mt-0.5" />
              <span>
                Protected by idempotent checkout (<code>Idempotency-Key</code>) and HMAC-SHA256
                payment verification.
              </span>
            </div>

            <Button
              onClick={handlePlaceOrder}
              disabled={placing}
              size="lg"
              className="mt-5 w-full"
            >
              {placing ? <Loader2 className="h-4 w-4 animate-spin" /> : null}
              Place Order • {formatCurrency(grandTotal)}
            </Button>

            {!user && (
              <p className="mt-3 text-center text-xs text-neutral-500">
                You&apos;ll be asked to{" "}
                <Link href="/login?next=/cart" className="font-semibold text-[#f04438] hover:underline">
                  sign in
                </Link>{" "}
                before placing your order.
              </p>
            )}
          </Card>
        </div>
      </div>
    </div>
  );
}
