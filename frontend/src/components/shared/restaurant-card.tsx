"use client";

import Link from "next/link";
import { motion } from "framer-motion";
import { Clock, Star, Tag } from "lucide-react";
import type { RestaurantCardView } from "@/lib/types";
import { cn, formatCurrency } from "@/lib/utils";

export function RestaurantCard({
  restaurant,
  index = 0,
}: {
  restaurant: RestaurantCardView;
  index?: number;
}) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 14 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true, amount: 0.2 }}
      transition={{ duration: 0.35, delay: Math.min(index * 0.05, 0.25) }}
    >
      <Link
        href={`/restaurants/${restaurant.id}`}
        className="group block overflow-hidden rounded-2xl border border-black/[0.06] bg-white shadow-[0_2px_10px_rgba(0,0,0,0.03)] transition-all duration-300 hover:-translate-y-1 hover:shadow-[0_14px_30px_rgba(0,0,0,0.08)]"
      >
        <div className="relative aspect-[16/10] w-full overflow-hidden bg-neutral-100">
          <img
            src={restaurant.image}
            alt={restaurant.name}
            className="h-full w-full object-cover transition-transform duration-500 group-hover:scale-105"
            loading="lazy"
          />
          <div className="absolute inset-0 bg-gradient-to-t from-black/60 via-transparent to-transparent" />

          {restaurant.offerTag && (
            <span className="absolute bottom-3 left-3 inline-flex items-center gap-1 rounded-lg bg-[#171717]/90 px-2.5 py-1 text-[11px] font-bold tracking-wide text-white backdrop-blur-sm">
              <Tag className="h-3 w-3 text-[#f04438]" />
              {restaurant.offerTag}
            </span>
          )}

          {!restaurant.open && (
            <div className="absolute inset-0 flex items-center justify-center bg-black/50 backdrop-blur-[2px]">
              <span className="rounded-full bg-white px-3.5 py-1 text-xs font-bold text-[#171717]">
                Currently Closed
              </span>
            </div>
          )}

          {restaurant.isShowcaseFallback && (
            <span className="absolute right-3 top-3 rounded-full bg-white/90 px-2 py-0.5 text-[10px] font-semibold uppercase tracking-wide text-neutral-600 backdrop-blur-sm">
              Preview
            </span>
          )}
        </div>

        <div className="p-4">
          <div className="flex items-start justify-between gap-2">
            <div className="min-w-0">
              <h3 className="truncate font-display text-base font-bold text-[#171717] group-hover:text-[#f04438] transition-colors">
                {restaurant.name}
              </h3>
              <p className="mt-0.5 truncate text-xs text-neutral-500">
                {restaurant.cuisine} • {restaurant.address || "Live Dispatch Zone"}
              </p>
            </div>
            <span className="inline-flex shrink-0 items-center gap-1 rounded-lg bg-[#16a34a] px-2 py-1 text-xs font-bold text-white">
              <Star className="h-3 w-3 fill-white" />
              {restaurant.rating.toFixed(1)}
            </span>
          </div>

          <div className="mt-3 flex items-center justify-between border-t border-neutral-100 pt-3 text-xs font-medium text-neutral-600">
            <span className="inline-flex items-center gap-1">
              <Clock className="h-3.5 w-3.5 text-neutral-400" />
              {restaurant.deliveryTimeMinutes} min
            </span>
            <span className={cn(restaurant.deliveryFee === 0 && "font-semibold text-[#16a34a]")}>
              {restaurant.deliveryFee === 0 ? "Free delivery" : `${formatCurrency(restaurant.deliveryFee)} delivery`}
            </span>
            <span>{formatCurrency(restaurant.priceForTwo)} for two</span>
          </div>
        </div>
      </Link>
    </motion.div>
  );
}
