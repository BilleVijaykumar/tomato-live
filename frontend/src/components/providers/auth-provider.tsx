"use client";

import * as React from "react";
import { createContext, useCallback, useContext, useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import type { AuthSessionUser, Role } from "@/lib/types";

interface AuthContextValue {
  user: AuthSessionUser | null;
  loading: boolean;
  refresh: () => Promise<void>;
  login: (email: string, password: string) => Promise<AuthSessionUser>;
  register: (payload: {
    name: string;
    email: string;
    password: string;
    role: Exclude<Role, "ADMIN">;
    restaurantName?: string;
    lat?: number;
    lng?: number;
    capacity?: number;
  }) => Promise<AuthSessionUser>;
  logout: () => Promise<void>;
}

const AUTH_SYNC_KEY = "tomato_live_auth_changed";
const AuthContext = createContext<AuthContextValue | null>(null);

function broadcastAuthChange() {
  try {
    window.localStorage.setItem(AUTH_SYNC_KEY, String(Date.now()));
  } catch {
    // ignore storage errors
  }
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<AuthSessionUser | null>(null);
  const [loading, setLoading] = useState(true);

  const refresh = useCallback(async () => {
    try {
      const session = await api.auth.session();
      setUser(session.authenticated ? session.user : null);
    } catch {
      setUser(null);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  // Keep React auth state synced with the browser-wide HttpOnly cookie across tabs
  useEffect(() => {
    const syncSession = () => {
      if (document.visibilityState === "visible") {
        void refresh();
      }
    };
    const handleStorage = (e: StorageEvent) => {
      if (e.key === AUTH_SYNC_KEY) {
        void refresh();
        void queryClient.invalidateQueries({ queryKey: ["restaurants"] });
      }
    };
    window.addEventListener("focus", syncSession);
    document.addEventListener("visibilitychange", syncSession);
    window.addEventListener("storage", handleStorage);
    return () => {
      window.removeEventListener("focus", syncSession);
      document.removeEventListener("visibilitychange", syncSession);
      window.removeEventListener("storage", handleStorage);
    };
  }, [refresh, queryClient]);

  const login = useCallback(
    async (email: string, password: string) => {
      const res = await api.auth.login({ email, password });
      setUser(res.user);
      broadcastAuthChange();
      await queryClient.invalidateQueries({ queryKey: ["restaurants"] });
      return res.user;
    },
    [queryClient]
  );

  const register = useCallback(
    async (payload: {
      name: string;
      email: string;
      password: string;
      role: Exclude<Role, "ADMIN">;
      restaurantName?: string;
      lat?: number;
      lng?: number;
      capacity?: number;
    }) => {
      const res = await api.auth.register(payload);
      setUser(res.user);
      broadcastAuthChange();
      await queryClient.invalidateQueries({ queryKey: ["restaurants"] });
      return res.user;
    },
    [queryClient]
  );

  const logout = useCallback(async () => {
    try {
      await api.auth.logout();
    } finally {
      setUser(null);
      broadcastAuthChange();
      queryClient.clear();
    }
  }, [queryClient]);

  return (
    <AuthContext.Provider value={{ user, loading, refresh, login, register, logout }}>
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}
