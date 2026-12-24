"use client";

import { Suspense, useMemo, useState } from "react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { AlertCircle, RefreshCw, Search, SlidersHorizontal, Star, Store, X } from "lucide-react";
import { useRestaurants } from "@/hooks/use-restaurants";
import { RestaurantCard } from "@/components/shared/restaurant-card";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/card";
import { cn } from "@/lib/utils";

const CUISINES = ["All", "Pizza", "Biryani", "Burgers", "Chinese", "South Indian"];

function RestaurantsContent() {
  const params = useSearchParams();
  const initialQuery = params.get("q") ?? "";
  const initialCuisine = params.get("cuisine") ?? "All";

  const {
    restaurants,
    showcaseRestaurants,
    source,
    errorMessage,
    errorStatus,
    isLoading,
    refetch,
  } = useRestaurants();
  const [showDemoPreview, setShowDemoPreview] = useState(false);
  const [query, setQuery] = useState(initialQuery);
  const [cuisine, setCuisine] = useState(
    CUISINES.includes(initialCuisine) ? initialCuisine : "All"
  );
  const [minRating, setMinRating] = useState<number>(0);
  const [maxTime, setMaxTime] = useState<number>(60);
  const [openOnly, setOpenOnly] = useState(false);
  const [sortBy, setSortBy] = useState<"rating" | "time" | "price">("rating");

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    return restaurants
      .filter((r) => {
        if (q && !r.name.toLowerCase().includes(q) && !r.cuisine.toLowerCase().includes(q)) {
          return false;
        }
        if (cuisine !== "All" && r.cuisine !== cuisine) return false;
        if (r.rating < minRating) return false;
        if (r.deliveryTimeMinutes > maxTime) return false;
        if (openOnly && !r.open) return false;
        return true;
      })
      .sort((a, b) => {
        if (sortBy === "time") return a.deliveryTimeMinutes - b.deliveryTimeMinutes;
        if (sortBy === "price") return a.priceForTwo - b.priceForTwo;
        return b.rating - a.rating;
      });
  }, [restaurants, query, cuisine, minRating, maxTime, openOnly, sortBy]);

  return (
    <div className="mx-auto max-w-7xl px-4 py-10 sm:px-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="font-display text-3xl font-extrabold text-[#171717]">Restaurants</h1>
          <p className="mt-1 text-sm text-neutral-500">
            {source === "live"
              ? `${filtered.length} live backend restaurant(s) available for ordering`
              : source === "unauthenticated"
              ? "Showing preview showcase kitchens (sign in to load live backend restaurants)."
              : source === "empty"
              ? "No live restaurants exist in the backend database yet."
              : "Could not load live restaurants from the backend."}
          </p>
        </div>

        {/* Search Input */}
        <div className="relative w-full sm:w-80">
          <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-neutral-400" />
          <input
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Filter by name or cuisine..."
            className="h-11 w-full rounded-full border border-neutral-200 bg-white pl-10 pr-9 text-sm shadow-xs focus:border-[#f04438] focus:outline-none focus:ring-2 focus:ring-[#f04438]/15"
          />
          {query && (
            <button
              type="button"
              onClick={() => setQuery("")}
              className="absolute right-3 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-700 cursor-pointer"
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </div>
      </div>

      {/* Filters Toolbar */}
      <div className="mt-6 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-black/[0.06] bg-white p-3 shadow-xs">
        <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
          {CUISINES.map((c) => (
            <button
              key={c}
              type="button"
              onClick={() => setCuisine(c)}
              className={cn(
                "shrink-0 rounded-full px-3.5 py-1.5 text-xs font-semibold transition cursor-pointer",
                cuisine === c
                  ? "bg-[#171717] text-white"
                  : "bg-neutral-100 text-neutral-600 hover:bg-neutral-200"
              )}
            >
              {c}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setMinRating((r) => (r >= 4.7 ? 0 : 4.7))}
            className={cn(
              "inline-flex items-center gap-1 rounded-full border px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
              minRating > 0
                ? "border-[#16a34a] bg-[#f0fdf4] text-[#15803d]"
                : "border-neutral-200 text-neutral-600 hover:bg-neutral-50"
            )}
          >
            <Star className="h-3 w-3 fill-current" /> 4.7+
          </button>

          <button
            type="button"
            onClick={() => setMaxTime((t) => (t <= 25 ? 60 : 25))}
            className={cn(
              "rounded-full border px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
              maxTime <= 25
                ? "border-[#f04438] bg-[#fef3f2] text-[#d92d20]"
                : "border-neutral-200 text-neutral-600 hover:bg-neutral-50"
            )}
          >
            Under 25 min
          </button>

          <button
            type="button"
            onClick={() => setOpenOnly((o) => !o)}
            className={cn(
              "rounded-full border px-3 py-1.5 text-xs font-semibold transition cursor-pointer",
              openOnly
                ? "border-[#171717] bg-[#171717] text-white"
                : "border-neutral-200 text-neutral-600 hover:bg-neutral-50"
            )}
          >
            Open now
          </button>

          <div className="inline-flex items-center gap-1.5 rounded-full border border-neutral-200 bg-white px-3 py-1.5 text-xs font-semibold text-neutral-700">
            <SlidersHorizontal className="h-3.5 w-3.5 text-neutral-400" />
            <select
              value={sortBy}
              onChange={(e) => setSortBy(e.target.value as "rating" | "time" | "price")}
              className="bg-transparent focus:outline-none cursor-pointer"
              aria-label="Sort restaurants"
            >
              <option value="rating">Top Rated</option>
              <option value="time">Fastest Delivery</option>
              <option value="price">Price: Low to High</option>
            </select>
          </div>
        </div>
      </div>

      {/* Error / Empty Backend States */}
      {source === "error" && (
        <div className="mt-6 flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-red-200 bg-red-50 p-5 text-sm text-red-800">
          <div className="flex items-start gap-3">
            <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-red-600" />
            <div>
              <p className="font-bold">Failed to fetch live restaurants (GET /api/restaurants)</p>
              <p className="mt-0.5 text-xs text-red-700">
                {errorMessage}
                {errorStatus ? ` (HTTP ${errorStatus})` : ""}
              </p>
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {errorStatus === 401 && (
              <Link href="/login?next=/restaurants">
                <Button size="sm">Sign In Again</Button>
              </Link>
            )}
            <Button size="sm" variant="outline" onClick={() => void refetch()}>
              <RefreshCw className="h-3.5 w-3.5" /> Retry
            </Button>
            <Button
              size="sm"
              variant="ghost"
              onClick={() => setShowDemoPreview((s) => !s)}
            >
              {showDemoPreview ? "Hide Demo Preview" : "Browse Demo Preview"}
            </Button>
          </div>
        </div>
      )}

      {source === "empty" && (
        <div className="mt-8 rounded-3xl border border-dashed border-neutral-300 bg-white p-12 text-center">
          <Store className="mx-auto h-10 w-10 text-neutral-300" />
          <h3 className="mt-4 font-display text-lg font-bold text-[#171717]">
            No live restaurants in the backend yet
          </h3>
          <p className="mx-auto mt-1 max-w-md text-sm text-neutral-500">
            Your backend returned an empty list from <code>GET /api/restaurants</code>. Register a
            Restaurant Owner account to add a real kitchen and accept live orders.
          </p>
          <div className="mt-5 flex flex-wrap justify-center gap-3">
            <Link href="/register">
              <Button size="sm">Register a Restaurant</Button>
            </Link>
            <Button
              size="sm"
              variant="outline"
              onClick={() => setShowDemoPreview((s) => !s)}
            >
              {showDemoPreview ? "Hide Demo Preview" : "View Demo Preview"}
            </Button>
          </div>
        </div>
      )}

      {/* Results */}
      {isLoading ? (
        <div className="mt-8 grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
          {Array.from({ length: 6 }).map((_, idx) => (
            <div key={idx} className="space-y-3">
              <Skeleton className="aspect-[16/10] w-full rounded-2xl" />
              <Skeleton className="h-5 w-2/3" />
              <Skeleton className="h-4 w-1/2" />
            </div>
          ))}
        </div>
      ) : (source === "live" || source === "unauthenticated") && filtered.length === 0 ? (
        <div className="mt-16 rounded-3xl border border-dashed border-neutral-300 bg-white p-14 text-center">
          <Search className="mx-auto h-10 w-10 text-neutral-300" />
          <h3 className="mt-4 font-display text-lg font-bold text-[#171717]">
            No matching restaurants
          </h3>
          <p className="mt-1 text-sm text-neutral-500">
            Try clearing your filters or searching another cuisine.
          </p>
        </div>
      ) : (source === "live" || source === "unauthenticated") ? (
        <div className="mt-8 grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
          {filtered.map((r, i) => (
            <RestaurantCard key={r.id} restaurant={r} index={i} />
          ))}
        </div>
      ) : null}

      {/* Clearly Separated Demo Preview Section */}
      {showDemoPreview && (source === "empty" || source === "error") && (
        <section className="mt-12">
          <div className="mb-4 flex items-center gap-2.5">
            <h2 className="font-display text-xl font-bold text-[#171717]">
              Demo Preview Kitchens
            </h2>
            <span className="rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 text-[11px] font-semibold text-amber-700">
              Preview only — not connected to checkout
            </span>
          </div>
          <div className="grid gap-6 sm:grid-cols-2 lg:grid-cols-3">
            {showcaseRestaurants.map((r, i) => (
              <RestaurantCard key={r.id} restaurant={r} index={i} />
            ))}
          </div>
        </section>
      )}
    </div>
  );
}

export default function RestaurantsPage() {
  return (
    <Suspense fallback={<div className="mx-auto max-w-7xl px-4 py-10 sm:px-6"><Skeleton className="h-96 w-full rounded-3xl" /></div>}>
      <RestaurantsContent />
    </Suspense>
  );
}
