import Link from "next/link";
import { Flame } from "lucide-react";

export function Footer() {
  return (
    <footer className="mt-20 border-t border-black/[0.06] bg-[#171717] text-neutral-300">
      <div className="mx-auto grid max-w-7xl gap-10 px-4 py-14 sm:px-6 md:grid-cols-4">
        <div className="md:col-span-2">
          <div className="flex items-center gap-2.5">
            <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-[#f04438] text-white">
              <Flame className="h-5 w-5 fill-white" />
            </span>
            <span className="font-display text-lg font-extrabold text-white">
              Tomato <span className="text-[#f04438]">Live</span>
            </span>
          </div>
          <p className="mt-4 max-w-sm text-sm leading-relaxed text-neutral-400">
            Real-time food delivery powered by Spring Boot, Redis GEO, Apache Kafka dispatch workers,
            and Server-Sent Events live rider tracking.
          </p>
        </div>
        <div>
          <h4 className="text-xs font-semibold uppercase tracking-widest text-neutral-500">
            Customers
          </h4>
          <ul className="mt-4 space-y-2.5 text-sm">
            <li><Link href="/restaurants" className="hover:text-white transition">Browse Restaurants</Link></li>
            <li><Link href="/cart" className="hover:text-white transition">Cart & Checkout</Link></li>
            <li><Link href="/orders" className="hover:text-white transition">Track Live Order</Link></li>
          </ul>
        </div>
        <div>
          <h4 className="text-xs font-semibold uppercase tracking-widest text-neutral-500">
            Operations
          </h4>
          <ul className="mt-4 space-y-2.5 text-sm">
            <li><Link href="/restaurant" className="hover:text-white transition">Restaurant Console</Link></li>
            <li><Link href="/rider" className="hover:text-white transition">Rider Hub</Link></li>
            <li><Link href="/admin" className="hover:text-white transition">Admin Dashboard</Link></li>
          </ul>
        </div>
      </div>
      <div className="border-t border-white/10">
        <div className="mx-auto flex max-w-7xl flex-col items-center justify-between gap-2 px-4 py-5 text-xs text-neutral-500 sm:flex-row sm:px-6">
          <span>© {new Date().getFullYear()} Tomato Live. Built for India AI Open Round 2.</span>
          <span>Live SSE • Redis GEO • Kafka Dispatch • Grounded AI Support</span>
        </div>
      </div>
    </footer>
  );
}
