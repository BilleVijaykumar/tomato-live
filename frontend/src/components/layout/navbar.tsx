"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useState } from "react";
import {
  ChevronDown,
  Flame,
  LayoutDashboard,
  LogOut,
  MapPin,
  Menu,
  Package,
  Search,
  ShoppingBag,
  Store,
  Bike,
  X,
  User as UserIcon,
} from "lucide-react";
import { CITY_LOCATIONS } from "@/lib/catalog";
import { cn } from "@/lib/utils";
import { useAuth } from "@/components/providers/auth-provider";
import { useCart } from "@/components/providers/cart-provider";
import { Button } from "@/components/ui/button";

export function Navbar() {
  const pathname = usePathname();
  const router = useRouter();
  const { user, logout } = useAuth();
  const { location, setLocation, totalItems } = useCart();
  const [locOpen, setLocOpen] = useState(false);
  const [mobileOpen, setMobileOpen] = useState(false);
  const [userOpen, setUserOpen] = useState(false);

  const dashboardLink =
    user?.role === "RESTAURANT"
      ? { href: "/restaurant", label: "Restaurant Console", icon: Store }
      : user?.role === "RIDER"
      ? { href: "/rider", label: "Rider Hub", icon: Bike }
      : user?.role === "ADMIN"
      ? { href: "/admin", label: "Admin Console", icon: LayoutDashboard }
      : null;

  const navLinks = [
    { href: "/", label: "Home" },
    { href: "/restaurants", label: "Restaurants" },
    { href: "/orders", label: "Track Order" },
  ];

  async function handleLogout() {
    await logout();
    setUserOpen(false);
    router.push("/");
  }

  return (
    <header className="sticky top-0 z-40 w-full border-b border-black/[0.06] bg-[#fafaf8]/90 backdrop-blur-xl">
      <div className="mx-auto flex h-[72px] max-w-7xl items-center justify-between gap-4 px-4 sm:px-6">
        {/* Brand + Location */}
        <div className="flex items-center gap-4">
          <Link href="/" className="flex items-center gap-2.5 group">
            <span className="flex h-10 w-10 items-center justify-center rounded-2xl bg-[#f04438] text-white shadow-sm shadow-[#f04438]/30 transition-transform group-hover:scale-105">
              <Flame className="h-5 w-5 fill-white" />
            </span>
            <div className="flex flex-col leading-none">
              <span className="font-display text-lg font-extrabold tracking-tight text-[#171717]">
                Tomato <span className="text-[#f04438]">Live</span>
              </span>
              <span className="text-[10px] font-semibold uppercase tracking-[0.14em] text-neutral-400">
                Real-time Delivery
              </span>
            </div>
          </Link>

          {/* Location Selector */}
          <div className="relative hidden lg:block">
            <button
              type="button"
              onClick={() => setLocOpen((o) => !o)}
              className="flex items-center gap-2 rounded-full border border-neutral-200/80 bg-white px-3.5 py-2 text-xs font-medium text-[#171717] shadow-xs transition hover:border-neutral-300 cursor-pointer"
            >
              <MapPin className="h-3.5 w-3.5 text-[#f04438]" />
              <span className="max-w-[160px] truncate">{location.label}</span>
              <ChevronDown className="h-3.5 w-3.5 text-neutral-400" />
            </button>
            {locOpen && (
              <div
                className="absolute left-0 mt-2 w-64 rounded-2xl border border-black/[0.06] bg-white p-1.5 shadow-xl"
                onMouseLeave={() => setLocOpen(false)}
              >
                <p className="px-3 py-1.5 text-[11px] font-semibold uppercase tracking-wider text-neutral-400">
                  Delivery Location
                </p>
                {CITY_LOCATIONS.map((loc) => (
                  <button
                    key={loc.label}
                    type="button"
                    onClick={() => {
                      setLocation(loc);
                      setLocOpen(false);
                    }}
                    className={cn(
                      "flex w-full items-center gap-2 rounded-xl px-3 py-2 text-left text-xs font-medium transition cursor-pointer",
                      location.label === loc.label
                        ? "bg-[#fef3f2] text-[#d92d20]"
                        : "text-neutral-700 hover:bg-neutral-50"
                    )}
                  >
                    <MapPin className="h-3.5 w-3.5 shrink-0" />
                    <span className="truncate">{loc.label}</span>
                  </button>
                ))}
              </div>
            )}
          </div>
        </div>

        {/* Desktop Nav */}
        <nav className="hidden md:flex items-center gap-1">
          {navLinks.map((link) => {
            const active =
              link.href === "/" ? pathname === "/" : pathname.startsWith(link.href);
            return (
              <Link
                key={link.href}
                href={link.href}
                className={cn(
                  "rounded-full px-4 py-2 text-sm font-medium transition",
                  active
                    ? "bg-[#171717] text-white"
                    : "text-neutral-600 hover:bg-neutral-100 hover:text-[#171717]"
                )}
              >
                {link.label}
              </Link>
            );
          })}
          {dashboardLink && (
            <Link
              href={dashboardLink.href}
              className={cn(
                "flex items-center gap-1.5 rounded-full px-4 py-2 text-sm font-semibold transition",
                pathname.startsWith(dashboardLink.href)
                  ? "bg-[#f04438] text-white"
                  : "bg-[#fef3f2] text-[#d92d20] hover:bg-[#fee4e2]"
              )}
            >
              <dashboardLink.icon className="h-3.5 w-3.5" />
              {dashboardLink.label}
            </Link>
          )}
        </nav>

        {/* Actions */}
        <div className="flex items-center gap-2">
          <Link
            href="/restaurants"
            className="hidden sm:flex h-10 w-10 items-center justify-center rounded-full border border-neutral-200/80 bg-white text-neutral-600 transition hover:border-neutral-300 hover:text-[#171717]"
            aria-label="Search restaurants"
          >
            <Search className="h-4 w-4" />
          </Link>

          <Link
            href="/cart"
            className="relative flex h-10 items-center gap-2 rounded-full border border-neutral-200/80 bg-white px-3.5 text-sm font-semibold text-[#171717] transition hover:border-[#f04438]/40 hover:bg-[#fef3f2]"
            aria-label="Open cart"
          >
            <ShoppingBag className="h-4 w-4 text-[#f04438]" />
            <span className="hidden sm:inline">Cart</span>
            {totalItems > 0 && (
              <span className="flex h-5 min-w-5 items-center justify-center rounded-full bg-[#f04438] px-1.5 text-[11px] font-bold text-white">
                {totalItems}
              </span>
            )}
          </Link>

          {user ? (
            <div className="relative">
              <button
                type="button"
                onClick={() => setUserOpen((o) => !o)}
                className="flex h-10 items-center gap-2 rounded-full bg-[#171717] px-3.5 text-xs font-semibold text-white transition hover:bg-[#262626] cursor-pointer"
              >
                <UserIcon className="h-3.5 w-3.5" />
                <span className="hidden sm:inline max-w-[100px] truncate">
                  {user.name || user.email.split("@")[0]}
                </span>
                <span className="hidden lg:inline rounded-full bg-white/15 px-1.5 py-0.5 text-[10px] uppercase tracking-wide">
                  {user.role}
                </span>
              </button>
              {userOpen && (
                <div
                  className="absolute right-0 mt-2 w-60 rounded-2xl border border-black/[0.06] bg-white p-2 shadow-xl"
                  onMouseLeave={() => setUserOpen(false)}
                >
                  <div className="border-b border-neutral-100 px-3 py-2 mb-1">
                    <p className="truncate text-sm font-semibold text-[#171717]">{user.email}</p>
                    <p className="text-[11px] font-medium text-[#f04438]">{user.role} Account</p>
                  </div>
                  <Link
                    href="/orders"
                    onClick={() => setUserOpen(false)}
                    className="flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium text-neutral-700 hover:bg-neutral-50"
                  >
                    <Package className="h-4 w-4" /> My Orders & Tracking
                  </Link>
                  <Link
                    href="/restaurant"
                    onClick={() => setUserOpen(false)}
                    className="flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium text-neutral-700 hover:bg-neutral-50"
                  >
                    <Store className="h-4 w-4" /> Restaurant Console
                  </Link>
                  <Link
                    href="/rider"
                    onClick={() => setUserOpen(false)}
                    className="flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium text-neutral-700 hover:bg-neutral-50"
                  >
                    <Bike className="h-4 w-4" /> Rider Hub
                  </Link>
                  <Link
                    href="/admin"
                    onClick={() => setUserOpen(false)}
                    className="flex items-center gap-2 rounded-xl px-3 py-2 text-xs font-medium text-neutral-700 hover:bg-neutral-50"
                  >
                    <LayoutDashboard className="h-4 w-4" /> Admin Console
                  </Link>
                  <button
                    type="button"
                    onClick={handleLogout}
                    className="mt-1 flex w-full items-center gap-2 rounded-xl px-3 py-2 text-xs font-semibold text-red-600 hover:bg-red-50 cursor-pointer"
                  >
                    <LogOut className="h-4 w-4" /> Sign out
                  </button>
                </div>
              )}
            </div>
          ) : (
            <Link href="/login">
              <Button size="sm" variant="dark" className="rounded-full px-4">
                Sign in
              </Button>
            </Link>
          )}

          <button
            type="button"
            onClick={() => setMobileOpen((o) => !o)}
            className="flex md:hidden h-10 w-10 items-center justify-center rounded-full border border-neutral-200 bg-white text-neutral-700 cursor-pointer"
            aria-label="Toggle menu"
          >
            {mobileOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>
        </div>
      </div>

      {/* Mobile Drawer */}
      {mobileOpen && (
        <div className="border-t border-black/[0.06] bg-white px-4 py-4 md:hidden">
          <div className="flex flex-col gap-1">
            {navLinks.map((link) => (
              <Link
                key={link.href}
                href={link.href}
                onClick={() => setMobileOpen(false)}
                className="rounded-xl px-3 py-2.5 text-sm font-semibold text-neutral-800 hover:bg-neutral-100"
              >
                {link.label}
              </Link>
            ))}
            <div className="my-2 h-px bg-neutral-100" />
            <Link href="/restaurant" onClick={() => setMobileOpen(false)} className="rounded-xl px-3 py-2 text-sm text-neutral-600 hover:bg-neutral-100">
              Restaurant Console
            </Link>
            <Link href="/rider" onClick={() => setMobileOpen(false)} className="rounded-xl px-3 py-2 text-sm text-neutral-600 hover:bg-neutral-100">
              Rider Hub
            </Link>
            <Link href="/admin" onClick={() => setMobileOpen(false)} className="rounded-xl px-3 py-2 text-sm text-neutral-600 hover:bg-neutral-100">
              Admin Console
            </Link>
          </div>
        </div>
      )}
    </header>
  );
}
