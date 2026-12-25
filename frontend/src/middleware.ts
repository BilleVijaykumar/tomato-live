import { NextRequest, NextResponse } from "next/server";

const AUTH_COOKIE_NAME = "tomato_token";

export function middleware(request: NextRequest) {
  const { pathname } = request.nextUrl;

  // Admin dashboard is removed from the normal application experience
  if (pathname === "/admin" || pathname.startsWith("/admin/")) {
    return NextResponse.redirect(new URL("/", request.url));
  }

  // Friendly canonical route redirects
  if (pathname === "/restaurant/dashboard") {
    return NextResponse.redirect(new URL("/restaurant", request.url));
  }
  if (pathname === "/rider/dashboard") {
    return NextResponse.redirect(new URL("/rider", request.url));
  }

  // Server-side guard for private role pages (JWT validity & role are still
  // strictly verified server-side via /api/auth/me and Spring Boot backend)
  const requiresAuth =
    pathname.startsWith("/restaurant") ||
    pathname.startsWith("/rider") ||
    pathname.startsWith("/profile");

  if (requiresAuth) {
    const token = request.cookies.get(AUTH_COOKIE_NAME)?.value;
    if (!token) {
      const loginUrl = new URL("/login", request.url);
      loginUrl.searchParams.set("next", pathname);
      return NextResponse.redirect(loginUrl);
    }
  }

  const response = NextResponse.next();
  // Prevent stale authenticated pages from flashing on browser Back after logout
  if (requiresAuth || pathname.startsWith("/orders")) {
    response.headers.set("Cache-Control", "no-store, must-revalidate");
  }
  return response;
}

export const config = {
  matcher: [
    "/admin",
    "/admin/:path*",
    "/restaurant/:path*",
    "/restaurant",
    "/rider/:path*",
    "/rider",
    "/profile",
    "/profile/:path*",
    "/orders/:path*",
  ],
};
