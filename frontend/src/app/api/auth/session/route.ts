import { NextRequest, NextResponse } from "next/server";
import { AUTH_COOKIE_NAME, authCookieOptions, getBackendBaseUrl } from "@/lib/server-env";

export async function GET(request: NextRequest) {
  const token = request.cookies.get(AUTH_COOKIE_NAME)?.value;
  if (!token) {
    return NextResponse.json({ authenticated: false, user: null });
  }

  try {
    const upstream = await fetch(`${getBackendBaseUrl()}/api/auth/me`, {
      headers: { Authorization: `Bearer ${token}` },
      cache: "no-store",
    });

    if (!upstream.ok) {
      const response = NextResponse.json({ authenticated: false, user: null });
      if (upstream.status === 401 || upstream.status === 403) {
        response.cookies.set(AUTH_COOKIE_NAME, "", authCookieOptions(0, request));
      }
      return response;
    }

    const user = await upstream.json();
    return NextResponse.json({ authenticated: true, user });
  } catch (err) {
    console.error("[auth/session] upstream error:", err);
    return NextResponse.json({ authenticated: false, user: null });
  }
}
