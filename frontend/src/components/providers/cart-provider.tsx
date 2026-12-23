"use client";

import * as React from "react";
import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { toast } from "sonner";
import { CITY_LOCATIONS } from "@/lib/catalog";
import type { CartItem } from "@/lib/types";

interface SelectedLocation {
  label: string;
  lat: number;
  lng: number;
}

interface CartState {
  restaurantId: string | null;
  restaurantName: string | null;
  restaurantIsShowcase: boolean;
  items: CartItem[];
}

interface CartContextValue {
  cart: CartState;
  location: SelectedLocation;
  setLocation: (loc: SelectedLocation) => void;
  totalItems: number;
  subtotal: number;
  deliveryFee: number;
  taxes: number;
  grandTotal: number;
  addItem: (restaurant: { id: string; name: string; isShowcase?: boolean }, item: Omit<CartItem, "quantity">) => void;
  updateQuantity: (itemId: string, delta: number) => void;
  removeItem: (itemId: string) => void;
  clearCart: () => void;
}

const CART_KEY = "tomato_live_cart_v1";
const LOC_KEY = "tomato_live_location_v1";
const EMPTY_CART: CartState = { restaurantId: null, restaurantName: null, restaurantIsShowcase: false, items: [] };

const CartContext = createContext<CartContextValue | null>(null);

export function CartProvider({ children }: { children: React.ReactNode }) {
  const [cart, setCart] = useState<CartState>(EMPTY_CART);
  const [location, setLocationState] = useState<SelectedLocation>(CITY_LOCATIONS[0]);
  const [hydrated, setHydrated] = useState(false);

  useEffect(() => {
    try {
      const savedCart = window.localStorage.getItem(CART_KEY);
      if (savedCart) setCart(JSON.parse(savedCart) as CartState);
      const savedLoc = window.localStorage.getItem(LOC_KEY);
      if (savedLoc) setLocationState(JSON.parse(savedLoc) as SelectedLocation);
    } catch {
      // ignore invalid storage
    } finally {
      setHydrated(true);
    }
  }, []);

  useEffect(() => {
    if (!hydrated) return;
    try {
      window.localStorage.setItem(CART_KEY, JSON.stringify(cart));
    } catch {
      // ignore
    }
  }, [cart, hydrated]);

  const setLocation = useCallback((loc: SelectedLocation) => {
    setLocationState(loc);
    try {
      window.localStorage.setItem(LOC_KEY, JSON.stringify(loc));
    } catch {
      // ignore
    }
  }, []);

  const addItem = useCallback(
    (restaurant: { id: string; name: string; isShowcase?: boolean }, item: Omit<CartItem, "quantity">) => {
      setCart((prev) => {
        if (prev.restaurantId && prev.restaurantId !== restaurant.id && prev.items.length > 0) {
          toast.info(`Switched cart to ${restaurant.name}`);
          return {
            restaurantId: restaurant.id,
            restaurantName: restaurant.name,
            restaurantIsShowcase: Boolean(restaurant.isShowcase),
            items: [{ ...item, quantity: 1 }],
          };
        }
        const existing = prev.items.find((i) => i.id === item.id);
        const nextItems = existing
          ? prev.items.map((i) => (i.id === item.id ? { ...i, quantity: i.quantity + 1 } : i))
          : [...prev.items, { ...item, quantity: 1 }];
        return {
          restaurantId: restaurant.id,
          restaurantName: restaurant.name,
          restaurantIsShowcase: Boolean(restaurant.isShowcase),
          items: nextItems,
        };
      });
      toast.success(`Added ${item.name} to cart`);
    },
    []
  );

  const updateQuantity = useCallback((itemId: string, delta: number) => {
    setCart((prev) => {
      const nextItems = prev.items
        .map((i) => (i.id === itemId ? { ...i, quantity: i.quantity + delta } : i))
        .filter((i) => i.quantity > 0);
      if (nextItems.length === 0) return EMPTY_CART;
      return { ...prev, items: nextItems };
    });
  }, []);

  const removeItem = useCallback((itemId: string) => {
    setCart((prev) => {
      const nextItems = prev.items.filter((i) => i.id !== itemId);
      if (nextItems.length === 0) return EMPTY_CART;
      return { ...prev, items: nextItems };
    });
  }, []);

  const clearCart = useCallback(() => setCart(EMPTY_CART), []);

  const totals = useMemo(() => {
    const totalItems = cart.items.reduce((sum, i) => sum + i.quantity, 0);
    const subtotal = cart.items.reduce((sum, i) => sum + i.price * i.quantity, 0);
    // NOTE: Backend validates order.total == sum(items.quantity * items.unit_price)
    // Display delivery/tax breakdown transparently while keeping submitted order total exact.
    const deliveryFee = 0;
    const taxes = 0;
    const grandTotal = subtotal + deliveryFee + taxes;
    return { totalItems, subtotal, deliveryFee, taxes, grandTotal };
  }, [cart.items]);

  return (
    <CartContext.Provider
      value={{ cart, location, setLocation, ...totals, addItem, updateQuantity, removeItem, clearCart }}
    >
      {children}
    </CartContext.Provider>
  );
}

export function useCart() {
  const ctx = useContext(CartContext);
  if (!ctx) throw new Error("useCart must be used inside CartProvider");
  return ctx;
}
