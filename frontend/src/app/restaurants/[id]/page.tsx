"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useMemo, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import {
  ArrowLeft,
  ArrowRight,
  Clock,
  MapPin,
  Minus,
  Plus,
  ShoppingBag,
  Star,
} from "lucide-react";
import { api } from "@/lib/api";
import { enrichRestaurant } from "@/lib/catalog";
import { useRestaurants } from "@/hooks/use-restaurants";
import { useAuth } from "@/components/providers/auth-provider";
import { useCart } from "@/components/providers/cart-provider";
import { formatCurrency, isUuid } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Card, Skeleton } from "@/components/ui/card";

export default function RestaurantDetailPage() {
  const { id } = useParams<{ id: string }>();
  const { user } = useAuth();
  const { restaurants, showcaseRestaurants, isLoading } = useRestaurants();
  const { cart, addItem, updateQuantity, subtotal, totalItems } = useCart();
  const [activeCategory, setActiveCategory] = useState("All");

  const cachedRestaurant = useMemo(
    () =>
      restaurants.find((r) => r.id === id) ??
      showcaseRestaurants.find((r) => r.id === id) ??
      null,
    [restaurants, showcaseRestaurants, id]
  );

  // Direct backend lookup fallback for real UUID deep links
  const remoteQuery = useQuery({
    queryKey: ["restaurant-detail", id, user?.userId],
    enabled: Boolean(user && isUuid(id) && !cachedRestaurant),
    queryFn: async () => enrichRestaurant(await api.restaurants.getById(id)),
  });

  const restaurant = cachedRestaurant ?? remoteQuery.data ?? null;

  const categories = useMemo(() => {
    if (!restaurant) return ["All"];
    const set = new Set(restaurant.menu.map((m) => m.category));
    return ["All", ...Array.from(set)];
  }, [restaurant]);

  const visibleItems = useMemo(() => {
    if (!restaurant) return [];
    if (activeCategory === "All") return restaurant.menu;
    return restaurant.menu.filter((m) => m.category === activeCategory);
  }, [restaurant, activeCategory]);

  if (isLoading || (remoteQuery.isLoading && !cachedRestaurant)) {
    return (
      <div className="mx-auto max-w-7xl px-4 py-8 sm:px-6 space-y-6">
        <Skeleton className="h-64 w-full rounded-3xl" />
        <Skeleton className="h-40 w-full rounded-2xl" />
      </div>
    );
  }

  if (!restaurant) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h2 className="font-display text-2xl font-bold text-[#171717]">Restaurant not found</h2>
        <p className="mt-2 text-sm text-neutral-500">
          This restaurant may require signing in or may no longer be available.
        </p>
        <Link href="/restaurants" className="mt-6 inline-block">
          <Button variant="dark">Back to Restaurants</Button>
        </Link>
      </div>
    );
  }

  function qtyFor(itemId: string): number {
    if (cart.restaurantId !== restaurant?.id) return 0;
    return cart.items.find((i) => i.id === itemId)?.quantity ?? 0;
  }

  return (
    <div className="mx-auto max-w-7xl px-4 py-8 sm:px-6">
      <Link
        href="/restaurants"
        className="inline-flex items-center gap-1.5 text-sm font-semibold text-neutral-600 hover:text-[#171717] mb-5"
      >
        <ArrowLeft className="h-4 w-4" /> Back to restaurants
      </Link>

      {/* Banner */}
      <div className="relative h-64 overflow-hidden rounded-3xl bg-[#171717] shadow-lg sm:h-72">
        <img
          src={restaurant.banner}
          alt={restaurant.name}
          className="h-full w-full object-cover opacity-80"
        />
        <div className="absolute inset-0 bg-gradient-to-t from-black/85 via-black/35 to-transparent" />
        <div className="absolute bottom-6 left-6 right-6 flex flex-col justify-between gap-4 text-white sm:flex-row sm:items-end">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <span className="rounded-full bg-[#f04438] px-3 py-0.5 text-xs font-bold">
                {restaurant.cuisine}
              </span>
              {restaurant.isShowcaseFallback && (
                <span className="rounded-full bg-white/20 px-3 py-0.5 text-[11px] font-semibold backdrop-blur-sm">
                  Preview catalog — sign in with real backend kitchen to place orders
                </span>
              )}
            </div>
            <h1 className="mt-2 font-display text-3xl font-extrabold sm:text-4xl">
              {restaurant.name}
            </h1>
            <p className="mt-1 flex items-center gap-1.5 text-sm text-neutral-200">
              <MapPin className="h-4 w-4 text-[#f04438]" />
              {restaurant.address || `${restaurant.lat.toFixed(4)}, ${restaurant.lng.toFixed(4)}`}
            </p>
          </div>
          <div className="flex items-center gap-4 rounded-2xl bg-white/15 px-5 py-3 backdrop-blur-md">
            <div className="text-center">
              <p className="inline-flex items-center gap-1 text-base font-bold text-white">
                <Star className="h-4 w-4 fill-[#16a34a] text-[#16a34a]" />
                {restaurant.rating.toFixed(1)}
              </p>
              <p className="text-[11px] text-neutral-200">Rating</p>
            </div>
            <div className="h-8 w-px bg-white/20" />
            <div className="text-center">
              <p className="inline-flex items-center gap-1 text-base font-bold text-white">
                <Clock className="h-4 w-4 text-amber-300" />
                {restaurant.deliveryTimeMinutes}m
              </p>
              <p className="text-[11px] text-neutral-200">ETA</p>
            </div>
            <div className="h-8 w-px bg-white/20" />
            <div className="text-center">
              <p className="text-base font-bold text-emerald-300">Free</p>
              <p className="text-[11px] text-neutral-200">Delivery</p>
            </div>
          </div>
        </div>
      </div>

      {/* Menu Notice */}
      <p className="mt-4 text-xs text-neutral-500">
        Menu items are displayed from our curated catalog; orders are submitted directly to{" "}
        <code className="rounded bg-neutral-100 px-1.5 py-0.5 text-[11px]">POST /api/orders</code>{" "}
        with exact computed item totals.
      </p>

      {/* Main Content */}
      <div className="mt-6 grid gap-8 lg:grid-cols-3">
        <div className="lg:col-span-2">
          {/* Category Tabs */}
          <div className="flex gap-2 overflow-x-auto pb-2 no-scrollbar">
            {categories.map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setActiveCategory(cat)}
                className={`shrink-0 rounded-full px-4 py-2 text-xs font-semibold transition cursor-pointer ${
                  activeCategory === cat
                    ? "bg-[#171717] text-white"
                    : "bg-white border border-neutral-200 text-neutral-600 hover:bg-neutral-50"
                }`}
              >
                {cat}
              </button>
            ))}
          </div>

          {/* Menu Items */}
          <div className="mt-5 space-y-4">
            {visibleItems.map((item) => {
              const qty = qtyFor(item.id);
              return (
                <Card
                  key={item.id}
                  className="flex flex-col justify-between gap-4 p-4 transition hover:shadow-md sm:flex-row sm:items-center"
                >
                  <div className="flex-1 min-w-0">
                    <div className="flex items-center gap-2">
                      <span
                        className={`inline-block h-3 w-3 rounded-sm border ${
                          item.isVeg
                            ? "border-[#16a34a] bg-[#16a34a]"
                            : "border-[#f04438] bg-[#f04438]"
                        }`}
                      />
                      {item.bestseller && (
                        <span className="rounded bg-amber-50 px-1.5 py-0.5 text-[10px] font-bold uppercase tracking-wider text-amber-700">
                          Bestseller
                        </span>
                      )}
                      {item.rating && (
                        <span className="inline-flex items-center gap-0.5 text-[11px] font-semibold text-neutral-500">
                          <Star className="h-3 w-3 fill-amber-400 text-amber-400" />
                          {item.rating}
                        </span>
                      )}
                    </div>
                    <h3 className="mt-1.5 font-display text-base font-bold text-[#171717]">
                      {item.name}
                    </h3>
                    <p className="mt-1 text-xs leading-relaxed text-neutral-500">
                      {item.description}
                    </p>
                    <p className="mt-2.5 text-sm font-extrabold text-[#171717]">
                      {formatCurrency(item.price)}
                    </p>
                  </div>

                  <div className="relative h-28 w-full shrink-0 sm:w-32">
                    <img
                      src={item.image}
                      alt={item.name}
                      className="h-full w-full rounded-xl object-cover bg-neutral-100"
                    />
                    <div className="absolute -bottom-3 left-1/2 -translate-x-1/2">
                      {qty === 0 ? (
                        <button
                          type="button"
                          onClick={() =>
                            addItem(
                              {
                                id: restaurant.id,
                                name: restaurant.name,
                                isShowcase: restaurant.isShowcaseFallback,
                              },
                              {
                                id: item.id,
                                name: item.name,
                                price: item.price,
                                image: item.image,
                                isVeg: item.isVeg,
                              }
                            )
                          }
                          className="h-9 rounded-xl border border-neutral-200 bg-white px-5 text-xs font-extrabold uppercase tracking-wide text-[#16a34a] shadow-md transition hover:bg-[#16a34a] hover:text-white cursor-pointer"
                        >
                          Add +
                        </button>
                      ) : (
                        <div className="flex h-9 items-center gap-2 rounded-xl bg-[#16a34a] px-2 text-white shadow-md">
                          <button
                            type="button"
                            onClick={() => updateQuantity(item.id, -1)}
                            className="p-1 hover:opacity-80 cursor-pointer"
                            aria-label="Decrease quantity"
                          >
                            <Minus className="h-3.5 w-3.5" />
                          </button>
                          <span className="min-w-[16px] text-center text-xs font-bold">{qty}</span>
                          <button
                            type="button"
                            onClick={() => updateQuantity(item.id, 1)}
                            className="p-1 hover:opacity-80 cursor-pointer"
                            aria-label="Increase quantity"
                          >
                            <Plus className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      )}
                    </div>
                  </div>
                </Card>
              );
            })}
          </div>
        </div>

        {/* Sticky Cart Summary */}
        <div>
          <div className="sticky top-24">
            <Card className="p-5">
              <div className="flex items-center justify-between border-b border-neutral-100 pb-3">
                <h3 className="flex items-center gap-2 font-display text-base font-bold text-[#171717]">
                  <ShoppingBag className="h-4 w-4 text-[#f04438]" /> Your Cart
                </h3>
                <span className="rounded-full bg-neutral-100 px-2.5 py-0.5 text-xs font-semibold text-neutral-600">
                  {totalItems} item(s)
                </span>
              </div>

              {cart.items.length === 0 ? (
                <div className="py-10 text-center">
                  <ShoppingBag className="mx-auto h-10 w-10 text-neutral-200" />
                  <p className="mt-3 text-sm font-medium text-neutral-500">Your cart is empty</p>
                  <p className="mt-1 text-xs text-neutral-400">
                    Add delicious dishes from the menu to get started.
                  </p>
                </div>
              ) : (
                <>
                  <p className="mt-3 text-xs font-medium text-neutral-500">
                    From <span className="font-bold text-[#171717]">{cart.restaurantName}</span>
                  </p>
                  <div className="mt-3 max-h-60 space-y-2.5 overflow-y-auto pr-1">
                    {cart.items.map((item) => (
                      <div key={item.id} className="flex items-center justify-between gap-2 text-xs">
                        <span className="truncate font-medium text-[#171717]">
                          {item.quantity}× {item.name}
                        </span>
                        <span className="shrink-0 font-bold text-neutral-800">
                          {formatCurrency(item.price * item.quantity)}
                        </span>
                      </div>
                    ))}
                  </div>
                  <div className="mt-4 flex items-center justify-between border-t border-neutral-100 pt-3 text-sm font-extrabold text-[#171717]">
                    <span>Subtotal</span>
                    <span>{formatCurrency(subtotal)}</span>
                  </div>
                  <Link href="/cart" className="mt-4 block">
                    <Button className="w-full" size="lg">
                      Proceed to Checkout <ArrowRight className="h-4 w-4" />
                    </Button>
                  </Link>
                </>
              )}
            </Card>
          </div>
        </div>
      </div>
    </div>
  );
}
