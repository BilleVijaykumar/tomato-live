"use client";

import { useQuery } from "@tanstack/react-query";
import { api, ApiError } from "@/lib/api";
import { enrichRestaurant, SHOWCASE_RESTAURANTS } from "@/lib/catalog";
import type { RestaurantCardView } from "@/lib/types";
import { useAuth } from "@/components/providers/auth-provider";

export type RestaurantDataSource = "live" | "empty" | "error" | "unauthenticated";

interface RestaurantLoadResult {
  source: RestaurantDataSource;
  liveRestaurants: RestaurantCardView[];
  errorMessage?: string;
  errorStatus?: number;
  errorCode?: string;
}

export function useRestaurants() {
  const { user, loading: authLoading } = useAuth();

  const query = useQuery<RestaurantLoadResult>({
    queryKey: ["restaurants", user?.userId ?? "anon"],
    enabled: !authLoading,
    queryFn: async (): Promise<RestaurantLoadResult> => {
      if (!user) {
        return {
          source: "unauthenticated",
          liveRestaurants: [],
        };
      }

      try {
        const remote = await api.restaurants.list();
        if (!Array.isArray(remote)) {
          return {
            source: "error",
            liveRestaurants: [],
            errorMessage: "Unexpected response format from GET /api/restaurants.",
          };
        }
        if (remote.length === 0) {
          return {
            source: "empty",
            liveRestaurants: [],
          };
        }
        return {
          source: "live",
          liveRestaurants: remote.map((r, i) => enrichRestaurant(r, i)),
        };
      } catch (err) {
        const apiErr = err instanceof ApiError ? err : null;
        return {
          source: "error",
          liveRestaurants: [],
          errorStatus: apiErr?.status,
          errorCode: apiErr?.code,
          errorMessage:
            apiErr?.message ?? "Unable to load live restaurants from the backend.",
        };
      }
    },
  });

  const result = query.data;
  const source: RestaurantDataSource = result?.source ?? (user ? "empty" : "unauthenticated");
  const liveRestaurants = result?.liveRestaurants ?? [];
  const isUsingShowcase = source === "unauthenticated";

  // Live users see real backend restaurants ONLY (never silently masked by demo kitchens).
  // Signed-out visitors see clearly-badged preview kitchens while browsing.
  const restaurants =
    source === "live"
      ? liveRestaurants
      : source === "unauthenticated"
      ? SHOWCASE_RESTAURANTS
      : [];

  return {
    ...query,
    source,
    restaurants,
    liveRestaurants,
    showcaseRestaurants: SHOWCASE_RESTAURANTS,
    isUsingShowcase,
    errorMessage: result?.errorMessage,
    errorStatus: result?.errorStatus,
    errorCode: result?.errorCode,
  };
}
