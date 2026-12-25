"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { motion } from "framer-motion";
import {
  ArrowRight,
  Clock,
  Navigation,
  Search,
  ShieldCheck,
  Sparkles,
  Star,
  Tag,
  Zap,
} from "lucide-react";
import { FOOD_CATEGORIES, HERO_IMAGE, POPULAR_DISHES } from "@/lib/catalog";
import { formatCurrency } from "@/lib/utils";
import { useRestaurants } from "@/hooks/use-restaurants";
import { useAuth } from "@/components/providers/auth-provider";
import { homeRouteForRole } from "@/components/auth/role-guard";
import { RestaurantCard } from "@/components/shared/restaurant-card";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/card";

export default function HomePage() {
  const router = useRouter();
  const { user, loading: authLoading } = useAuth();
  const [searchQuery, setSearchQuery] = useState("");
  const {
    restaurants,
    showcaseRestaurants,
    source,
    errorMessage,
    errorStatus,
    isLoading,
    refetch,
  } = useRestaurants();

  const isNonCustomer = Boolean(user && (user.role === "RESTAURANT" || user.role === "RIDER"));

  useEffect(() => {
    if (!authLoading && isNonCustomer && user) {
      router.replace(homeRouteForRole(user.role));
    }
  }, [authLoading, isNonCustomer, user, router]);

  if (!authLoading && isNonCustomer) {
    return null;
  }

  function handleSearch(e: React.FormEvent) {
    e.preventDefault();
    const q = searchQuery.trim();
    router.push(q ? `/restaurants?q=${encodeURIComponent(q)}` : "/restaurants");
  }

  return (
    <div className="pb-10">
      {/* Hero Section */}
      <section className="relative overflow-hidden bg-[#171717] text-white">
        <img
          src={HERO_IMAGE}
          alt="Artisanal gourmet dishes"
          className="absolute inset-0 h-full w-full object-cover opacity-45"
        />
        <div className="absolute inset-0 bg-gradient-to-r from-[#171717] via-[#171717]/85 to-[#171717]/30" />

        <div className="relative mx-auto max-w-7xl px-4 py-20 sm:px-6 lg:py-28">
          <motion.div
            initial={{ opacity: 0, y: 18 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.45 }}
            className="max-w-2xl"
          >
            <span className="inline-flex items-center gap-2 rounded-full border border-white/15 bg-white/10 px-3.5 py-1.5 text-xs font-semibold text-white backdrop-blur-md">
              <span className="h-2 w-2 rounded-full bg-[#16a34a] animate-pulse" />
              Live delivery tracking • Fast pickup
            </span>

            <h1 className="mt-6 font-display text-4xl font-extrabold leading-[1.08] tracking-tight sm:text-5xl lg:text-6xl">
              Fresh food, <span className="text-[#f04438]">tracked live</span> to your door.
            </h1>

            <p className="mt-5 max-w-xl text-base leading-relaxed text-neutral-300 sm:text-lg">
              Order from top city kitchens, follow your delivery partner on a live map, and get
              accurate arrival updates every step of the way.
            </p>

            {/* Search Bar */}
            <form
              onSubmit={handleSearch}
              className="mt-8 flex flex-col gap-2 rounded-2xl bg-white p-2 shadow-2xl sm:flex-row sm:items-center"
            >
              <div className="flex flex-1 items-center gap-2.5 px-3">
                <Search className="h-5 w-5 shrink-0 text-neutral-400" />
                <input
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="Search restaurants, biryani, wood-fired pizza..."
                  className="h-11 w-full bg-transparent text-sm text-[#171717] placeholder:text-neutral-400 focus:outline-none"
                />
              </div>
              <Button type="submit" size="lg" className="rounded-xl px-7">
                Find Food <ArrowRight className="h-4 w-4" />
              </Button>
            </form>

            {/* Quick Trust Pills */}
            <div className="mt-8 flex flex-wrap items-center gap-6 text-xs font-medium text-neutral-300">
              <span className="inline-flex items-center gap-1.5">
                <Zap className="h-4 w-4 text-[#f04438]" /> Fast rider matching
              </span>
              <span className="inline-flex items-center gap-1.5">
                <Navigation className="h-4 w-4 text-[#16a34a]" /> Real-time map updates
              </span>
              <span className="inline-flex items-center gap-1.5">
                <ShieldCheck className="h-4 w-4 text-sky-400" /> Safe & secure payments
              </span>
            </div>
          </motion.div>
        </div>
      </section>

      {/* Categories Strip */}
      <section className="mx-auto mt-14 max-w-7xl px-4 sm:px-6">
        <div className="flex items-end justify-between">
          <div>
            <h2 className="font-display text-2xl font-extrabold text-[#171717]">
              What are you craving?
            </h2>
            <p className="mt-1 text-sm text-neutral-500">Explore curated cuisines near you</p>
          </div>
          <Link
            href="/restaurants"
            className="text-sm font-semibold text-[#f04438] hover:underline inline-flex items-center gap-1"
          >
            View all <ArrowRight className="h-4 w-4" />
          </Link>
        </div>

        <div className="mt-6 flex gap-5 overflow-x-auto pb-2 no-scrollbar">
          {FOOD_CATEGORIES.map((cat) => (
            <Link
              key={cat.id}
              href={`/restaurants?cuisine=${encodeURIComponent(cat.name)}`}
              className="group flex shrink-0 flex-col items-center gap-2.5"
            >
              <div className="h-24 w-24 overflow-hidden rounded-full border-2 border-white bg-neutral-100 shadow-md transition-transform duration-300 group-hover:-translate-y-1 group-hover:border-[#f04438]">
                <img
                  src={cat.image}
                  alt={cat.name}
                  className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-110"
                />
              </div>
              <span className="text-xs font-semibold text-neutral-800 group-hover:text-[#f04438] transition-colors">
                {cat.name}
              </span>
            </Link>
          ))}
        </div>
      </section>

      {/* Featured Restaurants */}
      <section className="mx-auto mt-16 max-w-7xl px-4 sm:px-6">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <div className="flex flex-wrap items-center gap-2.5">
              <h2 className="font-display text-2xl font-extrabold text-[#171717]">
                Featured Restaurants
              </h2>
              {source === "unauthenticated" && (
                <span className="rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 text-[11px] font-semibold text-amber-700">
                  Sign in to order live
                </span>
              )}
            </div>
            <p className="mt-1 text-sm text-neutral-500">
              Handpicked kitchens with fast preparation & real-time rider tracking
            </p>
          </div>
          <Link href="/restaurants">
            <Button variant="outline" size="sm" className="rounded-full">
              Browse All
            </Button>
          </Link>
        </div>

        {source === "error" && (
          <div className="mt-6 flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-red-200 bg-red-50 px-5 py-4 text-sm text-red-800">
            <div>
              <p className="font-bold">We couldn&apos;t load restaurants right now</p>
              <p className="mt-0.5 text-xs text-red-700">
                {errorMessage || "Please try again shortly."}
              </p>
            </div>
            <div className="flex items-center gap-2">
              {errorStatus === 401 && (
                <Link href="/login">
                  <Button size="sm">Sign in again</Button>
                </Link>
              )}
              <Button size="sm" variant="outline" onClick={() => void refetch()}>
                Retry
              </Button>
            </div>
          </div>
        )}

        {source === "empty" && (
          <div className="mt-6 rounded-2xl border border-dashed border-neutral-300 bg-white p-8 text-center">
            <p className="font-display text-base font-bold text-[#171717]">
              No restaurants available yet
            </p>
            <p className="mt-1 text-xs text-neutral-500">
              Check back soon or partner with us by creating a restaurant account.
            </p>
            <Link href="/register" className="mt-4 inline-block">
              <Button size="sm">Partner With Us</Button>
            </Link>
          </div>
        )}

        <div className="mt-6 grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
          {isLoading
            ? Array.from({ length: 3 }).map((_, idx) => (
                <div key={idx} className="space-y-3">
                  <Skeleton className="aspect-[16/10] w-full rounded-2xl" />
                  <Skeleton className="h-5 w-2/3" />
                  <Skeleton className="h-4 w-1/2" />
                </div>
              ))
            : restaurants.length > 0
            ? restaurants.slice(0, 6).map((r, i) => (
                <RestaurantCard key={r.id} restaurant={r} index={i} />
              ))
            : source !== "unauthenticated"
            ? null
            : showcaseRestaurants.slice(0, 6).map((r, i) => (
                <RestaurantCard key={r.id} restaurant={r} index={i} />
              ))}
        </div>
      </section>

      {/* Popular Dishes */}
      <section className="mx-auto mt-16 max-w-7xl px-4 sm:px-6">
        <div>
          <h2 className="font-display text-2xl font-extrabold text-[#171717]">Popular Dishes</h2>
          <p className="mt-1 text-sm text-neutral-500">Customer favorites ordered most this week</p>
        </div>

        <div className="mt-6 grid gap-5 sm:grid-cols-2 lg:grid-cols-4">
          {POPULAR_DISHES.map((dish) => {
            const targetId = restaurants[0]?.id ?? dish.restaurantId;
            return (
              <Link
                key={dish.id}
                href={`/restaurants/${targetId}`}
                className="group overflow-hidden rounded-2xl border border-black/[0.06] bg-white shadow-[0_2px_10px_rgba(0,0,0,0.03)] transition hover:-translate-y-1 hover:shadow-lg"
              >
                <div className="relative aspect-[4/3] overflow-hidden bg-neutral-100">
                  <img
                    src={dish.image}
                    alt={dish.name}
                    className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-105"
                  />
                  <span className="absolute right-2.5 top-2.5 inline-flex items-center gap-1 rounded-lg bg-white/95 px-2 py-0.5 text-[11px] font-bold text-[#171717] shadow-sm">
                    <Star className="h-3 w-3 fill-[#16a34a] text-[#16a34a]" />
                    {dish.rating}
                  </span>
                </div>
                <div className="p-4">
                  <div className="flex items-center gap-1.5">
                    <span
                      className={`h-2.5 w-2.5 rounded-sm border ${
                        dish.isVeg
                          ? "border-[#16a34a] bg-[#16a34a]"
                          : "border-[#f04438] bg-[#f04438]"
                      }`}
                    />
                    <span className="text-[11px] font-medium text-neutral-500 truncate">
                      {dish.restaurantName}
                    </span>
                  </div>
                  <h3 className="mt-1.5 line-clamp-1 font-display text-sm font-bold text-[#171717]">
                    {dish.name}
                  </h3>
                  <div className="mt-3 flex items-center justify-between">
                    <span className="text-sm font-bold text-[#171717]">
                      {formatCurrency(dish.price)}
                    </span>
                    <span className="rounded-lg bg-[#fef3f2] px-2.5 py-1 text-[11px] font-bold text-[#f04438] group-hover:bg-[#f04438] group-hover:text-white transition-colors">
                      Order →
                    </span>
                  </div>
                </div>
              </Link>
            );
          })}
        </div>
      </section>

      {/* Special Offers & Live Tracking Spotlight */}
      <section className="mx-auto mt-16 max-w-7xl px-4 sm:px-6">
        <div className="grid gap-6 lg:grid-cols-2">
          <div className="relative overflow-hidden rounded-3xl bg-gradient-to-br from-[#f04438] to-[#b42318] p-8 text-white shadow-xl shadow-[#f04438]/15">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-white/20 px-3 py-1 text-xs font-bold backdrop-blur-sm">
              <Tag className="h-3.5 w-3.5" /> Launch Offer
            </span>
            <h3 className="mt-4 font-display text-2xl font-extrabold sm:text-3xl">
              Zero delivery fee on live orders.
            </h3>
            <p className="mt-2 max-w-md text-sm text-red-100">
              Enjoy transparent menu pricing with free delivery on your next order from participating
              local kitchens.
            </p>
            <Link href="/restaurants" className="mt-6 inline-block">
              <Button variant="dark" className="rounded-full px-6">
                Explore Kitchens <ArrowRight className="h-4 w-4" />
              </Button>
            </Link>
          </div>

          <div className="relative overflow-hidden rounded-3xl bg-[#171717] p-8 text-white shadow-xl">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-500/20 px-3 py-1 text-xs font-bold text-emerald-300">
              <Sparkles className="h-3.5 w-3.5" /> Real-Time Updates
            </span>
            <h3 className="mt-4 font-display text-2xl font-extrabold sm:text-3xl">
              Track every turn in real time.
            </h3>
            <p className="mt-2 max-w-md text-sm text-neutral-300">
              Follow your delivery partner on the map, see updated arrival times, and ask our AI
              Assistant for instant order help.
            </p>
            <div className="mt-6 flex flex-wrap gap-3">
              <Link href="/orders">
                <Button className="rounded-full px-6">
                  <Clock className="h-4 w-4" /> Track an Order
                </Button>
              </Link>
              <Link href="/restaurants">
                <Button variant="outline" className="rounded-full border-white/20 bg-transparent text-white hover:bg-white/10">
                  Order Now
                </Button>
              </Link>
            </div>
          </div>
        </div>
      </section>
    </div>
  );
}
