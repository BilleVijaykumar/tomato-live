"use client";

import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { enrichRestaurant, SHOWCASE_RESTAURANTS } from "@/lib/catalog";
import type { RestaurantCardView } from "@/lib/types";
import { useAuth } from "@/components/providers/auth-provider";

export function useRestaurants() {
  const { user, loading: authLoading } = useAuth();

  const query = useQuery<RestaurantCardView[]>({
    queryKey: ["restaurants", user?.userId ?? "anon"],
    enabled: !authLoading,
    queryFn: async () => {
      if (!user) return SHOWCASE_RESTAURANTS;
      try {
        const remote = await api.restaurants.list();
        if (!remote || remote.length === 0) {
          return SHOWCASE_RESTAURANTS;
        }
        return remote.map((r, i) => enrichRestaurant(r, i));
      } catch {
        return SHOWCASE_RESTAURANTS;
      }
    },
  });

  const list = query.data ?? [];
  const isUsingShowcase = list.length > 0 && Boolean(list[0]?.isShowcaseFallback);

  return {
    ...query,
    restaurants: list,
    isUsingShowcase,
  };
}
