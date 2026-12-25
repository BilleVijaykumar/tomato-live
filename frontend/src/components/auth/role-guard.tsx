"use client";

import { useEffect } from "react";
import { usePathname, useRouter } from "next/navigation";
import type { Role } from "@/lib/types";
import { useAuth } from "@/components/providers/auth-provider";

export function homeRouteForRole(role: Role | undefined | null): string {
  if (role === "RESTAURANT") return "/restaurant";
  if (role === "RIDER") return "/rider";
  return "/";
}

/**
 * Ensures post-login ?next= redirects stay on safe relative paths allowed for the user's role.
 * Never allows redirects to /admin, external URLs, or another role's private dashboard.
 */
export function resolveSafeNextPath(
  nextPath: string | null | undefined,
  role: Role | undefined | null
): string {
  const fallback = homeRouteForRole(role);
  if (!nextPath || !nextPath.startsWith("/") || nextPath.startsWith("//")) {
    return fallback;
  }

  const basePath = nextPath.split("?")[0].split("#")[0];
  if (basePath === "/admin" || basePath.startsWith("/admin/")) {
    return fallback;
  }
  if (basePath === "/login" || basePath === "/register") {
    return fallback;
  }

  if (role === "RESTAURANT") {
    if (
      basePath === "/restaurant" ||
      basePath.startsWith("/restaurant/") ||
      basePath === "/profile" ||
      basePath.startsWith("/orders/")
    ) {
      return nextPath;
    }
    return fallback;
  }

  if (role === "RIDER") {
    if (
      basePath === "/rider" ||
      basePath.startsWith("/rider/") ||
      basePath === "/profile" ||
      basePath.startsWith("/orders/")
    ) {
      return nextPath;
    }
    return fallback;
  }

  if (role === "CUSTOMER") {
    if (
      basePath === "/restaurant" ||
      basePath.startsWith("/restaurant/") ||
      basePath === "/rider" ||
      basePath.startsWith("/rider/")
    ) {
      return fallback;
    }
    return nextPath;
  }

  return fallback;
}

export function RoleGuard({
  allowedRoles,
  requireAuth = true,
  children,
}: {
  allowedRoles: Array<Exclude<Role, "ADMIN">>;
  requireAuth?: boolean;
  children: React.ReactNode;
}) {
  const { user, loading } = useAuth();
  const router = useRouter();
  const pathname = usePathname();
  const allowedKey = allowedRoles.join(",");

  useEffect(() => {
    if (loading) return;

    if (!user) {
      if (requireAuth) {
        router.replace(`/login?next=${encodeURIComponent(pathname)}`);
      }
      return;
    }

    if (!allowedKey.split(",").includes(user.role)) {
      router.replace(homeRouteForRole(user.role));
    }
  }, [user, loading, requireAuth, allowedKey, router, pathname]);

  if (loading) {
    return (
      <div className="flex min-h-[50vh] items-center justify-center text-sm text-neutral-400">
        Loading...
      </div>
    );
  }

  if (!user) {
    return requireAuth ? null : <>{children}</>;
  }

  if (!allowedRoles.includes(user.role as Exclude<Role, "ADMIN">)) {
    return null;
  }

  return <>{children}</>;
}
